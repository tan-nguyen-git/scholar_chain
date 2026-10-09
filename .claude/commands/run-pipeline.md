---
description: Run one bounded ScholarChain data pipeline with a fixed input sample and recorded provenance. Registered-script, multi-stage, and cloud runs route to deploy-engineer. A local single-stage sample run may be run by that stage's owner. Cloud runs need human approval.
argument-hint: <bounded-input-manifest> <environment: local | emr-sample>
---

Routing: the orchestrator sends this request by run type. Stage owners own the code they run: hadoop-engineer for MapReduce (S04), entity-resolution-engineer for matching (S05), spark-engineer for graph jobs (S06), and storage-engineer for loads (S07 and S09). Subagents do not call one another, so the orchestrator sequences the stages.

Responsible agent, by run type:

- `local` single-stage sample run: the owner of that stage, during its own stage. It runs only its own stage's code, on a bounded sample in the repository. It needs no cloud access, no registered script, and `sbt check` passing. It is one of hadoop-engineer, entity-resolution-engineer, spark-engineer, or storage-engineer.
- Every other run: `deploy-engineer` (stage S15), execution only, through a script registered in `docs/agents.md` section 8. This covers every run through a registered script, every multi-stage pipeline run, and every `emr-sample` or other cloud run. deploy-engineer never edits pipeline code and never edits the data manifest.

Inputs: a bounded input manifest from `$ARGUMENTS`. It names the dataset snapshot, the sample size, and the expected output counts. The manifest belongs to dataset-engineer.

Gates:

1. `sbt check` passed on the current sources, and the marker is newer than the sources.
2. The input manifest exists in `datasets/` and validates against its schema. Its license record is present.
3. A deploy-engineer run uses only a registered script. If none is registered for this stage, the owner is infra-engineer. A `local` single-stage sample run by the stage owner needs no registered script, and it must not touch any cloud resource.
4. `local` runs need no cloud access. `emr-sample` runs and every other cloud run need a human approval that names the cluster size and the estimated cost, and are executed only by deploy-engineer. Without the approval, the result is BLOCKED-ON, owner: human architect.
5. The run, local or cloud, writes a run manifest with a run identifier, the input snapshot identifier, the script or code version, and the counters. Every output record carries provenance (`docs/agents.md` section 3 and CLAUDE.md).
6. Rejected records, in a local or cloud run, are counted and written in the rejected-record format. They are never dropped silently, and the report states the rejected count.
7. The run output is compared with the expected counts. Any mismatch is reported as FAILED with the diff. It is not adjusted.

Output: a run record with the exact command, its observed output, the counters, the rejected-record count, and the run identifier, using the agent report contract.
