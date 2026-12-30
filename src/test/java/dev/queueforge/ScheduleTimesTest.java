package dev.queueforge;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ScheduleTimesTest {
  private final Instant after = Instant.parse("2026-03-08T01:55:00Z");

  @Test
  void previewsFiveStrictlyLaterUtcOccurrences() {
    assertEquals(
        List.of(
            Instant.parse("2026-03-08T02:00:00Z"),
            Instant.parse("2026-03-08T02:05:00Z"),
            Instant.parse("2026-03-08T02:10:00Z"),
            Instant.parse("2026-03-08T02:15:00Z"),
            Instant.parse("2026-03-08T02:20:00Z")),
        ScheduleTimes.preview("0 */5 * * * *", after));
  }

  @Test
  void rejectsInvalidAndImpossibleExpressions() {
    for (String cron : List.of("not a cron", "0 0 0 31 2 *")) {
      var error = assertThrows(ResponseStatusException.class, () -> ScheduleTimes.preview(cron, after));
      assertEquals(400, error.getStatusCode().value());
    }
  }
}
