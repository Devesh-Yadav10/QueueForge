package dev.queueforge;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest(properties = "queue.worker=false")
class QueueTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry props) {
    String local = System.getenv("QF_TEST_URL");
    if (local != null) {
      if (!local.endsWith("/queueforge_test"))
        throw new IllegalArgumentException("Use a test database");
      props.add("spring.datasource.url", () -> local);
      return;
    }
    var postgres = new PostgreSQLContainer<>("postgres:17-alpine");
    postgres.start();
    props.add("spring.datasource.url", postgres::getJdbcUrl);
    props.add("spring.datasource.username", postgres::getUsername);
    props.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired Api api;
  @Autowired JobStore store;
  @Autowired JdbcTemplate db;
  final Task task = new Task(Task.Kind.WORD_COUNT, "two words", 1, 0, 2);

  @BeforeEach
  void reset() {
    db.execute("TRUNCATE schedules, jobs, workers");
  }

  @Test
  void concurrentRetriesReturnOneId() throws Exception {
    try (var pool = Executors.newFixedThreadPool(12)) {
      List<Future<UUID>> calls = new ArrayList<>();
      for (int i = 0; i < 12; i++) calls.add(pool.submit(() -> store.submit(task, "same")));
      for (var call : calls) assertEquals(calls.getFirst().get(), call.get());
    }
    var conflict =
        assertThrows(
            ResponseStatusException.class,
            () -> store.submit(new Task(Task.Kind.FAIL, "changed", 1, 0, 2), "same"));
    assertEquals(409, conflict.getStatusCode().value());
  }

  @Test
  void concurrentWorkersNeverShareAClaim() throws Exception {
    for (int i = 0; i < 30; i++) store.submit(task, "job" + i);
    var ids = ConcurrentHashMap.newKeySet();
    try (var pool = Executors.newFixedThreadPool(6)) {
      List<Future<?>> calls = new ArrayList<>();
      for (int i = 0; i < 6; i++)
        calls.add(
            pool.submit(
                () -> {
                  var owner = UUID.randomUUID().toString();
                  while (true) {
                    var claim = store.claim(owner);
                    if (claim.isEmpty()) return;
                    assertTrue(ids.add(claim.get().id()));
                  }
                }));
      for (var call : calls) call.get();
    }
    assertEquals(30, ids.size());
  }

  @Test
  void priorityOnlyAppliesToReadyJobs() {
    var first = store.submit(task, "first");
    store.submit(new Task(Task.Kind.WAIT, "later", 9, 60, 1), "later");
    var urgent = store.submit(new Task(Task.Kind.WAIT, "now", 8, 0, 1), "urgent");
    assertEquals(urgent, store.claim("a").orElseThrow().id());
    assertEquals(first, store.claim("b").orElseThrow().id());
    assertTrue(store.claim("c").isEmpty());
  }

  @Test
  void expiredWorkerCannotOverwriteReplacement() {
    store.submit(task, "job");
    var old = store.claim("a").orElseThrow();
    db.update("UPDATE jobs SET lease_until=now()-interval '1 second'");
    store.heartbeat("a");
    assertEquals(1, store.recover());
    assertTrue(store.claim("b").isEmpty());
    db.update("UPDATE jobs SET due=now()");
    var replacement = store.claim("b").orElseThrow();
    assertFalse(store.complete(old, "late"));
    assertTrue(store.complete(replacement, "2"));
  }

  @Test
  @Transactional
  void prunesOldestHeartbeatsInBatchesWithoutChangingLeases() {
    db.update(
        """
        INSERT INTO workers(name, seen) VALUES
            ('oldest', now() - interval '9 days'),
            ('expired', now() - interval '8 days'),
            ('cutoff', now() - interval '7 days'),
            ('quiet', now() - interval '6 days')
        """);
    store.heartbeat("active");
    var job = store.submit(task, "owned");
    assertEquals(job, store.claim("oldest").orElseThrow().id());
    var lease = db.queryForMap("SELECT owner, lease_until, state FROM jobs WHERE id=?", job);

    assertEquals(1, store.pruneWorkerHeartbeats(7, 1));
    assertEquals(
        List.of("active", "cutoff", "expired", "quiet"),
        db.queryForList("SELECT name FROM workers ORDER BY name", String.class));
    assertEquals(1, store.pruneWorkerHeartbeats(7, 500));
    assertEquals(
        List.of("active", "cutoff", "quiet"),
        db.queryForList("SELECT name FROM workers ORDER BY name", String.class));
    assertEquals(0, store.pruneWorkerHeartbeats(7, 500));
    assertEquals(lease, db.queryForMap("SELECT owner, lease_until, state FROM jobs WHERE id=?", job));
  }

  @Test
  void cleanupSkipsHeartbeatLockedByAnotherTransaction() throws Exception {
    db.update(
        """
        INSERT INTO workers(name, seen) VALUES
            ('refreshing', now() - interval '9 days'),
            ('expired', now() - interval '8 days')
        """);
    var pool = Executors.newSingleThreadExecutor();
    try (var connection = Objects.requireNonNull(db.getDataSource()).getConnection();
        var refresh = connection.prepareStatement("UPDATE workers SET seen=now() WHERE name=?")) {
      connection.setAutoCommit(false);
      refresh.setString(1, "refreshing");
      assertEquals(1, refresh.executeUpdate());
      assertEquals(1, pool.submit(() -> store.pruneWorkerHeartbeats(7, 1)).get(5, TimeUnit.SECONDS));
      connection.commit();
    } finally {
      pool.shutdownNow();
    }
    assertEquals(List.of("refreshing"), db.queryForList("SELECT name FROM workers", String.class));
  }

  @Test
  void retryBudgetEndsInDeadLetterQueue() {
    store.submit(task, "job");
    store.fail(store.claim("a").orElseThrow(), "timeout");
    assertTrue(store.claim("a").isEmpty());
    db.update("UPDATE jobs SET due=now()");
    store.fail(store.claim("a").orElseThrow(), "timeout");
    assertEquals("DEAD", db.queryForObject("SELECT state FROM jobs", String.class));
  }

  @Test
  void retryingDelayedWaitingJobReturnsConflictWithoutChangingIt() throws Exception {
    var job = store.submit(new Task(Task.Kind.WORD_COUNT, "two words", 1, 3600, 2), "delayed");
    var before = db.queryForMap("SELECT state, attempts, due FROM jobs WHERE id=?", job);
    assertEquals("WAITING", before.get("state"));
    assertEquals(0, before.get("attempts"));
    assertTrue(db.queryForObject("SELECT due > now() FROM jobs WHERE id=?", Boolean.class, job));

    var http = MockMvcBuilders.standaloneSetup(api).build();
    http.perform(post("/api/jobs/{id}/retry", job)).andExpect(status().isConflict());

    assertEquals(before, db.queryForMap("SELECT state, attempts, due FROM jobs WHERE id=?", job));
  }

  @Test
  void previewsOnlyFiveRunsWithoutWritingSchedulesOrJobs() throws Exception {
    var http = MockMvcBuilders.standaloneSetup(api).build();
    http.perform(get("/api/schedules/preview").param("cron", "0 */5 * * * *"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runs.length()").value(5));
    for (String cron : List.of("", "invalid", "0 0 0 31 2 *", "0 * * * * *" + " ".repeat(101)))
      http.perform(get("/api/schedules/preview").param("cron", cron))
          .andExpect(status().isBadRequest());
    var showcaseApi = new Api(store, null, db);
    ReflectionTestUtils.setField(showcaseApi, "showcase", true);
    MockMvcBuilders.standaloneSetup(showcaseApi).build()
        .perform(get("/api/schedules/preview").param("cron", "0 */5 * * * *"))
        .andExpect(status().isForbidden());
    assertEquals(0, db.queryForObject("SELECT count(*) FROM schedules", Integer.class));
    assertEquals(0, db.queryForObject("SELECT count(*) FROM jobs", Integer.class));
  }

  @Test
  void overviewRejectsUnknownStates() throws Exception {
    store.submit(task, "job");
    store.claim("a");
    var http = MockMvcBuilders.standaloneSetup(api).build();
    for (String state : List.of("RUNNIGN", "running"))
      http.perform(get("/api/overview").param("state", state)).andExpect(status().isBadRequest());
    for (String state : List.of("WAITING", "SUCCEEDED", "DEAD"))
      http.perform(get("/api/overview").param("state", state))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.jobs.length()").value(0));
    for (String state : List.of("ALL", "RUNNING"))
      http.perform(get("/api/overview").param("state", state))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.jobs.length()").value(1));
    http.perform(get("/api/overview"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobs.length()").value(1));
  }

  @Test
  void removingOneSchedulePreservesItsNeighbor() throws Exception {
    var removed = store.schedule("0 0 0 1 7 *", task);
    var kept = store.schedule("0 0 0 2 7 *", task);
    assertNotEquals(removed, kept);
    assertEquals(
        Set.of(removed, kept),
        Set.copyOf(db.queryForList("SELECT id FROM schedules", UUID.class)));

    MockMvcBuilders.standaloneSetup(api)
        .build()
        .perform(delete("/api/schedules/{id}", removed))
        .andExpect(status().isOk());

    assertEquals(List.of(kept), db.queryForList("SELECT id FROM schedules", UUID.class));
  }

  @Test
  void jobsReturnsEmptyListWhenNoJobsExist() throws Exception {
    var http = MockMvcBuilders.standaloneSetup(api).build();

    for (String url : List.of("/api/jobs", "/api/jobs?state=ALL")) {
      http.perform(get(url))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.jobs").isArray())
          .andExpect(jsonPath("$.jobs.length()").value(0))
          .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }
  }

  @Test
  void jobsRejectUnknownState() throws Exception {
    var http = MockMvcBuilders.standaloneSetup(api).build();
    for (String state : List.of("", "RUNNIGN", "running"))
      http.perform(get("/api/jobs").param("state", state)).andExpect(status().isBadRequest());
  }

  @Test
  void jobsReturnsSubmittedJob() throws Exception {
    String id = store.submit(task, "job").toString();
    assertTrue(store.complete(store.claim("worker").orElseThrow(), task.input()));
    var http = MockMvcBuilders.standaloneSetup(api).build();
    http.perform(get("/api/jobs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobs").isArray())
        .andExpect(jsonPath("$.jobs.length()").value(1))
        .andExpect(jsonPath("$.jobs[0].id").value(id))
        .andExpect(jsonPath("$.jobs[0].spec").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.jobs[0].request_key").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.jobs[0].result").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.jobs[0].error").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString(task.input()))));
  }

  @Test
  void jobsFiltersByState() throws Exception {
    UUID runningId = store.submit(task, "job-1");
    store.claim("worker-1").orElseThrow();
    store.submit(task, "job-2");

    var http = MockMvcBuilders.standaloneSetup(api).build();
    http.perform(get("/api/jobs").param("state", "RUNNING"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobs.length()").value(1))
        .andExpect(jsonPath("$.jobs[0].state").value("RUNNING"))
        .andExpect(jsonPath("$.jobs[0].id").value(runningId.toString()));
    for (String url : List.of("/api/jobs", "/api/jobs?state=ALL"))
      http.perform(get(url)).andExpect(jsonPath("$.jobs.length()").value(2));
    http.perform(get("/api/jobs?state=DEAD")).andExpect(jsonPath("$.jobs").isEmpty());
  }

  @Test
  void jobsRejectInvalidLimitsAndCursors() throws Exception {
    var http = MockMvcBuilders.standaloneSetup(api).build();
    for (String limit : List.of("", "0", "-1", "101", "1.5", "all", "2147483648"))
      http.perform(get("/api/jobs").param("limit", limit)).andExpect(status().isBadRequest());
    for (String cursor :
        List.of(
            "",
            "bad-cursor",
            "not-a-date_" + UUID.randomUUID(),
            "2025-01-01T00:00:00Z_not-a-uuid",
            "2025-01-01T00:00:00Z_1-2-3-4-5",
            "2025-01-01T00:00:00.123456789Z_" + UUID.randomUUID()))
      http.perform(get("/api/jobs").param("cursor", cursor)).andExpect(status().isBadRequest());
  }

  @Test
  void jobsCanPageBeyondTheOverviewLimit() throws Exception {
    db.update(
        """
        INSERT INTO jobs(id, request_key, spec, kind, priority, max_attempts, due)
        SELECT gen_random_uuid(), n::text, '{}', 'WORD_COUNT', 1, 2, now()
        FROM generate_series(1, 101) n
        """);
    db.update("UPDATE jobs SET created_at = date_trunc('second', created_at)");
    var http = MockMvcBuilders.standaloneSetup(api).build();
    http.perform(get("/api/jobs")).andExpect(jsonPath("$.jobs.length()").value(50));
    var page =
        http.perform(get("/api/jobs?limit=100"))
            .andExpect(jsonPath("$.jobs.length()").value(100))
            .andExpect(jsonPath("$.nextCursor").isString())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String cursor = JsonPath.read(page, "$.nextCursor");
    String last =
        http.perform(get("/api/jobs?limit=1").param("cursor", cursor))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.jobs.length()").value(1))
            .andExpect(jsonPath("$.nextCursor").value(nullValue()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    List<String> ids = JsonPath.read(page, "$.jobs[*].id");
    assertFalse(ids.contains(JsonPath.read(last, "$.jobs[0].id")));
    http.perform(get("/api/overview"))
        .andExpect(jsonPath("$.jobs.length()").value(100))
        .andExpect(jsonPath("$.nextCursor").doesNotHaveJsonPath());
  }

  @Test
  void jobsPageThroughTiedTimestampsDespiteNewSubmissions() throws Exception {
    // Three waiting jobs tie. An intervening DEAD job must also be skipped on page two.
    for (int i = 1; i <= 5; i++)
      db.update(
          """
          INSERT INTO jobs(id, request_key, spec, kind, priority, max_attempts, due, created_at)
          VALUES (?, ?, '{}', 'WORD_COUNT', 1, 2, now(), '2025-01-01 00:00:00.123456+00')
          """,
          new UUID(0, i),
          "job-" + i);
    db.update("UPDATE jobs SET state='DEAD' WHERE id=?", new UUID(0, 1));
    db.update(
        "UPDATE jobs SET created_at=created_at-interval '1 microsecond' WHERE id=?",
        new UUID(0, 5));

    var http = MockMvcBuilders.standaloneSetup(api).build();
    String url = "/api/jobs?state=WAITING&limit=2";
    String first =
        http.perform(get(url))
            .andExpect(status().isOk())
            .andExpect(
                jsonPath("$.jobs[*].id", contains(new UUID(0, 4).toString(), new UUID(0, 3).toString())))
            .andExpect(jsonPath("$.nextCursor").isString())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String cursor = JsonPath.read(first, "$.nextCursor");

    store.submit(task, "newer");
    http.perform(get(url).param("cursor", cursor))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.jobs[*].id", contains(new UUID(0, 2).toString(), new UUID(0, 5).toString())))
        .andExpect(jsonPath("$.nextCursor").value(nullValue()));
  }

  @Test
  void overdueScheduleCreatesOneJob() {
    store.schedule("0 * * * * *", task);
    db.update("UPDATE schedules SET due=now()-interval '5 minutes'");
    store.tick();
    store.tick();
    assertEquals(1, db.queryForObject("SELECT count(*) FROM jobs", Integer.class));
  }

  @Test
  void overlappingSchedulersCreateOneJob() throws Exception {
    // Yearly, so the next run cannot become due while the test is running.
    store.schedule("0 0 0 1 7 *", task);
    db.update("UPDATE schedules SET due=now()-interval '5 minutes'");
    int schedulers = 6;
    var start = new CyclicBarrier(schedulers);
    try (var pool = Executors.newFixedThreadPool(schedulers)) {
      List<Future<?>> calls = new ArrayList<>();
      for (int i = 0; i < schedulers; i++)
        calls.add(
            pool.submit(
                () -> {
                  start.await(10, TimeUnit.SECONDS);
                  store.tick();
                  return null;
                }));
      for (var call : calls) call.get();
    }
    assertEquals(1, db.queryForObject("SELECT count(*) FROM jobs", Integer.class));
    assertEquals(
        List.of(true), db.queryForList("SELECT due > now() FROM schedules", Boolean.class));
  }
}
