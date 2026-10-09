---
description: Run one controlled ScholarChain experiment or load test from a fixed manifest, recording immutable raw results. Routes to experiment-engineer. Cloud scale-out needs human approval.
argument-hint: <experiment-manifest-path>
---

Routing: the orchestrator sends this request to `experiment-engineer` (stage S18). The orchestrator does not run experiments inline.

Responsible agent: `experiment-engineer`. It owns `experiments/**`, `load-tests/**`, and `reports/experiments/**`. It executes registered scripts only. It never alters production algorithms, configuration, or results to improve a reported number.

Inputs: the experiment manifest path from `$ARGUMENTS`. The manifest names the hypothesis, the variables, the fixed seed or input snapshot, the metrics, the stopping rule, and the cost limit.

Gates:

1. The manifest exists and is complete. A missing or incomplete manifest returns BLOCKED-ON to the orchestrator, which asks the human architect to complete it. experiment-engineer does not complete its own hypothesis or cost limit.
2. The production code under test is at a recorded commit that `sbt check` passes on.
3. Scripts run only from the registry in `docs/agents.md` section 8. If none is registered, the owner is infra-engineer.
4. Any change to cluster size, instance count, or capacity needs human approval with a cost estimate first, and runs only through a registered script. Elasticity experiments use registered scripts, not raw AWS commands. Raw resize commands (such as `aws emr modify-instance-groups` and `modify-instance-fleet`) are denied by settings and by guard rule D6. Cluster creation (`aws emr create-cluster`, `run-job-flow`) is on the settings ask list and is still used only through a registered script.
5. Raw results are written once to an immutable location and are never edited. Summaries cite the raw file and its checksum.
6. A rerun is a new run with a new identifier. Failed runs are kept and reported.
7. Claims in the summary are limited to what the raw results show, with the uncertainty stated.

Output: the raw result paths and checksums, the summary in `reports/experiments/`, and the agent report contract.
