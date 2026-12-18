package dev.queueforge;

import jakarta.validation.constraints.*;

public record Task(
    @NotNull Kind kind,
    @NotBlank @Size(max = 4096) String input,
    @Min(0) @Max(9) int priority,
    @Min(0) @Max(86400) int delaySeconds,
    @Min(1) @Max(8) int maxAttempts) {
  public enum Kind {
    WORD_COUNT,
    UPPERCASE,
    FLAKY,
    FAIL,
    WAIT
  }

  public String run(int attempt) throws InterruptedException {
    return switch (kind) {
      case WORD_COUNT -> String.valueOf(input.strip().split("\\s+").length);
      case UPPERCASE -> input.toUpperCase(java.util.Locale.ROOT);
      case FLAKY -> {
        if (attempt == 1) throw new IllegalStateException("Simulated temporary failure");
        yield input;
      }
      case FAIL -> throw new IllegalStateException("Simulated permanent failure");
      case WAIT -> {
        Thread.sleep(10_000);
        yield input;
      }
    };
  }
}
