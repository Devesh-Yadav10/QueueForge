package dev.queueforge;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "queue.worker", havingValue = "true")
class Worker {
  private final String name = UUID.randomUUID().toString();
  private final JobStore store;
  private final Signals signals;
  private final MeterRegistry metrics;
  private final int heartbeatRetentionDays;
  private final int heartbeatCleanupBatchSize;
  private volatile boolean active;

  Worker(
      JobStore store,
      Signals signals,
      MeterRegistry metrics,
      @Value("${queue.heartbeat-retention-days}") int heartbeatRetentionDays,
      @Value("${queue.heartbeat-cleanup-batch-size}") int heartbeatCleanupBatchSize) {
    if (heartbeatRetentionDays < 1 || heartbeatCleanupBatchSize < 1)
      throw new IllegalArgumentException("Worker heartbeat retention and cleanup batch size must be positive");
    this.store = store;
    this.signals = signals;
    this.metrics = metrics;
    this.heartbeatRetentionDays = heartbeatRetentionDays;
    this.heartbeatCleanupBatchSize = heartbeatCleanupBatchSize;
  }

  @Scheduled(fixedDelay = 3000)
  void pulse() {
    if (active) store.heartbeat(name);
  }

  @Scheduled(fixedDelay = 1000)
  void maintain() {
    int lost = store.recover();
    if (lost > 0) metrics.counter("queueforge.expired").increment(lost);
    store.tick();
  }

  @Scheduled(fixedDelay = 3_600_000)
  void pruneHeartbeats() {
    store.pruneWorkerHeartbeats(heartbeatRetentionDays, heartbeatCleanupBatchSize);
  }

  @Scheduled(fixedDelay = 5)
  void work() throws InterruptedException {
    if (!active) {
      store.heartbeat(name);
      active = true;
    }
    var next = store.claim(name);
    if (next.isEmpty()) {
      signals.awaitWork();
      return;
    }
    var claim = next.get();
    String result;
    try {
      result = claim.task().run(claim.attempt());
    } catch (RuntimeException e) {
      if (store.fail(claim, e.getMessage())) count("failed");
      return;
    }
    if (store.complete(claim, result)) count("succeeded");
  }

  private void count(String outcome) {
    metrics.counter("queueforge.attempts", "outcome", outcome).increment();
  }
}
