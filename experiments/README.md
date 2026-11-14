# ScholarChain experiments (stage S18)

Owner: experiment-engineer (`experiments/**`, `load-tests/**`, `reports/experiments/**`).
Authored 2026-11-13 in Phase 13, step a5, under human decision 6 ("Budget-fit subset"). Revised 2026-11-13 in repair round 1 (review findings T3-F2, F3, F6, F8, F11; manifest sha256 values changed) and in repair round 2 (execution scope, raw-archiving wording, scale-v1 paths; every manifest sha256 changed again), and in repair round 3 (script citations by name, exit 6 and 7 stop rules, D7 wording; the sha256 of exp-a, exp-d local and exp-f changed again). **Nothing here has been run, approved or priced from AWS.** Every manifest has `human_approval_required: true` and status `authored_not_approved_not_run`. No raw result and no report under `reports/experiments/` exists.

## Kept and cut (spec Phase 15, experiments A to F)

| Spec | Decision | Manifest | Data | Proposed ceiling (USD) | Reason |
|---|---|---|---|---|---|
| A Hadoop and Spark baseline | KEEP | [exp-a-pipeline-baseline-v1.yaml](manifests/exp-a-pipeline-baseline-v1.yaml) | real (pinned DBLP cohorts 1k, 10k, 50k) | 5.00 | Fits inside fixed minimum EMR capacity (1 + 2 m5.xlarge) with window caps; core of the "real data" requirement |
| B Hadoop and Spark burst | CUT | none | | (reduced version about 3.5, or about 4.3 with the S3 and KMS request allowance; see below) | No scaling exists to observe |
| C Embedding backlog | CUT | none | | not estimable | No worker service, work queue or scaling policy exists |
| D Query load, cloud | KEEP, reduced | [exp-d-query-load-cloud-v1.yaml](manifests/exp-d-query-load-cloud-v1.yaml) | real | 3.00 (of which about 0.45 AWS) | Levels 1, 2, 4, 8 on one task; request cap 600 |
| D Query load, local | KEEP, fixture tier | [exp-d-query-load-local-fixture-v1.yaml](manifests/exp-d-query-load-local-fixture-v1.yaml) | fixture export of unconfirmed provenance (D7 open) | 0 | The only load measurement possible without cloud; reported separately |
| E Retrieval modes | CUT | none | | (reduced version, Voyage plus a shared Neptune window) | No selectable retrieval mode exists; semantic-only cannot answer by design |
| F Failure and recovery | KEEP, reduced | [exp-f-failure-recovery-v1.yaml](manifests/exp-f-failure-recovery-v1.yaml) | real (recovery run) | 0.50 | Runs in an extension of A's mapreduce window |

Every ceiling is PROPOSED for the human to set. It is an abort line, not a measurement. Its basis is the Phase 12 ESTIMATES in `docs/infrastructure.md` section 7, where every price is UNVERIFIED, and each manifest's `cost_limit_basis` shows the arithmetic. Anthropic and Voyage prices are not known to the repository, and no figure for them is invented here.

[scale-v1.yaml](manifests/scale-v1.yaml) is the earlier local planning manifest (cost 0). Repair round 2 (2026-11-13) corrected its three cohort paths to `dblp-1000`, `dblp-10000` and `dblp-50000.jsonl.gz` (the pinned sha256 values were already right and are unchanged; the old `dblp-doi-*` names do not exist), and added `human_approval_required: true`, `execution_scope: cloud` and `production_commit` (sha `not_recorded`). Its file sha256 changed, and it is not approved.

Execution scope (gate G3 of `scripts/run-experiment.sh`): the D local manifest declares `execution_scope: local_only` (cost 0, and it names no cloud script and no S3 URI). A, D cloud, F and scale-v1 declare `execution_scope: cloud` explicitly, although an absent key also means cloud. scale-v1 has cost 0 and cloud scope, so G3 fails for it on purpose: it authorizes no run of its distributed measurements.

Raw archiving: the `metrics.raw_archiving` key of each of the four Phase 13 manifests (A, D cloud, D local, F; `scale-v1.yaml` has no such key) states what `scripts/archive-evidence.sh` would gather, read from its header and code, not run. Files over the size limit, symbolic links, plan or state files and secret-class names are listed but not copied and get no `MANIFEST.sha256` line.

## Budget arithmetic (estimates, UNVERIFIED prices)

| Item | USD | Source |
|---|---|---|
| Phase 12 worst case of one bounded run, all AWS, including the standing cost to 2026-11-30 | about 13.0 | `docs/infrastructure.md` section 7 |
| Proposed ceilings A + D cloud + D local + F | 8.50 | this directory |
| Sum | about 21.5 | |
| Left of USD 25 for Anthropic and Voyage in S08 and S15, and any rerun | about 3.5 | not estimated anywhere |

What has been spent so far is not known to this agent. No account existed at Phase 12. The human checks billing before approving anything. If the human decides that A's cluster windows also serve as the S15 integrated run's EMR windows, about USD 5.7 of the Phase 12 EMR rows is not paid twice. That is a human decision, not assumed here.

## Why B, C and E are cut

- **B (burst).** The spec wants EMR managed scaling or a fleet response, with requested, provisioned and released capacity over time. The repository has fixed capacity only. `infra/terraform/modules/emr/variables.tf` describes `core_instance_count` as "fixed; no managed scaling", with a 1 to 4 validation. `scripts/run-bounded-pipeline.sh` refuses a core count above the baseline (default 2, ceiling 4) and refuses any task group. Under `docs/agents.md` section 7, a scale change needs the human's approval with a cost estimate. A reduced B would rerun the 50k cohort with managed scaling between 2 and 4 core nodes. That needs an infra-engineer Terraform change and a script ceiling change. Cost basis (estimate, Phase 12 rates in `docs/infrastructure.md` section 7, prices UNVERIFIED): one cluster window of 2.75 h (0.25 h start, at most 2.0 h of executions as in A's mapreduce cap, 0.5 h idle), with up to 5 nodes (1 primary and 4 core `m5.xlarge`, assumed held at the scaling maximum for the whole window as an upper bound), at about USD 0.248 per node-hour (USD 0.745 per hour for 3 nodes, divided by 3). That is 2.75 h x 5 x 0.248 = about USD 3.41, plus the EMR interface endpoint 2.75 h x 0.02 = about USD 0.06, so about USD 3.5; with the USD 0.85 S3 and KMS request allowance of one bounded run, about USD 4.3. The 2.0 h cap would be a human stop rule, not a code bound, as in A. With A, D and F, that leaves no room for Anthropic and Voyage.
- **C (embedding backlog).** No embedding worker service, embedding queue or ECS scaling policy exists. The workflow module creates only the run-events queue and its dead-letter queue (`infra/terraform/modules/workflow/main.tf` header). `modules/compute` has no scaling resource, and `desired_count` is limited to 0 to 2. Embedding generation is a batch runner in `modules/rag`. A reduced C needs new work from service-engineer or rag-engineer and infra-engineer, plus Voyage spend that is not priced.
- **E (retrieval modes).** The rag runtime has no setting that selects graph-only, vector-only or fused retrieval. A grep of `modules/rag/src/main` found no such mode. By design, semantic context alone never answers (`docs/runtime-agents.md` stages 6 and 7, outcome `ABSTAINED_EVIDENCE`). OpenSearch is not deployed, and embedding dimension item D9 is open. Adding a mode would change a production algorithm, which belongs to rag-engineer and not to this agent. Graph and semantic retrieval are already evaluated separately by the rag evaluation runner (`docs/runtime-agents.md`, "evaluated SEPARATELY"). That is S10 and Phase 16 evaluation work.

**Consequence for the spec gate.** The Phase 15 gate requires "at least one scale-out and one scale-in event". No kept experiment can show one: A and F use fixed capacity, and D uses one task with no scaling policy. This gap needs a human decision. The options are to accept it as a stated limitation, or to fund the reduced B through an infra-engineer change.

## How a manifest is used

1. Dry validation (no cloud, no cost): `scripts/run-experiment.sh --manifest experiments/manifests/<file>`. The script writes a record under `target/experiment-runs/`.
2. Before approval, a manifest revision fills in `production_commit` (the commit, plus the log of a passing `sbt check` on it) and pins the pipeline spec files or question sets with sha256.
3. The human approves the file by its sha256 and sets its ceiling. The script revision of 2026-11-13 refuses every `--execute` (gate G5). A paid run needs a later, registered revision (`docs/agents.md` section 8).
4. Raw results are written once with checksums and never edited. Failed runs are kept. Fixture-data and real-data results are never combined.

## Open blockers (owners)

- **B-UPLOAD, cohort upload with sha256 verification (A and F): infra-engineer, Phase 15.** No script uploads a pinned cohort to the raw bucket or checks the uploaded object against its pinned sha256. The only S3 copy in `scripts/run-bounded-pipeline.sh` is the job jar (the single `s3 cp` of the job jar, in step 6 "job-artifacts", read 2026-11-13; cited by name, not line number, because infra-engineer edits that script). Until a registered script does both, A and F cannot be reproduced from the repository, and the S3 input has no provenance link to the pinned file (human decision D3, Phase 13: recorded as a named blocker, script built in Phase 15).
- Execution path in `run-experiment.sh`, and a load-generator script for D: infra-engineer.
- Script registration: factory-engineer, then human ratification.
- Hadoop cluster entry point (F4): hadoop-engineer. Spark load names (F3, F8): spark-engineer. Pipeline spec files for A and F: stage owners.
- AWS clients in services `Main`: service-engineer, Phase 14 or later. Embedding dimension D9: rag-engineer and storage-engineer.
- 100,000-work cohort (the largest pinned cohort is 50,000): dataset-engineer.
- Fixture export for D local: the container mount is solved by `Main --uri-prefix-map` (Phase 13 step a1c; `smoke-test.sh --local` passed twice: `target/phase13-logs/smoke-local-3.log` and `target/phase13-logs/smoke-local-4.log`, each with `RESULT smoke-test.sh OK exit=0 ... passed_checks=11` at line 49; local container, dirty tree), but the export is git-ignored and unpinned. The provenance of this export, the Phase 8 `dblp-1000` export, is unconfirmed (human decision D7 open, review finding T3-F15), so results from it are reported separately and must be re-labelled if it is confirmed to be the real pinned cohort; `data_class: fixture_data` stays as authored until the human decides D7.
- Window caps in A and F are human stop rules. No code stops an execution or a cluster at a cap; the code-bounded worst case is the Phase 12 figure (`docs/infrastructure.md` section 7), itself UNVERIFIED (each manifest's `cost_limit_basis`).
