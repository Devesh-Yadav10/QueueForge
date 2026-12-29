# Java client example

A single-file Java 21 example using only `java.net.http.HttpClient` — no SDK
dependency. It submits a `WORD_COUNT` job, resubmits it with the same
`Idempotency-Key` to show that a retry returns the original job ID, then polls
with a bounded deadline until the job reaches `SUCCEEDED` or `DEAD`.

Start QueueForge locally first (see the root README), then run:

```sh
java examples/java-client/QueueForgeClient.java
```

Optional arguments are the base URL and a stable idempotency key:

```sh
java examples/java-client/QueueForgeClient.java http://localhost:8080 my-request-001
```

Running it again with the same key and the same body returns the same job.
Reusing the key for a different task returns HTTP 409, which the example
reports as a failed submission. Non-2xx responses and request timeouts also
fail loudly instead of being retried silently.

## Semantics

The stable key makes *submission* safe to repeat; it does not make execution
exactly-once. QueueForge runs jobs at least once within the retry budget, so
a handler that calls another service should pass the job ID as that service's
idempotency key when it supports one.

To see the failure path, change `WORD_COUNT` to `FAIL` and `maxAttempts` to
`1` in the example body: polling ends in `DEAD` and the program exits non-zero.
