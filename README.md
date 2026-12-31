# QueueForge

[![Build and integration tests](https://github.com/Devesh-Yadav10/QueueForge/actions/workflows/ci.yml/badge.svg)](https://github.com/Devesh-Yadav10/QueueForge/actions/workflows/ci.yml)

What happens if a worker crashes halfway through a job? QueueForge lets you try it. Submit a task, watch a worker claim it, and follow the same job ID through a retry.

The project uses Java 21, Spring Boot, PostgreSQL, Redis Streams and a React dashboard written in TypeScript.

**[Try the live demo](https://queueforge-devesh.onrender.com/)** · [Roadmap](ROADMAP.md) · [First contribution](#contribute)

Select **Run sample job** in the shared demo. Watch the attempt count reach two and the result appear. Use the local setup for private experiments.

[![QueueForge dashboard showing a successful second attempt](docs/dashboard.png)](docs/dashboard.png)

[Watch the retry GIF](docs/retry.gif) · Both previews use sample data in the deployed dashboard.

## Contribute

**[Find an unassigned first issue](https://github.com/Devesh-Yadav10/QueueForge/issues?q=is%3Aissue%20is%3Aopen%20no%3Aassignee%20label%3A%22good%20first%20issue%22)** · [Contributor guide](CONTRIBUTING.md) · [All open issues](https://github.com/Devesh-Yadav10/QueueForge/issues?q=is%3Aissue%20is%3Aopen)

Try the [failure walkthrough](#try-a-failure) locally. Watch the attempt count change, then pick a part of the system you want to explore.

| Interested in | Where to start | How to check your change |
| --- | --- | --- |
| React and accessibility | [Dashboard](web/main.tsx) · filters, keyboard controls and form feedback | From `web/`, run `npm ci && npm run build` and try the affected flow in a browser |
| Java and PostgreSQL | [Queue guarantees](#where-the-guarantees-come-from) · retries, leases and duplicate submissions | Run `mvn verify` with Docker running |
| Testing and reliability | [Smoke test](scripts/smoke.py) · follow a job through the API | Run `python scripts/smoke.py` against the local stack |
| Documentation | [Local setup](#run-it-locally) · follow the steps from a clean checkout | Include the command, platform and unexpected result |

Check the issue discussion and existing PRs before starting. Leave a short comment describing your approach and any questions. A useful bug report can be as simple as the steps you tried, what you expected and what happened. Use sample data and remove credentials from logs.

## Architecture

```mermaid
flowchart LR
  UI[React dashboard] --> API[Spring Boot API]
  API --> DB[(PostgreSQL: jobs and schedules)]
  API -->|After commit: wake-up notification| RS[(Redis Streams)]
  RS --> W[Workers]
  W -->|Claim, renew lease, persist results| DB
  S[Scheduler] -->|Recover expired leases and create scheduled jobs| DB
  W -->|Periodic fallback polling| DB
```

PostgreSQL holds the durable job state; Redis notifications reduce polling latency but are not the source of truth. Worker leases and attempt checks protect job state from stale workers.

## Run it locally

With Docker Compose installed, run these commands from a terminal.

```sh
git clone https://github.com/Devesh-Yadav10/QueueForge.git
cd QueueForge
docker compose build api
docker compose up -d --no-build
```

Open [QueueForge](http://localhost:8080) and click **Guide** in the header. The [in-app walkthrough](http://localhost:8080/guide.html) covers the dashboard, schedules, failure cases and API.

The default stack starts two workers. Change the count with `docker compose up -d --scale worker=4`. Run `docker compose down` to stop the stack. The PostgreSQL volume keeps your jobs.

This is a local engineering demo. It uses sample credentials and has no login. Keep it on localhost, use sample data and avoid exposing it to the internet.

## Try a failure

Choose **New job**, then **Fail once, then succeed**. Leave at least two attempts. The worker deliberately fails on its first try, waits a second and returns your input on the second try.

For a crash test, start two **Wait 10 seconds** jobs. While both are running, stop one worker abruptly from Bash.

```sh
docker kill "$(docker compose ps -q worker | head -1)"
```

Watch the worker count drop. The surviving worker will pick up the interrupted job after the lease expires and the retry delay passes. Restore the stopped worker with `docker compose up -d --no-build`.

## Where the guarantees come from

- **Submitting twice.** PostgreSQL has a unique constraint on the request key. A retry with the same body gets the original ID. Reusing that key for a different task returns HTTP 409.
- **Choosing work.** Each worker claims one ready row with `FOR UPDATE SKIP LOCKED`. Priority comes first, followed by due time and ID. A steady flow of urgent jobs can delay lower priorities.
- **Waking workers.** After committing a job, the API writes a short notification to Redis Streams. Idle workers also check PostgreSQL after a one-second read timeout. Losing the notification can delay a job, but the database still has it.
- **Handling crashes.** A worker renews a 15-second lease every three seconds. On expiry, a scheduler counts the lost attempt and schedules a retry. Results are accepted only from the current worker and attempt with a valid lease.
- **Handling repeated failures.** Retry delays start at one second and double. When attempts run out, the job goes to Dead letters. Manual retry resets the attempt count.
- **Recurring work.** Workers lock due schedule rows and commit each new job together with its next scheduled time. After downtime, one run covers missed ticks.

Execution is at least once within a bounded retry budget. A worker could finish an external action and crash before saving its result. Any new handler that calls another service should pass the job ID as an idempotency key if that service supports it. The built-in handlers are deliberately small and never execute user-supplied code.

## API

```sh
curl http://localhost:8080/api/jobs \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: count-001' \
  -d '{"kind":"WORD_COUNT","input":"three small words","priority":5,"maxAttempts":3}'
```

Use the returned ID with `GET /api/jobs/{id}`. A machine-readable OpenAPI description of these endpoints is in [openapi.yaml](openapi.yaml). Valid tasks are `WORD_COUNT`, `UPPERCASE`, `WAIT`, `FLAKY` and `FAIL`. Inputs are limited to 4,096 characters. Priority ranges from 0 to 9, delay from 0 to 86,400 seconds and attempts from 1 to 8.

A runnable single-file Java client that submits with a stable idempotency key and polls for the result is in [examples/java-client](examples/java-client/README.md).

| Request | What it does |
| --- | --- |
| POST /api/jobs | Submit a job with the Idempotency-Key header |
| GET /api/jobs | [Page through job summaries](#list-jobs) with optional state filtering |
| GET /api/jobs/{id} | Read input, result, errors and lease details |
| GET /api/overview?state=DEAD | Get totals, active workers, schedules and up to 100 matching jobs. `state` can be `ALL` (the default), `WAITING`, `RUNNING`, `SUCCEEDED` or `DEAD`; anything else returns 400 |
| POST /api/jobs/{id}/retry | Requeue a dead job |
| POST /api/schedules | Send a six-field UTC cron expression and a task, e.g. `{"cron":"0 */5 * * * *","task":{"kind":"WORD_COUNT","input":"hello","maxAttempts":2}}` |
| GET /api/schedules/preview?cron=… | Preview the next five run times in UTC without creating a schedule. URL-encode the cron expression. Invalid expressions and expressions with no next run return 400 |
| DELETE /api/schedules/{id} | Stop future runs |

### List jobs

To find older failures beyond the dashboard's 100 most recent matches, request a page:

```sh
curl 'http://localhost:8080/api/jobs?state=DEAD&limit=20'
```

The response contains a `jobs` array and a `nextCursor`. Pass that cursor unchanged as
`cursor` with the same filter to continue. Stop when `nextCursor` is `null`. An empty
page looks like `{"jobs":[],"nextCursor":null}`.

- `state` accepts `ALL` (default), `WAITING`, `RUNNING`, `SUCCEEDED` or `DEAD`.
- `limit` defaults to 50 and accepts integers from 1 through 100.
- Omit `cursor` on the first request. Invalid or empty values for any of these parameters return HTTP 400.

Jobs sort by creation time descending and then by ID descending. Each page starts
after the previous page's last job, so newer submissions do not shift the page
boundary. Jobs can change state between requests. Summaries omit task input,
request keys, results and errors.

## Tests and measurements

Run `mvn verify` with Java 21 and Docker for the PostgreSQL integration tests. Testcontainers creates a temporary database. For a standalone PostgreSQL server, point QF_TEST_URL at a disposable database named queueforge_test and set DB_USER and DB_PASSWORD. Tests truncate its queue tables.

Run `python scripts/smoke.py` against the running stack. For a load test, run `k6 run benchmarks/submit.js`.

In a short local Windows test, 10 virtual users submitted 200 word-count jobs and repeated every request once. All 400 HTTP requests succeeded. Each retry returned the original ID and the queue recorded 200 completed jobs. The 95th percentile HTTP duration was **8.76 ms**. This measures submission and retry responses over loopback, excluding the time jobs spent waiting for a worker.

## Development

Build the dashboard with `cd web && npm ci && npm run build`. From the repository root, `mvn package` bundles the dashboard and guide into the jar. Run `java -jar target/queueforge-1.0.0.jar` with DB_URL, DB_USER, DB_PASSWORD, REDIS_HOST and REDIS_PORT set for your services. Set WORKER=false for an API-only process.

Each worker prunes inactive heartbeat records at startup and then hourly. Set
`WORKER_HEARTBEAT_RETENTION_DAYS` (default 7) and
`WORKER_HEARTBEAT_CLEANUP_BATCH_SIZE` (default 500) to positive integers to
change the retention period or maximum rows removed per run. The dashboard
still shows workers seen within 15 seconds. Cleanup only removes heartbeat
records and leaves job leases and ownership intact.

Start optional monitoring with `docker compose --profile monitoring up -d`. Open [Grafana](http://localhost:3000), select Explore and choose QueueForge. Try `sum by (outcome) (queueforge_attempts_total)`. Prometheus discovers the API and workers separately. Counts reset when a process restarts.

For a code walkthrough, start with [JobStore](src/main/java/dev/queueforge/JobStore.java), [Worker](src/main/java/dev/queueforge/Worker.java) and the [concurrency tests](src/test/java/dev/queueforge/QueueTest.java).


## Contributors

Thanks to the people who helped make QueueForge more reliable and easier to use.

| Contributor | Merged work |
| --- | --- |
| [@subhamkar-codes](https://github.com/subhamkar-codes) | [Copy full job IDs](https://github.com/Devesh-Yadav10/QueueForge/pull/6) |
| [@Siddardha-CH](https://github.com/Siddardha-CH) | [Filter validation](https://github.com/Devesh-Yadav10/QueueForge/pull/8) and [retry verification](https://github.com/Devesh-Yadav10/QueueForge/pull/9) |
| [@shi1720](https://github.com/shi1720) | [Heartbeat cleanup](https://github.com/Devesh-Yadav10/QueueForge/pull/10) and [schedule previews](https://github.com/Devesh-Yadav10/QueueForge/pull/30) |
| [@mosTavassoli](https://github.com/mosTavassoli) | [Concurrent scheduler test](https://github.com/Devesh-Yadav10/QueueForge/pull/31) |

[See all contributors](https://github.com/Devesh-Yadav10/QueueForge/graphs/contributors)
