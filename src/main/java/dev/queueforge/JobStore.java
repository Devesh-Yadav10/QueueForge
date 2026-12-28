package dev.queueforge;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class JobStore {
  private final JdbcTemplate db;
  private final ObjectMapper json;

  public JobStore(JdbcTemplate db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  record Claim(UUID id, Task task, int attempt, String owner) {}

  private String encode(Task task) {
    try {
      return json.writeValueAsString(task);
    } catch (Exception ex) {
      throw new IllegalArgumentException(ex);
    }
  }

  private Task decode(String spec) {
    try {
      return json.readValue(spec, Task.class);
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  @Transactional
  public UUID submit(Task task, String key) {
    UUID id = UUID.randomUUID();
    String spec = encode(task);
    int inserted =
        db.update(
            """
            INSERT INTO jobs(id, request_key, spec, kind, priority, max_attempts, due)
            VALUES (?, ?, ?, ?, ?, ?, now() + ? * interval '1 second')
            ON CONFLICT (request_key) DO NOTHING
            """,
            id,
            key,
            spec,
            task.kind().name(),
            task.priority(),
            task.maxAttempts(),
            task.delaySeconds());
    if (inserted == 1) return id;
    var existing = db.queryForMap("SELECT id, spec FROM jobs WHERE request_key=?", key);
    if (!spec.equals(existing.get("spec"))) throw new ResponseStatusException(HttpStatus.CONFLICT);
    return (UUID) existing.get("id");
  }

  Optional<Claim> claim(String owner) {
    return db
        .query(
            """
            UPDATE jobs SET state='RUNNING', owner=?, attempts=attempts+1,
                lease_until=now()+interval '15 seconds'
            WHERE id=(
                SELECT id FROM jobs WHERE state='WAITING' AND due<=now()
                ORDER BY priority DESC, due, id LIMIT 1 FOR UPDATE SKIP LOCKED
            ) RETURNING id, spec, attempts
            """,
            (rs, row) ->
                new Claim(
                    rs.getObject(1, UUID.class), decode(rs.getString(2)), rs.getInt(3), owner),
            owner)
        .stream()
        .findFirst();
  }

  boolean complete(Claim claim, String result) {
    // A paused worker may resume after another worker has claimed its job.
    return db.update(
            """
UPDATE jobs SET state='SUCCEEDED', result=?, error=NULL, finished_at=now(), lease_until=NULL
WHERE id=? AND owner=? AND attempts=? AND state='RUNNING' AND lease_until>now()
""",
            result,
            claim.id(),
            claim.owner(),
            claim.attempt())
        == 1;
  }

  private static final String RETRY =
      """
      UPDATE jobs SET error=?, lease_until=NULL,
        state=CASE WHEN attempts>=max_attempts THEN 'DEAD' ELSE 'WAITING' END,
        finished_at=CASE WHEN attempts>=max_attempts THEN now() END,
        due=now()+power(2,attempts-1)*interval '1 second'
      """;

  boolean fail(Claim claim, String error) {
    return db.update(
            RETRY
                + """
                WHERE id=? AND owner=? AND attempts=? AND state='RUNNING' AND lease_until>now()
                """,
            error,
            claim.id(),
            claim.owner(),
            claim.attempt())
        == 1;
  }

  int recover() {
    return db.update(
        RETRY + " WHERE state='RUNNING' AND lease_until<=now()", "Worker lease expired");
  }

  void heartbeat(String owner) {
    db.update(
        """
        INSERT INTO workers(name, seen) VALUES (?,now())
        ON CONFLICT (name) DO UPDATE SET seen=now()
        """,
        owner);
    db.update(
        """
        UPDATE jobs SET lease_until=now()+interval '15 seconds'
        WHERE state='RUNNING' AND owner=? AND lease_until>now()
        """,
        owner);
  }

  int pruneWorkerHeartbeats(int retentionDays, int batchSize) {
    return db.update(
        """
        DELETE FROM workers
        WHERE name IN (
            SELECT name FROM workers
            WHERE seen < now() - make_interval(days => ?)
            ORDER BY seen, name
            LIMIT ?
            FOR UPDATE SKIP LOCKED
        )
        """,
        retentionDays,
        batchSize);
  }

  UUID schedule(String cron, Task task) {
    if (!CronExpression.isValidExpression(cron) || task.delaySeconds() != 0)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    UUID id = UUID.randomUUID();
    db.update(
        "INSERT INTO schedules VALUES (?,?,?,?)",
        id,
        cron,
        encode(task),
        next(cron, Instant.now()));
    return id;
  }

  private Timestamp next(String cron, Instant after) {
    var next = CronExpression.parse(cron).next(after.atZone(ZoneOffset.UTC));
    if (next == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    return Timestamp.from(next.toInstant());
  }

  @Transactional
  public void tick() {
    // Commit the job and the next run time together, even with several schedulers.
    for (var row :
        db.queryForList(
            """
            SELECT *, now() AS observed FROM schedules WHERE due<=now()
            ORDER BY due LIMIT 50 FOR UPDATE SKIP LOCKED
            """)) {
      var due = ((Timestamp) row.get("due")).toInstant();
      submit(decode((String) row.get("spec")), "cron/" + row.get("id") + "/" + due);
      db.update(
          "UPDATE schedules SET due=? WHERE id=?",
          next((String) row.get("cron"), ((Timestamp) row.get("observed")).toInstant()),
          row.get("id"));
    }
  }
}
