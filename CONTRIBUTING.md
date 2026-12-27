# Contributing to QueueForge

Thanks for helping improve this project. For nontrivial changes, open an issue or discuss the proposed behavior before investing in a large implementation.

## Development and verification

- Use Java 21, Maven, Docker Compose and the existing React dashboard tooling.
- Run `mvn verify` with Docker available for PostgreSQL integration tests; use a disposable database if supplying `QF_TEST_URL`.
- Run `cd web && npm ci && npm run build` for dashboard changes.
- Start the local stack and exercise `python scripts/smoke.py` for end-to-end changes.
- For queue changes, cover retry, idempotency, lease expiry and concurrent claims where applicable; document any changed delivery guarantees.

## Pull requests

- Keep each pull request focused on an independent problem, and check for existing work first.
- Explain the problem, observable change, and how it was verified. Include a regression test when practical, and report any checks you could not run.
- If using AI tools, review the result personally, verify behavior, and describe material AI assistance accurately. Do not submit code you cannot explain or maintain.
- Do not commit credentials, generated files unrelated to the change, or private data.
- Respect existing licensing and third-party attribution. Check the repository's licensing status before copying or redistributing code.
