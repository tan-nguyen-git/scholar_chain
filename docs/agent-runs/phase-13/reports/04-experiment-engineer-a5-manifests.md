# Report 04: experiment-engineer, step a5 (experiment manifests, authoring only)

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 04: experiment-engineer, step a5 (Phase 13, stage S18 authoring only)". Timestamp: not recorded by the agent. Condensed by the orchestrator; agent-reported unless the orchestrator note says otherwise.

STATUS: COMPLETE. OWNER: experiment-engineer. No hook block reported. No project script, sbt, Docker, Terraform or AWS command run by the agent.

## Files created (agent-reported sha256 of each)
- `experiments/manifests/exp-a-pipeline-baseline-v1.yaml` (8a75410c...fa05)
- `experiments/manifests/exp-d-query-load-cloud-v1.yaml` (dc855500...92e8)
- `experiments/manifests/exp-d-query-load-local-fixture-v1.yaml` (9687b24b...a3d0)
- `experiments/manifests/exp-f-failure-recovery-v1.yaml` (5cf2d9ff...8e9a)
- `experiments/README.md` (d7dc44a0...6126): kept/cut table, budget arithmetic, cut reasons, blockers.
Modified: none; `scale-v1.yaml` unchanged (f85d1675...c931). Nothing under `reports/experiments/` or `load-tests/`; no raw results.

## Decisions for spec experiments A to F (agent)
- A Hadoop and Spark baseline: KEEP, real data (pinned 1k, 10k, 50k cohorts), proposed ceiling USD 5.00.
- B burst: CUT (fixed capacity only: emr variables "fixed; no managed scaling", `run-bounded-pipeline.sh` refuses more than 2 core nodes or any task group; a reduced B ~USD 3-4 by Phase 12 rates needs an infra change).
- C embedding backlog: CUT (no worker service, no embedding queue, no ECS scaling resource; `desired_count` limited 0-2).
- D query load: KEEP, reduced, two manifests: cloud real-data (concurrency 1, 2, 4, 8, one Fargate task, 600 measured requests, ceiling USD 3.00, about 0.45 AWS) and local fixture tier (USD 0, never combined with cloud results).
- E retrieval modes: CUT (rag runtime has no selectable mode; semantic context alone never answers; adding a mode is a rag-engineer production change).
- F failure and recovery: KEEP, reduced (missing-input Hadoop stage, recovery with new run id, repeated run id; at most 30 minutes extension of A's mapreduce window; ceiling USD 0.50; dead-letter step declared NOT EXERCISED).
Ceilings sum to USD 8.50, human to set; basis = Phase 12 estimates (`docs/infrastructure.md` section 7, all prices UNVERIFIED). Phase 12 estimate about 13.0 plus 8.50 is about 21.5, leaving about 3.5 for Anthropic, Voyage and reruns. No Anthropic or Voyage price invented.

## Commands run (agent-reported)
`git ls-files datasets/scale-cohorts`; `git status --short experiments load-tests reports`; grep/sed reads of Terraform, docs and rag source; `shasum -a 256`; a scratch replica of the script's awk readers on each manifest (parse results: exp-a cost 5.00, runs 3, 7 stopping items, 17 metrics, 4 inputs MATCH; exp-d-cloud cost 3.00, 6 items, no pinned inputs; exp-d-local cost 0, input conf MATCH; exp-f cost 0.50, runs 1, input MATCH; scale-v1 cohort paths ABSENT). This is NOT the script's dry mode.

## Assumptions
"Remaining of USD 25" = 25 minus the Phase 12 estimate (actual spend unknown); minimum EMR capacity = core 2; F assumes a missing S3 input makes the EMR step fail and the Catch state records it (UNVERIFIED; manifest says stop if not); window caps (2.0 h mapreduce, 1.5 h spark, 1 h for D) are proposals.

## Risks
Spec gate "one scale-out and one scale-in event" cannot be met by any kept experiment (human decision: accept limitation or fund reduced B). No manifest can run yet: `--execute` always refused (G5), registry empty, `production_commit` is `not_recorded`, pipeline spec files and question sets not authored, open blockers F4, F3/F8, D9, no AWS clients in `Main`, no load-generator script. exp-d-local pins `modules/services/container/scholarchain-local.conf` (untracked). Dry mode records new manifests as untracked until committed. `scale-v1.yaml` names cohort paths `dblp-doi-1k/10k/50k.jsonl.gz` that do not exist (files on disk are `dblp-1000/10000/50000.jsonl.gz` with the same sha256): left unchanged. The 100,000-work target is unreachable (largest pinned cohort 50,000).

## Manual action / routing (agent)
Human: review and set each ceiling, approve each manifest by sha256 later, decide the scale-event gap and B, decide whether A's EMR windows also serve the S15 run, check Anthropic and Voyage prices before approving D cloud. Owners for future runs: infra-engineer (execution path, load generator), factory-engineer plus human (registration), hadoop-engineer (F4), spark-engineer (F3/F8, pipeline specs), service-engineer (AWS clients in `Main`), rag-engineer and storage-engineer (D9), dataset-engineer (100k cohort), spark-engineer or service-engineer (portable fixture).

## Orchestrator observation (2026-11-13)
Ran `./scripts/run-experiment.sh --manifest <file>` in dry mode on all five manifests (offline; log `target/phase13-logs/a5-dryrun.log`). Each printed `RESULT run-experiment.sh OK exit=0 mode=dry status=DRY_RUN_VALIDATED` and `dry-run EXIT=0`. Gates printed FAIL as expected: G1 approval (no approval equals the manifest sha256, shas printed equal the agent's), G2 (manifest untracked, tree dirty; scale-v1 tracked-clean, tree dirty), G4 (registry EMPTY), G5 (no paid execution path), G3 cost bound only on the two cost-0 manifests (exp-d-local, scale-v1). scale-v1 printed three `input MISSING` lines for the cohort paths (the agent's finding confirmed). Not observed: manifest contents (not read by the orchestrator), any cost figure, the claims about EMR, rag or Terraform limits behind the CUT decisions.
