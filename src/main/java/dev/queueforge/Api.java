package dev.queueforge;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class Api {
  @org.springframework.beans.factory.annotation.Value("${queue.showcase:false}")
  private boolean showcase;

  private static final Set<String> STATES =
      Set.of("ALL", "WAITING", "RUNNING", "SUCCEEDED", "DEAD");

  private long window;
  private int submissions;

  private synchronized void checkLimit() {
    if (!showcase) return;
    long minute = System.currentTimeMillis() / 60000;
    if (window != minute) {
      window = minute;
      submissions = 0;
    }
    if (++submissions > 18) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 60000)
  void expireExamples() {
    if (showcase) db.update("DELETE FROM jobs WHERE finished_at < now() - interval '30 minutes'");
  }

  private final JobStore store;
  private final Signals signals;
  private final JdbcTemplate db;

  Api(JobStore store, Signals signals, JdbcTemplate db) {
    this.store = store;
    this.signals = signals;
    this.db = db;
  }

  @PostMapping("/jobs")
  Map<String, UUID> submit(
      @Valid @RequestBody Task task, @RequestHeader("Idempotency-Key") String key) {
    if (!key.matches("[a-zA-Z0-9_.:-]{1,90}"))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    if (showcase
        && (!task.input().equals("Hello from QueueForge")
            || task.maxAttempts() > 3
            || task.delaySeconds() > 30)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    checkLimit();
    UUID id = store.submit(task, "api/" + key);
    signals.notifyWorkers(id);
    return Map.of("id", id);
  }

  @GetMapping("/jobs/{id}")
  Map<String, Object> details(@PathVariable UUID id) {
    if (showcase) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    return db.queryForList("SELECT * FROM jobs WHERE id=?", id).stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
  }

  @PostMapping("/jobs/{id}/retry")
  void retry(@PathVariable UUID id) {
    checkLimit();
    if (db.update(
            """
UPDATE jobs SET state='WAITING', attempts=0, owner=NULL, error=NULL, due=now(), finished_at=NULL
WHERE state='DEAD' AND id=?
""",
            id)
        == 0) throw new ResponseStatusException(HttpStatus.CONFLICT);
    signals.notifyWorkers(id);
  }

  record Schedule(@NotBlank @Size(max = 100) String cron, @Valid @NotNull Task task) {}

  @PostMapping("/schedules")
  Map<String, UUID> schedule(@Valid @RequestBody Schedule schedule) {
    if (showcase) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    return Map.of("id", store.schedule(schedule.cron(), schedule.task()));
  }

  @GetMapping("/schedules/preview")
  Map<String, List<Instant>> preview(@RequestParam @NotBlank @Size(max = 100) String cron) {
    if (showcase) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    return Map.of("runs", ScheduleTimes.preview(cron, Instant.now()));
  }

  @DeleteMapping("/schedules/{id}")
  void remove(@PathVariable UUID id) {
    if (showcase) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    db.update("DELETE FROM schedules WHERE id=?", id);
  }

  @GetMapping("/overview")
  Map<String, Object> overview(@RequestParam(defaultValue = "ALL") String state) {
    if (!STATES.contains(state))
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "state must be ALL, WAITING, RUNNING, SUCCEEDED or DEAD");
    return Map.of(
        "showcase", showcase,
        "counts", db.queryForList("SELECT state, count(*) AS total FROM jobs GROUP BY state"),
        "workers", db.queryForList("SELECT * FROM workers WHERE seen>now()-interval '15 seconds'"),
        "schedules", db.queryForList("SELECT * FROM schedules ORDER BY due LIMIT 100"),
        "jobs",
            db.queryForList(
                """
                SELECT id, kind, state, attempts, max_attempts, priority, owner, due, created_at,
                    error, left(result,100) AS result
                FROM jobs WHERE ?='ALL' OR state=? ORDER BY created_at DESC LIMIT 100
                """,
                state,
                state));
  }
}
