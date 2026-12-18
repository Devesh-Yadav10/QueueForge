package dev.queueforge;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class Signals {
  private static final String STREAM = "queueforge:ready";
  private final StringRedisTemplate redis;
  private final MeterRegistry metrics;
  private String cursor = "0-0";

  Signals(StringRedisTemplate redis, MeterRegistry metrics) {
    this.redis = redis;
    this.metrics = metrics;
  }

  void notifyWorkers(UUID id) {
    try {
      redis.opsForStream().add(STREAM, Map.of("job", id.toString()));
      redis.opsForStream().trim(STREAM, 1000, true);
    } catch (RuntimeException e) {
      // Submission has committed. A failed wake-up must not turn it into an API error.
      metrics.counter("queueforge.signal.errors").increment();
    }
  }

  void awaitWork() throws InterruptedException {
    try {
      var events =
          redis
              .opsForStream()
              .read(
                  StreamReadOptions.empty().count(1000).block(Duration.ofSeconds(1)),
                  StreamOffset.create(STREAM, ReadOffset.from(cursor)));
      if (events != null && !events.isEmpty()) cursor = events.getLast().getId().getValue();
    } catch (RuntimeException e) {
      metrics.counter("queueforge.signal.errors").increment();
      Thread.sleep(1000);
    }
  }
}
