package dev.queueforge;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class Api {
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
    UUID id = store.submit(task, "api/" + key);
    signals.notifyWorkers(id);
    return Map.of("id", id);
  }

  @GetMapping("/jobs/{id}")
  Map<String, Object> details(@PathVariable UUID id) {
    return db.queryForList("SELECT * FROM jobs WHERE id=?", id).stream()
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
  }

  @PostMapping("/jobs/{id}/retry")
  void retry(@PathVariable UUID id) {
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
    return Map.of("id", store.schedule(schedule.cron(), schedule.task()));
  }

  @DeleteMapping("/schedules/{id}")
  void remove(@PathVariable UUID id) {
    db.update("DELETE FROM schedules WHERE id=?", id);
  }

  @GetMapping("/overview")
  Map<String, Object> overview(@RequestParam(defaultValue = "ALL") String state) {
    return Map.of(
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
