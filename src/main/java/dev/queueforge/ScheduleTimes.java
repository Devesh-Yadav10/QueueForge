package dev.queueforge;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.web.server.ResponseStatusException;

final class ScheduleTimes {
  private ScheduleTimes() {}

  static Instant next(String cron, Instant after) {
    return next(parse(cron), after);
  }

  static List<Instant> preview(String cron, Instant after) {
    var expression = parse(cron);
    var runs = new ArrayList<Instant>(5);
    for (int i = 0; i < 5; i++) {
      after = next(expression, after);
      runs.add(after);
    }
    return runs;
  }

  private static CronExpression parse(String cron) {
    try {
      return CronExpression.parse(cron);
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cron expression", e);
    }
  }

  private static Instant next(CronExpression cron, Instant after) {
    var next = cron.next(after.atZone(ZoneOffset.UTC));
    if (next == null)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cron expression has no next run");
    return next.toInstant();
  }
}
