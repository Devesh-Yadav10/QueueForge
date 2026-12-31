# Surefire inventory

The starting baseline is a snapshot of the 13 plain JUnit test declarations in
QueueTest and ScheduleTimesTest at f10a5b6. It is not a record of a successful run.
Check it against the first clean Maven run before enforcing test loss.

After Maven verification, the pinned SuiteSentry action checks for both XML
files and reports counts in the job summary. Missing or invalid reports fail
the step. Test losses are informational during rollout. Maven continues to
decide whether assertions pass.

To refresh, use a clean default-branch run. Install the pinned SuiteSentry
revision in a virtual environment, then run from the repository root:

```sh
suitesentry ci/baseline.xml target/surefire-reports --manifest ci/expected-reports.txt --report-only
suitesentry-baseline target/surefire-reports candidate.xml
```

Investigate missing or skipped cases, check renamed tests against source and
review the candidate before replacing the baseline. Adjust the expected list
when adding or retiring test classes. Keep run logs out of the repository.
