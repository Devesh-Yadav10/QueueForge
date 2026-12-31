# QueueForge roadmap

These priorities guide discussion. Check the linked issues for current scope and assignments before starting.

## Now · Make failures easier to reproduce

- Cover job submission limits ([#40](https://github.com/Devesh-Yadav10/QueueForge/issues/40)), retry conflicts ([#41](https://github.com/Devesh-Yadav10/QueueForge/issues/41)) and schedule deletion ([#42](https://github.com/Devesh-Yadav10/QueueForge/issues/42)) with isolated integration tests.
- Improve dashboard feedback and accessibility ([#32](https://github.com/Devesh-Yadav10/QueueForge/issues/32), [#35](https://github.com/Devesh-Yadav10/QueueForge/issues/35), [#38](https://github.com/Devesh-Yadav10/QueueForge/issues/38)).
- Document the HTTP API ([#20](https://github.com/Devesh-Yadav10/QueueForge/issues/20)) and show how a Spring service submits work safely ([#27](https://github.com/Devesh-Yadav10/QueueForge/issues/27)).

## Next · Test recovery and support larger queues

- Verify worker recovery during a Redis outage ([#24](https://github.com/Devesh-Yadav10/QueueForge/issues/24)).
- Add stable pagination ([#19](https://github.com/Devesh-Yadav10/QueueForge/issues/19)) and browser tests for submission and filtering ([#25](https://github.com/Devesh-Yadav10/QueueForge/issues/25)).

## Later · Prepare for longer-running installations

- Establish versioned migrations ([#11](https://github.com/Devesh-Yadav10/QueueForge/issues/11)) before expanding persistent history ([#22](https://github.com/Devesh-Yadav10/QueueForge/issues/22)) and retention ([#18](https://github.com/Devesh-Yadav10/QueueForge/issues/18)).
- Review authentication ([#12](https://github.com/Devesh-Yadav10/QueueForge/issues/12)) and trusted handler boundaries ([#13](https://github.com/Devesh-Yadav10/QueueForge/issues/13)) before broadening deployment.

[Find an available first issue](https://github.com/Devesh-Yadav10/QueueForge/issues?q=is%3Aopen+is%3Aissue+no%3Aassignee+label%3A%22good+first+issue%22) · [Contribution guide](CONTRIBUTING.md)
