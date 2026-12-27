# Contributing to QueueForge

Thanks for helping improve this project. For nontrivial changes, open an issue or discuss the proposed behavior before investing in a large implementation.

## Your first contribution

1. Browse [good first issues](https://github.com/Devesh-Yadav10/QueueForge/issues?q=is%3Aissue%20state%3Aopen%20label%3A%22good%20first%20issue%22). Check existing comments and pull requests; share your intended approach before starting.
2. Fork the repository, clone your fork, and create a focused branch from the latest main.
3. Run the [README quickstart](README.md#run-it-locally) with Docker Compose. Open the dashboard on localhost:8080 and try a job. For source changes, use Java 21, Maven, Node.js 24 and Python 3 as needed (matching the CI environment).
4. Implement the issue's acceptance criteria and run the relevant checks below. Keep test databases disposable; never point tests at real job data.
5. Open a pull request against main and link the issue. Explain the change and its verification; ask questions if you need help. No minimum number of commits or pull requests is expected.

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
- Respect the [MIT license](LICENSE) and third-party attribution.

## Community expectations

Treat other contributors respectfully. Review feedback on its merits and avoid duplicate or low-value submissions. Do not request or offer reciprocal stars, artificial contributions, or approvals in exchange for engagement. Maintainers may ask for changes or decline contributions that do not improve the project.
