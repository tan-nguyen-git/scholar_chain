# Elasticity plan v3: design C, three concurrent 10k jobs on one managed-scaling cluster (STATUS: DESIGN ACCEPTED by the human on 2026-11-20; the window is NOT approved; nothing run)

Author: experiment-engineer (stage S18, planning only), 2026-11-20. Supersedes nothing: plan v2 (`reports/experiments/elasticity-scaled-window-plan-v2.md`) and the results report (`reports/experiments/exp-b-scaled-window-results-v1.md`) stay as written. This plan touches no manifest, script, Terraform file or `docs/agents.md`. No AWS call, registered script, sbt, commit or Terraform command was run to write it. It authorizes no spend. Every price is an ASSUMED list price, to be re-checked by the human.

Label key: OBSERVED = read in a repository file or raw file in this session (source named). COMPUTED = derived by me with stated arithmetic from OBSERVED or ASSUMED values. RELAYED = told to me by the orchestrator or the human, not read in a source. ASSUMED = reasoned or remembered. UNVERIFIED = not checked and able to change the plan. INFERRED = my reasoning from observations.

Status update 2026-11-20 (experiment-engineer), three separate things that must not be confused: (1) the instructor approved the experiment as a topic (RELAYED); that is not an approval of the window and not an approval of any spend. (2) The human ACCEPTED this plan as a design on 2026-11-20 ("Accept all recommended", Update 7 of `target/phase15-logs/smoke-approval-2026-11-19.md`, which I read), with these choices: design C, J2 and J3 at about t0 + 5 min, N = 10 with Minimum as primary statistic, ceiling USD 3.50, time stop t0 + 130 min, idle timeout 2400 s, drain at about t0 + 45 min, the human starts the three invocations and commits, a Terraform-only change needs no full sbt check but a review, the spec stays unchanged. Update 8 (RELAYED by the orchestrator, AskUserQuestion of 2026-11-20, after the S13 review) raised the human cost stop from USD 2.50 to USD 2.80 and added `TF_VAR_pipeline_step_timeout_seconds=10800` at plan time. (3) The WINDOW is approved by nobody yet: it needs the approval items AP1 to AP11 of `experiments/manifests/exp-b-elasticity-concurrent-v3.yaml`. The former placeholders `TO BE CONFIRMED BY INFRA REPORT` (TBC-INFRA) are filled below with the infra-engineer's facts, RELAYED by the orchestrator (the infra-engineer's read-only analysis) unless I name a source I read. The Terraform names and defaults I also READ in `git diff HEAD -- infra`. The orchestrator dispatched the infra-engineer for the Terraform change; the code review could not verify authorship.

## 0. Starting facts

### 0.1 Facts from the previous window (OBSERVED in `experiments/raw/exp-b-scaled/` and the results report, not re-measured)

| # | Fact | Source |
|---|---|---|
| P1 | One 10k step, 1 primary + 1 core m5.xlarge, managed scaling 1 to 3 (policy read back: Min 1, Max 3, MaximumCore 3), spec `maxExecutors=6`. No extra core node: one CORE instance ever created, CoreNodesRequested max 1 in 43 datapoints. | results report section 3 |
| P2 | Step 2228.4 s; baseline (fixed 1 core, `maxExecutors=2`) 2246.7 s. | results report section 3 |
| P3 | ContainerPending: maximum 10; per-minute Maximum above 0 in 21 consecutive minutes; Average above 0 in the same minutes; per-minute Minimum 0 in all 40 minutes. AppsPending max 0, AppsRunning max 1. | results report section 3 |
| P4 | MemoryTotalMB 12288, MemoryAllocatedMB max 8960 (equals driver 4864 + executor 4096), MemoryAvailableMB min 3328 (27.083 percent free) from 03:50Z while the step ran. ContainerAllocated max 2. | results report section 3 |
| P5 | The cause of the missing scale-out is NOT established (hypotheses H-a to H-f, all UNVERIFIED). | results report section 5 |
| P6 | Idle auto-termination: configured 1200 s; the cluster ended 1403.5 s after the step End (203.5 s later than the setting; why is UNVERIFIED). | results report section 3 |
| P7 | The CloudWatch ContainerPending sample count per minute was not requested, so the previous window could not say how many samples each minute held. This plan requests SampleCount (section 6). | results report section 3 caveat |
| P8 | Cluster creation to step start was 363 s in the scaled window (13 min in Stage 0 window 3); cluster ready in 289.8 s. | results report section 2 |
| P9 | Per-job cost model: window cost computed about USD 0.58 to 0.61 for 1.11 h of cluster life (2 nodes). | results report section 6 |

### 0.2 Facts about the spec, scripts and Terraform (OBSERVED, read today)

| # | Fact | Source |
|---|---|---|
| S1 | The scaled spec: driver 4g + 768m overhead (4864 MiB), executor 3g + 1g overhead (4096 MiB), executor cores 2, dynamic allocation enabled, min 1, initial 1, max 6, shuffle tracking on, 48 shuffle partitions. Output `out=s3://@CURATED@/experiments/elasticity-v1/out/10000/run=@RUN_ID@`, checkpoint `scratch/spark-checkpoint/run=@RUN_ID@`, both keyed by run id, so separate runs write separate prefixes. The input prefix is shared and read-only. Spec sha256 `c1a43ac429d8a66e68f8c31daf36594239d8c5141a930c86681a3d87f174e10f` (re-measured today, equal to the approval record). | `scripts/pipeline-specs/exp-b-spark-10000-scaled.json` |
| S2 | The previous manifest sha256 is `c67b4bb9c8b2d147668dda65f1a59107d7a738527a3e1cd873044fe45e9fd6a1` (re-measured). Design C needs a NEW manifest (section 7). | shasum |
| S3 | The Terraform module hard-coded `step_concurrency_level = 1` in the committed version (grep result earlier in this session, line 210 of `infra/terraform/modules/emr/main.tf`). The working tree now shows four uncommitted modified files (`git status --short`): `infra/terraform/environments/course/main.tf`, `environments/course/variables.tf`, `modules/emr/main.tf`, `modules/emr/variables.tf`. In them I READ the names: module variable `step_concurrency_level` (valid 1 to 256), course variable `emr_step_concurrency_level` (valid 1 to 3), passed as `step_concurrency_level = var.emr_step_concurrency_level`. The module comment says "Default 1 keeps all earlier behaviour". This is another agent's work in progress, uncommitted and unreviewed. CONFIRMED (RELAYED by the infra report, and READ by me in `git diff HEAD`): module variable `step_concurrency_level` (default 1, validation 1 to 256; the range is from memory of the EMR API and UNVERIFIED), environment variable `emr_step_concurrency_level` (default 1, validation 1 to 3), plumbed in `environments/course/main.tf`; exactly four files modified (`modules/emr/main.tf`, `modules/emr/variables.tf`, `environments/course/variables.tf`, `environments/course/main.tf`). `terraform fmt -check` and `terraform validate` were run by the orchestrator (RELAYED as observed: fmt-check exit 0, validate Success, 4 files, 37 insertions, 2 deletions; I did not run them). Whether a live cluster is updated in place or replaced when the value changes is UNVERIFIED, so the value is set BEFORE the cluster is created. The change is uncommitted. The independent S13 review of it returned APPROVE WITH FINDINGS (RELAYED), whose findings are applied in this revision. | working tree, read-only grep |
| S4 | `scripts/run-bounded-pipeline.sh` starts one Step Functions execution named `<run id>-<phase>` and polls it; it checks the live CORE count against `SC_OPS_EMR_CORE_BASELINE` at start; it runs `sbt packageJobs` only if the jar for HEAD is absent from S3; state is written to `target/pipeline-runs/<runId>-<phase>.json` (script lines 367, 582 to 586, 361 to 363, 444, 500 to 540). Its current sha256 `e01a14f942ba946f9506a59709de3a5e4ddc08e04162a6a0f4cfdae119348c1e` equals the value in `docs/agents.md` section 8 (read today). I found no lock file or shared temp file in a grep for `flock`, `mktemp`, `lock` (only the `SC_OPS_RUN_DIR` directory), but I did not read the whole script for concurrency safety. CONFIRMED (RELAYED, infra-engineer read the script): three invocations can overlap with distinct `--run-id` values; the capacity check counts the live CORE instances at each start, so `SC_OPS_EMR_CORE_BASELINE=3` is needed for all three; outputs, checkpoints, provenance files and run manifests are keyed by run id; the script is NOT edited (the manifest diff rule would show any edit). JAR RACE: the jar for HEAD must be in S3 before jobs 2 and 3 reach step 6, otherwise two sbt builds could race; so J1 starts alone, its line `SCHOLARCHAIN STEP 6/10 job-artifacts OK` is awaited, t0 is recorded, and J2 and J3 start about 5 minutes later; the tree stays clean and HEAD constant. This replaces the earlier rule of 2.2 that waited for the EMR step state RUNNING. CLEAN-TREE GATE (S13 finding F1, RELAYED): the script refuses when `git status --porcelain` is not empty (its step 2), for each invocation. Therefore, from the start of J1 until the scripts of J2 and J3 have passed their step 2, NOTHING is written under the repository except under `target/` (see 2.2a). | script, grep |
| S5 | `git diff --name-only a6cc5fb HEAD -- modules project build.sbt prompts` printed nothing today (Scala identical to the checked commit). Uncommitted Terraform edits exist (S3), and nothing in `scripts/` is modified (`git diff --name-only HEAD -- scripts` printed nothing). | git, read-only |
| S6 | The state machine (Step Functions) uses `elasticmapreduce:addStep.sync` for the Spark stage (README and the role file name it; I did not read the state machine definition). CONFIRMED (RELAYED, read from the scripts and Terraform by infra-engineer, not run): `elasticmapreduce:addStep.sync`, `ActionOnFailure` CONTINUE, step timeout 7200 s (a Terraform variable, `pipeline_step_timeout_seconds`, whose existence I READ in `environments/course/variables.tf` and `main.tf`; Update 8 sets it to 10800 at plan time), execution timeout 14400 s unchanged, no lock or idempotency key; the EMR step name is the constant `spark-analytics` for all three steps, so steps are identified by step id and by the `run=` argument; `exportRun=` is the same input constant in all three. That concurrent executions do not collide in practice is NOT observed (UNVERIFIED until the window). | `infra/terraform/README.md` line 495, `modules/identity/roles_workflow.tf` line 23 |

### 0.3 What depends on the infra report (summary)

1. The exact Terraform variable name and range for step concurrency (S3, section 2.1, section 7 item 4). ANSWERED: the names `step_concurrency_level` and `emr_step_concurrency_level` are confirmed by the infra report (RELAYED) and were read by me in `git diff HEAD` (see S3); the 1 to 256 range is from memory and UNVERIFIED.
2. Whether `run-bounded-pipeline.sh` may be started three times at once, and whether any edit to it was made (sha256 gate, S4; section 2.4, section 7).
3. Whether the Step Functions state machine can run three executions at once and how each creates its EMR step (S6; section 2.4, section 8 risk R7).
4. The set of files in the final Terraform diff and what `plan.sh` will show (section 7 item 5).
5. Whether the step-concurrency change is accepted by EMR with the release label in use, `emr-spark-8.1.0` (UNVERIFIED; my recollection that EMR supports step concurrency from release 5.28 is ASSUMED).

## 1. Question, hypotheses and what the experiment can and cannot support

RELAYED, the instructor's reply relayed by the human on 2026-11-20 (I did not read the reply): the elasticity experiment is approved; no larger dataset or additional expensive experiment is needed; a low-cost workload variation is requested; scaling is not guaranteed; if none occurs, document the observed demand and explain why; do not force scale-out; report what happened; stay within the USD 25 cumulative budget. The numbered instructions (1 to 5, step concurrency 3, dynamic allocation enabled, record node count and pending containers at each phase with execution time and total cost) are followed in section 2.

Question. When the load on a 1 core node cluster with managed scaling 1 to 3 rises from one 10k Spark job to three concurrent 10k jobs, does EMR add core nodes (scale-out), and when the jobs have finished does it remove them (scale-in)? If not, what demand was observed?

Three workload phases (the instructor's):

| Phase | Definition (all UTC from AWS or from the submission log) | Expected demand (INFERRED, section 2.3) |
|---|---|---|
| A, initial demand | job 1 step Start (t0) to the submission of jobs 2 and 3 (t0 + about 5 min) | one driver + one executor, as in the previous window; about 3 minutes of steady data only, because the previous window's first pending container appeared about 2 minutes after the step start (03:47:19Z to 03:49Z, OBSERVED) |
| B, increased demand | submission of jobs 2 and 3 to the End of the last step | two more drivers (4864 MiB each) cannot be placed beside job 1 on one node (3328 MiB free, P4), so applications queue |
| C, declining demand | End of the last step to the start of teardown (or to cluster end, whichever is first) | no running application; scale-in possible only if a node was added |

Hypotheses (pre-registered, none confirmed by the human yet):

- H1 (scale-out): during phase B, EMR adds at least one core node while a step is RUNNING.
- H2 (scale-in): during phase C, or earlier, EMR removes at least one core node before the cluster ends, with state-change evidence.
- H3 (determinism): each of the three outputs equals the local reference by the CmpNorm method.
- No speed hypothesis. The speed question is not asked here. Step times are recorded and reported, not tested against a band.

What the experiment can support: an existence statement for this one cluster shape and this one job, with three concurrent runs, with AWS timestamps; the demand profile at each phase (pending containers, pending applications, YARN memory, node count); the cost; output equality for three runs.

What it cannot support: any claim about managed scaling in general; any speedup or efficiency claim (n=1 window); any statement on 50k or larger data; a cause for a missing scale-out beyond what the recorded metrics and the documentation the human reads can support (section 3.4); cost-efficiency; behaviour with other job mixes. A missing scale-out means none under this configuration. Whether the window demonstrates "meaningful changes in workload" in the instructor's sense is the instructor's judgement, not the plan's.

What changed against the previous window (the independent variable of this window): the demand is raised by two additional jobs and step concurrency allows them to run at the same time. The previous window held demand constant, and the pending signal there flickered (Minimum 0 every minute). This window is designed to give a steadier signal (pending applications), which is INFERRED, not known.

## 2. Exact design

### 2.1 Cluster settings

| Setting | Value | Label |
|---|---|---|
| Release, applications | `emr-spark-8.1.0`, Spark (Terraform default) | OBSERVED in previous window |
| Instances | 1 primary + 1 core, m5.xlarge on demand, no task group, no Spot | OBSERVED (previous window) |
| Managed scaling | Instances unit, min 1, max 3 (core group, `MaximumCore` 3), unchanged | OBSERVED (policy read back) |
| Step concurrency level | 3. Terraform variable `emr_step_concurrency_level` (course) feeding `step_concurrency_level` (module). | names READ in the uncommitted working tree and CONFIRMED by the infra report (RELAYED) |
| Idle auto-termination | 2400 s (see 2.5 for the choice) via `TF_VAR_emr_idle_timeout_seconds=2400` (module validates 600 to 7200) | variable name OBSERVED in plan v2 F7 and course variables; value is a proposal |
| Other flags | `TF_VAR_enable_emr_spark=true`, `TF_VAR_enable_emr_mapreduce=false`, `TF_VAR_emr_core_instance_count=1`, `TF_VAR_emr_managed_scaling_min=1`, `TF_VAR_emr_managed_scaling_max=3`, `TF_VAR_emr_step_concurrency_level=3`, `TF_VAR_emr_idle_timeout_seconds=2400`, `TF_VAR_pipeline_step_timeout_seconds=10800` (Update 8), plus the earlier non-default project `TF_VAR_*` (names only, never values) | OBSERVED (manifest v2 `terraform_settings_to_export`) |
| Script environment | `SC_OPS_EMR_CORE_BASELINE=3` | OBSERVED (manifest v2) |
| Spark dynamic allocation | enabled, as in the spec (`maxExecutors=6`, no spec change in this window) | OBSERVED (spec) |
| Spec | `scripts/pipeline-specs/exp-b-spark-10000-scaled.json`, unchanged, same sha256 | OBSERVED |

No change to spec, Spark code or Scala. The only production-side change is the Terraform step-concurrency setting, authored by infra-engineer, reviewed in the plan (section 7).

### 2.2 The three runs

| Job | Run id | Submission | Output prefix | Checkpoint |
|---|---|---|---|---|
| J1 | `run-<uuid4 a>` | t0 (cluster WAITING and human go) | `experiments/elasticity-v1/out/10000/run=<a>/` | `scratch/spark-checkpoint/run=<a>` |
| J2 | `run-<uuid4 b>` | t0 + about 5 min (target 300 s, tolerance +/- 60 s, actual time logged) | `.../run=<b>/` | `.../run=<b>` |
| J3 | `run-<uuid4 c>` | same minute as J2 (within 30 s, logged), second terminal | `.../run=<c>/` | `.../run=<c>` |

The three run ids are distinct, lowercase version-4 UUIDs with the `run-` prefix (the script's grammar, OBSERVED in manifest v2). The run ids are chosen by the human before the window and written in the approval record. Invocation of each: one `./scripts/run-bounded-pipeline.sh --phase spark --pipeline-spec scripts/pipeline-specs/exp-b-spark-10000-scaled.json --dataset-id dblp --dataset-version 2026-11-01 --sample-size 10000 --run-id <id> --i-acknowledge-the-usd-25-budget --timeout-seconds <T>` (three overlapping invocations: CONFIRMED by the infra report, RELAYED). `<T>`: the script accepts 60 to 14400 (OBSERVED in manifest v2, maximum 14400). DECIDED for the manifest: `--timeout-seconds 7200` for all three (the earlier proposal 10800 is dropped). Why: it is 120 minutes and below the maximum; J3 starts about t0 + 5 and, with no scale-out and no stall, ends about t0 + 111 (COMPUTED, 2.3), so its script wait is about 106 of 120 minutes, a margin of about 14 minutes (a lower bound of the job time, queue hand-over ignored); if the wait ends first the script exits 7, which means the WAIT ended and not that the step failed. The script wait never stops the EMR step; the human's stop does. The workflow step timeout is a separate limit (Update 8: 7200 s raised to 10800 s through `TF_VAR_pipeline_step_timeout_seconds=10800`; the execution timeout 14400 s is unchanged), see R17.

### 2.2a Writes to the repository during the window (S13 finding F1, rule)

The run script's step 2 refuses a dirty tree (`git status --porcelain` not empty), for each of the three invocations. J2 and J3 start about 5 minutes after J1 and pass their step 2 only then. Therefore:

1. BEFORE job 1 starts, the human commits everything that belongs to the window: this plan, the manifest, both capture scripts and the four Terraform files. The tree must be clean when J1 starts (the diff rule and `git status` show it).
2. From the start of J1 until the scripts of J2 and J3 have printed that they passed step 2, nothing is written under the repository except under `target/` (no raw files, no submission log, no live samples inside `experiments/` or `reports/`). The submission log, the live poll notes and any scratch live outside the repository or under `target/`.
3. The capture scripts write to `target/exp-b-concurrent-capture/` by default (not into `experiments/`), including their command log, redaction log and checksum file. After all three scripts have passed step 2 (and in practice after the last step End, when the capture runs), the human or experiment-engineer copies the directory into `experiments/raw/exp-b-concurrent/` and appends the logs (the copy step is in the header of the capture script). Raw files are not edited by the copy.
4. `target/` is ignored by git (the run script writes its run records there, OBSERVED in manifest v2 and the previous captures), so writes there do not dirty the tree.

Exit code 7 means the WAIT ended, not that the step failed. The step state is read from EMR first (manifest v2 rule, carried).

The jar must be in S3 before J2 and J3 start: J1's invocation builds and uploads it if absent (the script runs `sbt packageJobs` if the jar for HEAD is absent, S4), so J2 and J3 start only after J1's script has printed `SCHOLARCHAIN STEP 6/10 job-artifacts OK` (CONFIRMED rule, RELAYED; it supersedes "after J1's step is RUNNING"). t0 is the UTC time of that line, and J2 and J3 start about 5 minutes later. Whether J1's EMR step has started by then is not known; phase boundaries use the AWS step timestamps.

The jar for the NEW HEAD does not exist yet (S13 finding F6): committing moves HEAD, and the jar is keyed by HEAD. So J1 builds it AFTER the cluster is up, because the script cannot run before the cluster exists (it needs the cluster id). The window clock (apply to t0) and the cost therefore include that build. The earlier builds took about a second when the sbt outputs were up to date; a clean build takes longer, how much is UNVERIFIED. Each extra minute at 2 nodes costs about USD 0.009 plus endpoints (COMPUTED), so a 10 minute build adds about USD 0.09 to 0.10; the 8-minute apply-to-step allowance in 4.2 does not cover it and the stop rules count it. One sbt at a time (`docs/agents.md` section 16 rule 2): sbt runs only inside J1's invocation, if at all; nothing else may run sbt in that period. HEAD must stay the same commit for the three invocations (the jar is keyed by HEAD, OBSERVED in manifest v2), so no commit between them.

Identifying the steps afterwards: because the state machine gives all three EMR steps the same name `spark-analytics` (RELAYED), step identification uses the `run=` argument in `describe-step` output (the step args carry `run=<id>`, OBSERVED in the spec).

### 2.3 YARN arithmetic (reasoned; every line UNVERIFIED unless a raw file is named)

Inputs. Node memory 12288 MiB (OBSERVED: MemoryTotalMB 12288 in `cw-MemoryTotalMB.json`), 4 vCores (RELAYED, plan v2 F5). Driver container 4864 MiB, executor container 4096 MiB, executor cores 2 (OBSERVED, spec). Minimum footprint of one job (driver + the 1 initial executor): 8960 MiB (OBSERVED as MemoryAllocatedMB max 8960). Free beside one job on one node: 12288 - 8960 = 3328 MiB (OBSERVED, MemoryAvailableMB 3328). YARN rounding and the resource calculator (memory only or memory + vCores) are UNVERIFIED and ignored.

| Core nodes | Total MiB | What fits (COMPUTED, placement chosen by YARN, UNVERIFIED) | Consequence for three jobs |
|---|---|---|---|
| 1 | 12288 | one job at its minimum (8960). A second driver (4864) does not fit in 3328. | J2 and J3 cannot start their drivers while J1 runs: expected AppsPending 2 and unplaced AM requests. |
| 2 | 24576 | two jobs at minimum on separate nodes (2 x 8960 = 17920, 3328 free on each). A third driver (4864) fits nowhere. | two jobs run, one queues; 2 nodes cannot hold all three (3 x 8960 = 26880 > 24576). |
| 3 | 36864 | three jobs at minimum, one per node (3 x 8960 = 26880), 3328 free per node. | all three can run, only with a placement of one job per node; other placements (two drivers on one node) leave less room for executors. Extra executors (4096) do not fit beside job + driver (3328 free), so each job keeps one executor in that placement. |

So three nodes, not two, are the smallest capacity that can run all three jobs at their minimum (COMPUTED). With one executor per job each job would take about 37 minutes (the single-executor time, OBSERVED twice: 2246.7 s and 2228.4 s), so full scale-out is not expected to shorten jobs. This is not a speedup test.

With one core node and no scale-out, the expected sequence (INFERRED):
1. J1 runs 37.1 min. J2 and J3 are accepted by YARN but cannot place their drivers (3328 MiB free < 4864), so they wait. Their EMR steps show RUNNING from the step start (step concurrency 3) while the application is still pending. The step Start to End of J2 and J3 therefore includes queue time. This is recorded as such. The YARN-level application start is not captured by any call in section 6 (it would need the YARN ResourceManager log in the EMR log bucket or the driver stderr, UNVERIFIED availability).
2. Deadlock risk (INFERRED, important). After J1 ends, J2 and J3 drivers together need 9728 MiB (fits in 12288), which leaves 2560 MiB, below the 4096 needed by one executor. If YARN starts both drivers, neither application can get an executor, and both would wait forever (a classic YARN application-master deadlock). Whether it happens depends on the capacity scheduler's maximum share for application masters (`yarn.scheduler.capacity.maximum-am-resource-percent`; the Hadoop default 0.1 and an EMR value of 0.5 are my recollection, ASSUMED). At 0.5 of 12288 = 6144 MiB only one 4864 MiB driver fits, which prevents the deadlock and gives sequential running. The value in this cluster is UNVERIFIED. The experiment keeps the spec as it is (law 5), so this risk is carried, not removed. The stall signature and stop rule are in 3.6.
3. With managed scaling working, pending demand should lead EMR to add nodes. Whether it does, and how quickly, is what the experiment measures.

Estimated times with no scale-out and no deadlock: J1 ends t0 + 37 min; J2 about t0 + 74 min; J3 about t0 + 111 min (COMPUTED, 3 x 37.1 min, driver start-up and queue hand-over ignored, so a lower bound).

### 2.4 Observation period and stop rule after the last job

- Phase C starts at the End of the last step. Observation continues up to 30 minutes after that End but never past the time stop t0 + 130 (3.6, F2), or until CoreNodesRunning has been 1 for 5 consecutive minutes after having been above 1, or until a stop rule of 3.6 or the cost stop applies, whichever is first. After that: capture (section 6), then teardown (section 7).
- If CoreNodesRunning never exceeded 1 up to the last step End, no scale-in can occur. The human may tear down after the capture, with no tail (this is a pre-registered choice, so that cost is not spent on a tail with nothing to observe).
- The idle timeout (2.5) must exceed the observation limit by a margin, so that idle auto-termination does not end the cluster while the human is still observing.

### 2.5 Idle timeout choice

Observations: the 1200 s setting ended the previous cluster 1403.5 s after the step End (P6, a 203.5 s excess, cause UNVERIFIED). Constraint: the human watches phase C for up to 30 minutes (1800 s) after the last End, and EMR's own scale-in delay is UNVERIFIED. A timeout of 1800 s would end a cluster at about 2000 s on the previous evidence, only about 3 minutes after the observation limit, so idle termination could pre-empt a late scale-in. A value of 2400 s leaves about 13 minutes of margin on the same evidence. Proposal: 2400 s (inside the module range 600 to 7200). Extra cost of the longer timeout is incurred only if the human does not stop first: 600 s more at 4 nodes is about USD 0.17 (COMPUTED, 4 nodes x 0.25 + endpoints, 10 minutes). The human may choose 1800 s (cheaper, tighter) or 3000 s. This is open question Q4.

## 3. Pre-registered decision rules (PROPOSED, to be confirmed by the human before the run; not changed after it)

### 3.1 Metrics, statistics and the demand definition

All CloudWatch reads: namespace `AWS/ElasticMapReduce`, dimension JobFlowId, period 60 s, statistics Minimum, Maximum, Average, SampleCount, Sum. All raw files keep all statistics (the previous window lacked SampleCount, P7).

Demand signal, defined once: for a statistic S in {Minimum, Maximum, Average}, a minute is a demand minute under S when ContainerPending(S) > 0 OR AppsPending(S) > 0. A demand run under S is a sequence of consecutive minute datapoints that are all demand minutes under S. A minute with no datapoint is NOT a demand minute (the run breaks there), except for metrics that CloudWatch emits at 5-minute spacing (CoreNodesPending, MemoryTotalMB, AppsFailed in the previous window, OBSERVED): AppsPending is NOT in that list in the previous window (it had 40 datapoints, OBSERVED); if it is sparse this time, the human is told and the rule is applied to ContainerPending only, stated in the report.

Threshold: N = 10 consecutive minutes (the same threshold as the previous rule, so results are comparable). Primary statistic: Minimum (every sample in the minute shows demand; this is the strict, pre-declared reading). Maximum and Average are always reported as well, in a three-row table, with the longest run and its start and end. The classification uses the primary statistic, and the report states the class under the other two statistics next to it. If the classes differ, the report says so and does not choose after the fact. This closes the ambiguity of the previous window.

Evaluation window for demand: from the submission of J2 and J3 to the End of the last step (phase B). Phase A and C are reported separately with the same statistics.

### 3.2 Outcome classes

| Class | Rule |
|---|---|
| SCALE_OUT_OBSERVED | From `list-instances` (all states), at least one CORE instance beyond the first has a Ready time between the J1 step Start and the End of the last step, AND CoreNodesRequested exceeded 1 at an earlier or equal minute. Record: the request time (first CoreNodesRequested above 1), the Creation time, the Ready time of each added node, and whether the request came after the submission of J2 and J3 (attributed to the added load) or before (attributed to J1 alone). |
| SCALE_IN_OBSERVED | At least one CORE instance beyond the first has an End time earlier than the cluster's own termination start, with the cluster still WAITING or RUNNING after that End, AND the cluster state-change reason shows it was not the idle policy or the human's teardown, AND CoreNodesRequested decreased before the End. Record the phase in which it occurred (B or C) and the final core count at the end of observation (1, 2 or 3). An End time equal to the cluster End time is NOT scale-in (in the previous window both instances ended 0.05 s apart at cluster termination, OBSERVED). |
| SUCCESS | SCALE_OUT_OBSERVED and SCALE_IN_OBSERVED, and the three steps COMPLETED. |
| PARTIAL_OUT_ONLY | SCALE_OUT_OBSERVED but no scale-in within the observation limit (reported as "scale-in not observed within N minutes"). |
| SCALE_IN_INTERRUPTED_STEP | Carried from manifest v2: the step FAILED or was lost and all three of (a) EMR step state FAILED or INTERRUPTED, (b) step or container logs showing node-lost or container-released lines, (c) a core instance End time shortly before those lines with a managed-scaling removal as the reason. Without all three it is INCONCLUSIVE. |
| NO_SCALE_OUT_WITH_DEMAND | CoreNodesRunning stayed 1 through phase B and the longest demand run in phase B under the primary statistic (Minimum) is at least N = 10 minutes. Reported as "no scale-out under this configuration with sustained demand", then explained as in 3.4. |
| NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD | CoreNodesRunning stayed 1 through phase B and the longest demand run under the primary statistic is below 10 minutes. Reported with the demand evidence, as inconclusive for scaling. |
| STALLED | The stall signature of 3.6 held and the human stopped. Reported as its own class; the window yields demand evidence only. |
| INCONCLUSIVE | The cluster was not WAITING within 30 minutes; the instance timelines or metrics are missing; the human stopped the window before the demand evaluation could run (before 30 minutes after the submission of J2 and J3); or a creation or policy was refused. |

Each of the three jobs also gets an outcome: COMPLETED, FAILED, CANCELLED (never started when the human stopped), or STILL_RUNNING_AT_STOP.

### 3.2a Primary class, secondary facts, catch-all classes (S13 finding F4; applies to the table above)

Definitions that the table needs. "End of the last step": the End of the last step that ended, or, when the time stop or a human stop came while a step was still running, the UTC time of that stop (from the submission log); in that case the step is STILL_RUNNING_AT_STOP and phase B ends at the stop. SCALE_OUT_OBSERVED and SCALE_IN_OBSERVED are FACTS, not exclusive classes: SCALE_OUT_OBSERVED holds whenever SUCCESS or PARTIAL_OUT_ONLY holds, and SCALE_IN_OBSERVED holds whenever SUCCESS holds (and in line 5 below). The report lists every fact that holds (secondary facts), and names exactly ONE primary class, chosen by the first matching line of this precedence order:

1. INCONCLUSIVE (preconditions): the cluster was not WAITING within 30 minutes, a creation or policy was refused, or the instance timelines or metrics are missing.
2. SCALE_IN_INTERRUPTED_STEP: all three conditions of the table hold.
3. SCALE_OUT_WITH_FAILED_JOB (catch-all): scale-out observed (SCALE_OUT_OBSERVED holds) and at least one job FAILED without all three SCALE_IN_INTERRUPTED_STEP conditions. Reported with the failure class, no cause claimed.
4. SUCCESS.
5. SCALE_OUT_AND_IN_INCOMPLETE_JOBS (catch-all, added in S13 pass 2): both SCALE_OUT_OBSERVED and SCALE_IN_OBSERVED hold, no job FAILED, but not all three steps COMPLETED (a job STILL_RUNNING_AT_STOP or CANCELLED). Without this line the case matches neither SUCCESS nor PARTIAL_OUT_ONLY.
6. PARTIAL_OUT_ONLY.
7. SCALE_OUT_NOT_READY (catch-all): CoreNodesRequested exceeded 1 AND no added CORE instance reached Ready at any time before the cluster ended (or before the capture, if the cluster still exists). Line 7 owns only the never-Ready-with-a-request case. Reported with the request time, the instance states and the CoreNodesPending values.
8. SCALE_OUT_INCONSISTENT_EVIDENCE (catch-all; it includes the former SCALE_OUT_OUTSIDE_STEP_WINDOW; S13 pass 3 F-A and F-B): an added CORE instance exists in list-instances (any state) and no line from 3 to 7 applies. It explicitly owns: an added node Ready before the J1 step Start; an added node Ready after the End of the last step (or the stop), with or without a CoreNodesRequested above 1; an added node Ready inside the window without an earlier CoreNodesRequested above 1; and an added CORE instance that exists but never reaches Ready while CoreNodesRequested never exceeded 1 (metric missing or flat). Reported with the instance states, the Ready time if any, the request evidence and the step times.
9. INCONCLUSIVE (early stop; moved ahead of the NO_SCALE_OUT lines in S13 pass 2): no added CORE instance exists and the human stopped, or the time stop came, before the demand evaluation could run (before 30 minutes after the submission of J2 and J3). Without the move, "demand below threshold" is true by construction after an early stop and this line would never be reached.
10. STALLED: the stall signature of 3.6 held and the human stopped. If the demand rule of NO_SCALE_OUT_WITH_DEMAND also holds, it is listed as a secondary fact next to STALLED (STALLED is primary, because it names the cause pattern the metrics show and the other class is then true by construction).
11. NO_SCALE_OUT_WITH_DEMAND.
12. NO_SCALE_OUT_DEMAND_BELOW_THRESHOLD.
13. INCONCLUSIVE (unclassified): none of the lines 1 to 12 holds. Reported with the evidence, no class forced. This makes the list total.

Reachability check (S13 pass 2 F2), by case, with CoreNodesRunning above 1 meaning at least one added node: scale-out with a failure (3), scale-out and scale-in all completed (4), both with jobs not all completed (5), scale-out only (6), requested but never Ready at all (7 only), every other case with an added CORE instance, that is Ready outside the window, Ready inside the window without a request, or existing but never Ready with no request (8; lines 7 and 8 are exclusive). No added node, evaluation could not run (9), no added node and stall (10), no added node with demand (11), no added node without enough demand (12), anything else (13). Lines 9 to 12 apply only when no added CORE instance exists, so each of them is reachable and none is shadowed by an earlier line.

The three-statistic table (3.1) is reported next to every class. If classes differ between Minimum, Maximum and Average, the report says so and does not choose after the fact.

### 3.3 Statements the report may and may not make

May: "In this window, with step concurrency 3 and three concurrent 10k jobs, the core count went from X to Y at T1 and from Y to Z at T2" or "stayed at 1". May: the three jobs' durations, step Start and End, and cost. May: "pending applications were N at minute M".

The report states only scaling that was actually observed and, if none occurred, documents the demand that was observed and explains why from the recorded evidence, as the instructor required (RELAYED); it does not force, imply or infer a scale-out that the instance timelines do not show.

May not: that the cluster "is elastic" or "is not elastic"; that managed scaling "does not work"; a cause of a missing scale-out stated as fact; a speedup; a mean over the three runs as if they were repeated measurements (they are concurrent and interfere, so they are three different measurements of a shared cluster, reported as three values).

### 3.4 If no scaling occurs: evidence used to explain (the instructor's wording: document the observed demand and explain why)

Evidence that will be filed and used, in this order:
1. Demand and capacity per minute: ContainerPending, AppsPending, AppsRunning, ContainerAllocated, ContainerReserved, MemoryAllocatedMB, MemoryAvailableMB, YARNMemoryAvailablePercentage, CoreNodesRequested, CoreNodesRunning, CoreNodesPending, MRActiveNodes, IsIdle (names OBSERVED in `cw-list-metrics.json`).
2. The YARN queue behaviour: from the arithmetic in 2.3 compared with the observed MemoryAllocatedMB values (a MemoryAllocatedMB of 8960 with AppsPending 2 shows a full node with queued applications; 9728 shows two drivers and no executor), and, if available (UNVERIFIED), the ResourceManager and driver logs in the EMR log bucket (read-only list and a small download by the human).
3. The managed scaling policy and the instance group state as returned by EMR (`get-managed-scaling-policy`, `describe-cluster`).
4. The EMR documentation on managed scaling (the metrics and the evaluation the algorithm uses, the evaluation period, its behaviour with YARN and step concurrency), to be READ BY THE HUMAN. I have not read it and the plan depends on none of its content. Nothing in the report may cite a behaviour of EMR unless the human supplies the passage.
5. The previous window as context: no scale-out with pending containers flickering and 27 percent memory free (P3, P4). If this window also shows no scale-out with steadier demand, the report says that two windows with different demand profiles both showed none, and lists the hypotheses H-a to H-f of the results report as still untested, without ranking them.

Not claimed: a cause; that the pending metric is the trigger of managed scaling; that a different configuration would scale.

### 3.5 Cost rule

Reported per window: node-hours (sum of Ready to End per instance, from `list-instances`), the computed cost at the ASSUMED prices, the cost per phase (computed from node counts over time), and, the next day, the console value by service (labelled measured, before credits).

### 3.6 Stop rules and the stall signature

- Human cost stop and ceiling: section 4.5 (the human decides the numbers).
- Time stop: t0 + 130 minutes (about 2 h 10 min after the J1 start), whatever the state, then capture and teardown. 130 minutes covers 111 minutes of sequential jobs plus margin (COMPUTED). The human may lower it. WHICH LIMIT WINS (S13 finding F2, decided): the time stop t0 + 130 binds "whatever the state". The 30 minute observation tail of 2.4 may NOT run past t0 + 130 unless the human extends the time stop in chat before the window; the tail is cut at t0 + 130 (a tail that ends earlier because CoreNodesRunning has been 1 for 5 minutes still ends earlier). The cost stop (USD 2.80 computed, Update 8) is a separate, independent stop: whichever of the two comes first ends the window. The ceiling is USD 3.50. t0 is the UTC time of the `STEP 6/10 job-artifacts OK` line of J1, while the cost is counted from the apply (the manifest says so too).
- Cluster not WAITING within 30 minutes of the apply: abort (carried).
- Stall signature (INFERRED to be the deadlock of 2.3; S13 finding F5, tolerance instead of an exact value because YARN rounds container sizes, UNVERIFIED): the J1 step COMPLETED, and then (S13 pass 2 F1) a SETTLING GAP of 5 minutes after the J1 step End, which is NOT evaluated, because at the J1 End allocation falls to 0 and then rises as the two drivers start (to about 9728 MiB). The evaluation window is the 15 consecutive minutes AFTER that gap: it starts at J1 End + 5 min and ends at J1 End + 20 min. The earliest possible stall decision is therefore J1 End + 20 min, about t0 + 57 min when J1 ends about t0 + 37 (if J1 ends later, everything shifts later). J1 End means the `Timeline.EndDateTime` of the job 1 step in the describe-step output (AWS time, converted to UTC; the job 1 step is the one whose `run=` argument is the J1 run id). In EACH PRESENT datapoint of the window (sparse-datapoint clause below) all of: CoreNodesRunning 1; (AppsRunning Minimum equal to 2, OR AppsPending Minimum above 0); ContainerPending Minimum above 0; ContainerAllocated and MemoryAllocatedMB flat, meaning Maximum minus Minimum over the whole window of at most 512 MiB for memory and 0 for containers, with MemoryAllocatedMB within 512 MiB of 9728 MiB (two drivers, COMPUTED 2 x 4864; the 512 MiB tolerance is a rounding allowance, ASSUMED). SPARSE-DATAPOINT CLAUSE (S13 pass 3 F-C). Observed spacing in the previous window (OBSERVED, I counted the datapoints in `experiments/raw/exp-b-scaled/cw-*.json`, period 60 s requested): one datapoint per minute for ContainerPending (40), AppsPending (40), AppsRunning (40), ContainerAllocated (40) and CoreNodesRunning (42); only 8 datapoints 5 minutes apart for MemoryAllocatedMB, CoreNodesPending, MemoryTotalMB, ContainerReserved and AppsFailed. (The relayed statement that AppsPending had only 8 datapoints is not what the raw file shows: it has 40; the 8-point metrics are the ones just named.) Rule: an absent datapoint is ABSENT, never zero. It is never read as the value 0, never counts as evidence for a condition, and does not by itself break the window; for AppsPending, absence means nothing was reported, not that no apps were pending. This is consistent with the demand rule of 3.1 (an absent minute is never evidence of demand; there it breaks the run, here it counts against the minimum counts). Every PRESENT datapoint of the window must satisfy its condition. The OR condition is evaluated per minute on the present datapoints: satisfied if a present AppsRunning Minimum is 2 or a present AppsPending Minimum is above 0, violated if present datapoints of both exist and neither satisfies it, unknown if both are absent. Minimum counts of present datapoints for each metric the signature relies on: for the per-minute metrics (ContainerPending, ContainerAllocated, CoreNodesRunning, and the OR condition as satisfied minutes) at least 13 of the 15 minutes, with no violated minute; for MemoryAllocatedMB (5-minute spacing in the previous window) at least 3 datapoints in the window, flatness being the Maximum minus Minimum over the present datapoints only. The value 13 of 15 (about 87 percent) is ASSUMED: it tolerates the late or missing minute CloudWatch can show, while the previous window had no missing minute in its per-minute metrics; 3 is the number of 5-minute datapoints in 15 minutes. The human decides on the live get-metric-statistics output with the same period (60 s, all statistics) and states the counts found; if the counts are not met the signature is not met (waiting continues, the time stop binds). The human then stops the window (class STALLED as primary, NO_SCALE_OUT_WITH_DEMAND as secondary fact if its rule also holds, 3.2a). A stall observed while CoreNodesRunning is above 1 is NOT judged a stall (more nodes could place an executor); and a stall with 2 nodes is judged not permanent (INFERRED: a third node could place executors, so waiting for managed scaling is not ruled out by the signature). If the two drivers never both start (AppsRunning Minimum never reaches 2 and MemoryAllocatedMB never settles near 9728), the signature is NOT met: the case is then judged by the other lines of 3.2a (demand rule, time stop), not as STALLED, and the jobs may simply be running one after another. The 60-minute rule for J1 (below) and the time stop t0 + 130 stay in force and are independent of the signature. This is a signature read from metrics, not a proof of deadlock.
- If the J1 step has not COMPLETED 60 minutes after its start (twice its usual 37 minutes plus margin, carried from manifest v2): the human tears down.
- Pipeline exit codes 1 or 6 on any of the three scripts: stop the other two jobs' submission (if not yet started), report. A failed or stopped job is kept and reported (law 3).
- Retry needs a new human decision, new run ids and a new approval. One window only.

## 4. Cost

### 4.1 Assumed prices (as in plan v2 section 0, re-read today; ALL ASSUMED and UNVERIFIED, to be re-checked by the human on the pricing page)

| Item | Assumed value |
|---|---|
| m5.xlarge on-demand, us-east-2 | USD 0.192 per node-hour |
| EMR surcharge | USD 0.048 per node-hour (node total 0.24) |
| EBS | USD 0.01 per node-hour (node total 0.25) |
| Interface endpoints | USD 0.04 per hour (two endpoints in two AZs), from the apply until the end of teardown (the previous window: about 20 minutes after cluster end, bounded) |
| S3, KMS, CloudWatch reads, equality download (three outputs of about 51 MB each, about 150 MB) | allowance USD 0.10 per window (guess; the plan v2 range was 0.05 to 0.15; three outputs and more CloudWatch reads suggest the middle) |

### 4.2 Time model (ASSUMED unless marked)

Apply to step start: 8 minutes at 2 nodes (OBSERVED: 6.0 min in the previous window, 363 s; 13 min in Stage 0; 8 is a middle allowance). Capture before teardown: 5 minutes at the cluster's node count. Teardown after capture: 20 minutes of endpoints only (the previous window's bound). Job duration on one executor: 37.1 minutes (OBSERVED, 2228.4 s).

### 4.3 Scenario table (COMPUTED by a local arithmetic script from the assumptions above; node-hours x 0.25 for nodes plus EBS, endpoint hours x 0.04, plus 0.10 allowance; rounded to 0.01)

| Scenario | Assumed timeline (nodes = primary + core) | Node-hours | Nodes + EBS | Endpoints | Total USD |
|---|---|---|---|---|---|
| N1. No scale-out, jobs queue and drain sequentially (no deadlock), teardown right after capture | 2 nodes for 8 + 111.3 + 5 = 124.3 min | 4.14 | 1.04 | 0.10 | about 1.23 |
| N2. As N1 but 30 minutes of observation tail wanted. CUT BY THE TIME STOP (F2): J3 ends t0 + 111, the tail would run to t0 + 141, past t0 + 130, so it ends at t0 + 130, then 5 minutes capture | 2 nodes for 8 + 130 + 5 = 143 min (the earlier 154.3 min is not allowed) | 4.77 | 1.19 | 0.11 | about 1.40 (recomputed; was 1.50) |
| N3. No scale-out, human cuts at t0 + 60 min (J1 done, J2 and J3 cancelled) | 2 nodes for 73 min | 2.43 | 0.61 | 0.06 | about 0.77 |
| S1. Scale-out, low: extra nodes ready at t0 + 10, jobs end t0 + 45, scale-in at +5 min | 2 nodes 18 min, 4 nodes 40 min, 2 nodes 30 min | 4.27 | 1.07 | 0.07 | about 1.24 |
| S2. Scale-out, central: extra nodes ready at t0 + 15, jobs end t0 + 52, scale-in 10 min later | 2 nodes 23 min, 4 nodes 47 min, 2 nodes 25 min | 4.73 | 1.18 | 0.08 | about 1.36 |
| S3. Scale-out, high: extra nodes ready at t0 + 10, jobs end at t0 + 60, no scale-in during the 30 minute tail | 2 nodes 18 min, 4 nodes 85 min | 6.27 | 1.57 | 0.08 | about 1.75 |
| W1. Worst case: 4 nodes from t0 + 10 to the time stop t0 + 130 (RECOMPUTED, was t0 + 120), plus 5 minutes capture | 2 nodes 18 min, 4 nodes 125 min | 8.93 | 2.23 | 0.11 | about 2.44 (was 2.27) |
| W2. Worst case if the human is absent after the time stop: W1 plus the full idle timeout (about 43 minutes at 2400 s, using the 203 s excess) at 4 nodes (RECOMPUTED) | 2 nodes 18 min, 4 nodes 168 min | 11.80 | 2.95 | 0.14 | about 3.19 (was 3.01; the reviewer got about 3.18, a rounding difference of the idle excess) |
| D. Stall (one node full, drivers deadlocked) until the time stop t0 + 130 (RECOMPUTED), then capture | 2 nodes for 8 + 130 + 5 = 143 min | 4.77 | 1.19 | 0.11 | about 1.40 (was 1.31 at t0 + 120) |

Recheck of S3 (F2): its jobs end at t0 + 60 and the tail ends at t0 + 90, capture at t0 + 95, all inside t0 + 130, so S3 is unchanged. The jar build (2.2) is not in any scenario above: a clean build adds about USD 0.09 to 0.10 per 10 minutes at 2 nodes (UNVERIFIED duration). W1 (2.44) is below the human stop USD 2.80, and W2 (3.19) is below the ceiling USD 3.50. The human stop at USD 2.80 is therefore reached before the time stop only if prices are higher than assumed, or the build is long, or the human is late; the time stop binds in the worst case.

Cost per extra minute (COMPUTED): 2 nodes 0.009 USD per minute (0.54 per hour); 4 nodes 0.0173 USD per minute (1.04 per hour). A 30 minute tail costs 0.27 (2 nodes) or 0.52 (4 nodes). The 1800 s versus 2400 s timeout difference at 4 nodes is 0.17.

Range: about USD 0.77 (N3, human cut) to 1.75 (S3) for plausible cases; 2.44 (W1) to 3.19 (W2) as worst cases (recomputed for the time stop t0 + 130). All at ASSUMED prices, none billed. I did not include the scenarios of a third node that never becomes ready, of a replaced failed node, or of a failed creation (a failed creation costs endpoints only, OBSERVED in plan v2 history).

### 4.4 Project total so far (RELAYED by the orchestrator in the task; I read no billing page)

AWS console USD 0.67, plus about USD 2.6 computed and unbilled for EMR today, plus Anthropic USD 0.02, about USD 3.29 (COMPUTED sum). Cap: USD 25 cumulative (RELAYED, the instructor). Remaining headroom about USD 21.7 (COMPUTED). With W2 (3.19) added the total would be about USD 6.5 (COMPUTED). The cap is not binding for this window; the binding constraint is time to about 2026-11-24 and the human's attention. The ledger rule carried from manifest v2 (do not start when the combined ledger reaches USD 15) is far from reached on these numbers.

### 4.5 Proposal for the human (the human decides all numbers)

- Ceiling USD 3.50, counted from the window's apply, endpoints included (above W2 at 3.19). DECIDED by the human.
- Human stop USD 2.80 computed (raised from the proposed 2.50 by the human, Update 8, RELAYED; above W1 at 2.44; at that spend the human tears down, whatever the state).
- Time stop t0 + 130 minutes (3.6). It binds whatever the state, unless the human extends it in chat; the cost stop is separate.
- These are human rules, not AWS-enforced caps (the project spend limit was reported removed, RELAYED, plan v2 F14).

## 5. Outputs and equality

- Each of the three jobs writes to its own prefix (S1). After each step COMPLETED, the human or spark-engineer downloads that prefix with `aws s3 sync` (read, about 51 MB each, as in the previous P3 section, OBSERVED there 523 objects and 51,220,361 bytes for one run) and compares with the local reference `AFTER3-evlog-4g` using the same CmpNorm method, with run-id normalisation (3 comparisons, one per run id).
- Expected per the previous P3: 259 tables, 0 missing, 0 row-count or schema differences, 2 float-only pairs (ASSUMED to repeat; the previous values are OBSERVED for one run only).
- Rule P3 as in manifest v2: SUCCESS when all 259 tables are multiset-equal except float last-digit differences, reported by count, for each of the three. A missing table, a row-count difference or a non-float difference is a FAILURE for that job, routed to spark-engineer, not repaired in the experiment.
- Whether concurrent steps with identical inputs collide (shared checkpoint, shared scratch, S3 eventual effects) is UNVERIFIED. Paths are separate by run id (S1) so I expect no collision; any divergence is reported, not explained away.
- Provenance: the comparison tool is an untracked scratch tool, its sha256 recorded with the result (carried from manifest v2).
- A job that did not run (CANCELLED) has no comparison; the report says "not compared, did not run".

## 6. Evidence capture list

Raw files end in `experiments/raw/exp-b-concurrent/` (a new directory, written once, never edited) but are first STAGED under `target/exp-b-concurrent-capture/` by the capture scripts (rule 2.2a: nothing is written inside the repository outside `target/` until all three run scripts have passed their clean-tree step), then copied, with a sha256 file `experiments/raw/checksums-concurrent.sha256`, one line per file, written at capture time, the same pattern as `checksums-scaled.sha256`. Anything redacted (account ids, profile values) is logged with the original sha256 in a redaction log, as in `experiments/raw/REDACTION-LOG.txt`. A failed capture is kept and reported. Captures are BEFORE the teardown apply (cluster-bound reads cannot be done after it).

Who collects: read-only AWS calls (describe, list, get-metric-statistics, s3 ls) by experiment-engineer under an explicit orchestrator instruction, or by the human, as for the earlier captures (the previous window's captures were run by experiment-engineer under an orchestrator instruction, RELAYED in the task). The collector is a shell script authored in `experiments/raw-capture-scripts/` (my tree; earlier ones: `capture-exp-b-scaled.sh` and the `-final` and `-part2` variants, OBSERVED to exist). Those scripts are NOT in the registry of `docs/agents.md` section 8. Law 7 says scripts run only from the registry; the earlier capture scripts were accepted by the orchestrator and the human. Whether the same arrangement is accepted for a new capture script is open question Q9. Nothing is run until the human says.

Files (names proposed; CLI names UNVERIFIED where marked):

| Raw file | Command (read-only) | Purpose |
|---|---|---|
| `describe-cluster-<phase>.json` (live samples during the window by the human, and a final one before teardown) | `aws emr describe-cluster` | state, state-change reason, policy, step concurrency level (the field is visible in the describe output, UNVERIFIED) |
| `list-instances-ALL-<time>.json` | `aws emr list-instances` per state and unfiltered | Creation, Ready, End per instance: PRIMARY evidence for scale-out and scale-in |
| `list-steps.json`, `describe-step-J1/J2/J3.json` | `aws emr list-steps`, `describe-step` | start and end per job, step args (run id), step state |
| `managed-scaling-policy.json` | `aws emr get-managed-scaling-policy` (name UNVERIFIED, used in the previous window, OBSERVED file exists) | policy read-back |
| `cw-<Metric>.json` for ContainerPending, AppsPending, AppsRunning, AppsSubmitted, AppsCompleted, AppsFailed, ContainerAllocated, ContainerReserved, ContainerPendingRatio, MemoryAllocatedMB, MemoryAvailableMB, MemoryReservedMB, MemoryTotalMB, YARNMemoryAvailablePercentage, CoreNodesRequested, CoreNodesRunning, CoreNodesPending, TotalNodesRequested, TotalNodesRunning, MRActiveNodes, MRLostNodes, MRDecommissionedNodes, MRUnhealthyNodes, IsIdle | `aws cloudwatch get-metric-statistics`, namespace AWS/ElasticMapReduce, period 60, statistics Minimum Maximum Average SampleCount Sum, window from 10 minutes before the apply to 5 minutes after the last datapoint | demand and capacity per minute (metric names OBSERVED in `cw-list-metrics.json`); also `YarnContainersUsedVCPUSeconds` and `YarnNodesUsedVCPUSeconds` as CPU-side indicators from YARN |
| `ec2-cpu-<instance-id>.json` per instance id ever listed by `list-instances` | `aws cloudwatch get-metric-statistics`, namespace AWS/EC2, metric CPUUtilization, dimension InstanceId, statistics Average and Maximum | CPU utilisation per instance. EC2 basic monitoring publishes 5-minute datapoints (ASSUMED); the plan asks for period 60 first and falls back to 300 if the answer is empty. Both attempts are filed. |
| `run-record-<run id>.json` x3 (copy of `target/pipeline-runs/<run id>-spark.json`), taken at start and at end | file copy | script status, git SHA, jar sha256, cluster id |
| `sfn-describe-execution-<run id>.json` x3 | `aws stepfunctions describe-execution` | execution status |
| `submission-log.txt` | the human's own timestamps (UTC) of each script start, the printed step ids, and each apply and stop | submission times for phase boundaries |
| `s3-ls-out-<run id>.txt` x3 | `aws s3 ls --recursive --summarize` of each output prefix | counts and bytes |
| `emr-logs-listing.txt` | `aws s3 ls` of the EMR log prefix for the cluster (primary node ResourceManager and step logs), and, only if the human wants it, a small download | YARN queue behaviour evidence (UNVERIFIED that the logs are delivered in time; the previous capture did not include them) |
| `CAPTURE-COMMANDS.txt` (append) | the command lines and UTC times | reproducibility |

Live polling during the window (human, every 2 to 3 minutes, decisions only, not filed as evidence): `aws emr list-instances` (CORE), and CloudWatch CoreNodesRunning, ContainerPending, AppsPending for the last 10 minutes.

At each phase the report records (from the files above, with the file named): node count (CoreNodesRunning, instance Ready/End), ContainerPending and AppsPending (Min, Max, Avg, SampleCount), YARN memory available and allocated, EC2 CPU per instance, step Start and End per job, cost to date (computed).

## 7. Approval checklist, sequencing and teardown

### 7.1 What must exist before the human approves (owners)

| Artifact | Owner | Status |
|---|---|---|
| Terraform change for step concurrency (variable, passing, validation, default 1) | infra-engineer | done in the working tree, uncommitted, four files (S3); S13 review APPROVE WITH FINDINGS (RELAYED); the human commits it BEFORE job 1 |
| New manifest `experiments/manifests/exp-b-elasticity-concurrent-v3.yaml` (hypotheses, variables, metrics, the rules of section 3, stopping rules, cost limit, three run ids, spec sha256, commit rule) | experiment-engineer | WRITTEN 2026-11-20, status PENDING_HUMAN_APPROVAL, untracked until the human commits it; second S13 pass APPROVE WITH FINDINGS (RELAYED), findings applied |
| Dry validation `scripts/run-experiment.sh --manifest ...` (offline, `--execute` refused, M1 to M7 only, as for manifest v2) | experiment-engineer | after the review fixes are in, not yet run |
| Capture script `experiments/raw-capture-scripts/capture-exp-b-concurrent.sh` (read-only calls; run order part 1, then `capture-exp-b-concurrent-part2.sh`) | experiment-engineer | WRITTEN 2026-11-20 (both parts), `bash -n` passed, not run; stages under `target/` (2.2a) |
| Independent review of the Terraform diff | code-reviewer (S13) | needed because infra files change |
| Check on the change | see 7.3 | |

### 7.2 Approval items the human records in chat (nothing starts before)

1. This plan confirmed, and design C chosen over stopping after the previous window.
2. New manifest path and sha256 (measured with `shasum -a 256` after the commit).
3. Spec path and sha256: unchanged, `c1a43ac429d8a66e68f8c31daf36594239d8c5141a930c86681a3d87f174e10f`.
4. Terraform variable change reviewed: the diff of the four files, the exact variable name (`emr_step_concurrency_level`, confirmed), the default staying 1, the `plan.sh` output showing step concurrency 3, the managed scaling policy, and no destroy or replace beyond the expected create set, plus ONE in-place change of the workflow state machine definition from `TF_VAR_pipeline_step_timeout_seconds=10800` (step timeout 7200 to 10800 s, no security effect; the execution timeout 14400 s is unchanged). Anything else in the plan stops the window.
5. Commit: the HEAD commit at run time, tree clean; the diff rule `git diff --name-only b3a79d6 HEAD -- modules project build.sbt prompts scripts infra` prints exactly the four Terraform files and nothing else (base b3a79d6; no script change, no spec change). Any Scala path means a new check. The plan, manifest, both capture scripts and the four Terraform files are all committed BEFORE job 1 (the human commits), and the tree is clean when job 1 starts (2.2a).
6. Cost ceiling USD 3.50, human stop USD 2.80 and time stop t0 + 130 (4.5, the human's numbers; Update 8), and that the time stop binds whatever the state unless extended in chat.
6a. The export `TF_VAR_pipeline_step_timeout_seconds=10800` and its plan delta (in-place state machine definition change).
6b. The no-write rule of 2.2a: from the start of job 1 until jobs 2 and 3 have passed their clean-tree step, nothing is written under the repository except under `target/`; the submission log, live samples and scratch stay outside the repository or under `target/`; the capture scripts default to `target/exp-b-concurrent-capture/` and are copied into `experiments/raw/exp-b-concurrent/` afterwards.
7. Capacity change (law 6): core nodes up to 3, step concurrency 3, one window, with the estimate of section 4.
8. The three run ids.
9. Idle timeout value (2.5).
10. The rule set of section 3, in particular N = 10 and the primary statistic Minimum, the observation limit (30 minutes) and the early-teardown option when no node was added (2.4).
11. The J2 and J3 submission time (about t0 + 5 min).
12. Procedure for the jar: J1 invocation first; J2 and J3 only after J1's line `SCHOLARCHAIN STEP 6/10 job-artifacts OK` (the jar is then in S3), about 5 minutes after t0; one sbt at a time; HEAD unchanged between invocations; nobody starts sbt in the window; the jar for the new HEAD is built by J1 after the cluster is up, and the clock and cost include that build (2.2).
13. The human re-lists the 10k inputs before the apply (31 objects, 28,560,829 bytes were listed on 2026-11-20 per the approval record, RELAYED; this was valid for the previous window; re-list for this one).
14. Who runs which command: the three script invocations by the human or deploy-engineer under S15 (as in the previous window; executor assignment per `docs/agents.md` section 8); capture by experiment-engineer under an orchestrator instruction or by the human; apply and teardown apply by the human.
15. The cost ledger check (do not start at or above USD 15 combined, carried).
16. Whether the human has read the EMR managed scaling documentation (3.4 item 4), recommended but not required for the run.

### 7.3 Sequencing with sbt, the stop hooks and the check

- No Scala change is expected (S5). A Terraform-only change needs no `sbt check`. The checks that apply to it: `terraform fmt -check` and `terraform validate` on the changed root (these are on the allow list, `docs/agents.md` section 10; run by infra-engineer), an independent code review (S13), and the script harness gate only if a script changed. `scripts/check.sh` (S12, test-engineer) contains `terraform validate` and the script harness and would be the one full check if the human wants it; the rule that applies is `docs/agents.md` section 16 rule 1. Whether the human wants a full `scripts/check.sh` for a Terraform-only phase is open question Q8. If any Scala, `project/`, `build.sbt` or `prompts/` file changes, a full check is required first.
- A subagent that edits no Scala is not blocked by the SubagentStop marker rule on this count (the marker concerns source changes; the hook's exact scope is UNVERIFIED, section 14 of `docs/agents.md`); if a block appears it is evidence, to be reported with the exact text, not worked around (rule 4).
- One sbt JVM at a time: check with `ps -axo pid,command | grep "[j]ava.*sbt"` before J1 starts (rule 2). The orchestrator starts no competing sbt while a subagent holds one (rule 5).
- If `scripts/run-bounded-pipeline.sh` were edited, its sha256 would change and the script would be unregistered until a constitutional diff records the new hash (`docs/agents.md` section 8, R9). The infra report says it is not edited, and the manifest diff rule (no `scripts` path) would show any edit.

### 7.4 Sequence of the window (human, one command at a time, no keys or account values in any paste)

1. Commit manifest, plan, both capture scripts and the Terraform change (all of them, before job 1); record HEAD; run the diff rule; tree clean (`git status --porcelain` empty).
2. Human approval (7.2).
3. Export the project `TF_VAR_*` again plus the design C variables (names only in any paste): `env | grep '^TF_VAR_' | sed 's/=.*//'`.
4. `scripts/plan.sh`, review: step concurrency 3 in the cluster, managed scaling policy created, no unrelated change, no destroy or replace beyond expectations.
5. Human applies. Record UTC: the billing clock and the human stop clock start here.
6. `aws emr describe-cluster` until WAITING (abort at 30 minutes).
7. Start J1's script alone (it builds the jar for the new HEAD, which is part of the clock and cost). Wait for its line `SCHOLARCHAIN STEP 6/10 job-artifacts OK`. Record that UTC time as t0. From now until J2 and J3 have passed their step 2, write nothing under the repository except under `target/` (2.2a).
8. About 5 minutes after t0: start J2 and J3's scripts in two terminals, within 30 seconds, with `SC_OPS_EMR_CORE_BASELINE=3` and the 7200 s wait. Log the times in a file outside the repository or under `target/`.
9. Poll every 2 to 3 minutes (live view only). Watch the stop rules (3.6).
10. After the last step End, observe for the period of 2.4.
11. Capture (section 6), BEFORE teardown, one command at a time, into `target/exp-b-concurrent-capture/`; then the documented copy into `experiments/raw/exp-b-concurrent/` (after all three scripts have passed step 2).
12. Teardown, in this order: (a) delete EMR's own endpoint `emr-service-vpce` first (the id is read with `aws ec2 describe-vpc-endpoints`; left in place it blocks the security-group removal, OBSERVED in earlier windows); (b) `export TF_VAR_enable_emr_spark=false`, `scripts/plan.sh`, review (only the cluster, the policy, the security groups and egress rules, the endpoint and the alarms go), then the human applies; (c) verify `aws emr list-clusters --active` returns nothing, no interface endpoint remains, outputs show `emr.spark.enabled` false and `cluster_id` null; record the teardown time.
13. Next day: console by service before credits, fill the tally.

## 8. Risks, UNVERIFIED items and limitations

| # | Risk | Effect |
|---|---|---|
| R1 | Managed scaling may again not react (cause unknown, P5). Reaction time and the demand formula UNVERIFIED. | NO_SCALE_OUT outcomes, explained as in 3.4 with no cause claimed. |
| R2 | Capacity scheduler share for application masters UNVERIFIED (2.3). If the share allows two drivers on one node, jobs 2 and 3 can deadlock (both drivers up, no executor fits). | STALLED outcome and cost D (about 1.40 at the time stop t0 + 130, table 4.3). |
| R3 | Scale-in may remove the node that holds a running driver or shuffle data (UNVERIFIED whether EMR protects it). | A job may fail (SCALE_IN_INTERRUPTED_STEP). Failed runs are kept. |
| R4 | EMR may end the cluster by idle timeout before scale-in is observed (the idle clock and the 203 s excess are UNVERIFIED). | Mitigated by 2400 s; a node End at the cluster End is not counted as scale-in. |
| R5 | Three steps RUNNING with queued YARN applications: the step Start to End of J2 and J3 includes queue time, so durations are not comparable with J1 or the baseline. | Reported per job with this label; no speed claim. |
| R6 | Concurrent steps with identical inputs may collide (UNVERIFIED), although output and checkpoint paths are per run. | Reported as found. |
| R7 | The state machine and the script were designed for one run at a time (S4, S6); concurrent executions, step naming and a baseline check during polling are UNVERIFIED. | Partly answered by the infra report (RELAYED): overlapping invocations are supported, steps share the name `spark-analytics`, no lock exists. Not observed in a run. A refusal mid-run is a failed run, kept. |
| R8 | The step concurrency change in Terraform is uncommitted, unreviewed, and may be rejected by EMR for the release in use (UNVERIFIED). | Creation failure is a reported blocker; a failed creation costs endpoints only. |
| R9 | The three scripts may all try to build the jar if J2 and J3 start before the jar is uploaded. | Procedure of 2.2. |
| R10 | Prices ASSUMED; the endpoint count, AZ count and EBS cost are guesses; billing lags. | Section 4. |
| R11 | n=1 window, no repetition, concurrent jobs interfere with each other, so the three job times are not repeated measurements. | No statistics, no mean. |
| R12 | The previous window's CloudWatch data had sparse metrics (5-minute spacing for some). AppsPending might also be sparse. | Rule 3.1 says what is done. |
| R13 | Cluster creation has been fragile in this project (six failures, two failed Spark windows, then two successes, OBSERVED history in plan v2). | A refused creation ends the window as a reported blocker. |
| R14 | Capture scripts are outside the registry (law 7, Q9). | Human decision. |
| R15 | EC2 CPU datapoints may be 5-minute only (ASSUMED). | Reported at the resolution obtained. |
| R16 | No cap outside the human (RELAYED). A hung step bills until the human acts. | Time stop and cost stop of 3.6 and 4.5. |
| R17 | Timeouts (S13 finding F3). The workflow step timeout is raised from 7200 s to 10800 s by `TF_VAR_pipeline_step_timeout_seconds=10800` (Update 8; an in-place change of the state machine definition, no security effect); the execution timeout 14400 s is unchanged; the script wait is 7200 s per invocation. J3, submitted about t0 + 5 and ending about t0 + 111 with no scale-out (COMPUTED lower bound), uses about 106 of its 120 script-wait minutes. A longer queue (driver hand-over, a slower step) can exhaust the wait first (exit 7, not a failure) while the step keeps running and billing. Without the 10800 s setting, 7200 s would be the step limit, with a thin margin for J3. | Exit 7 is read from EMR first (describe-step). The time stop t0 + 130 stays the binding limit. A step cancelled by the step timeout is a FAILED job, kept and reported. The 10800 s value is a human decision, not tuned to a result. |
| R18 | The jar for the new HEAD is built by J1 after the cluster is up (the script needs the cluster id), so the build is inside the clock and the cost; a clean build duration is UNVERIFIED. | Cost note in 2.2 and 4.3; t0 is recorded after the build line. |
| R19 | The run script refuses a dirty tree, for each invocation. Any write under the repository (outside `target/`) between the start of J1 and the step 2 of J2 and J3 can make J2 or J3 refuse (exit 1 or 6, a failed run, kept). | Rule 2.2a and checklist items 6b and 12; the capture scripts default to `target/`. |

UNVERIFIED list: managed scaling reaction time and demand formula; scale-in delay and node protection; capacity scheduler AM resource percent; the YARN resource calculator; YARN minimum allocation rounding; exact placement of containers; whether J2 and J3 are RUNNING steps while their applications are pending; EMR step concurrency for `emr-spark-8.1.0`; the Terraform variable names (read from an uncommitted tree); concurrent safety of `run-bounded-pipeline.sh` and of the state machine; whether the idle timeout field appears in describe-cluster (it did not in the previous window, OBSERVED); CloudWatch sparsity of AppsPending; EC2 CPU resolution; availability of YARN and driver logs in the EMR log bucket; prices; endpoint count and AZ count; whether CmpNorm's compiled class matches its source (as before).

Limitations: one window, one job type, one cluster shape; demand created by identical jobs submitted by the human, not by a natural workload; the instructor's "meaningful changes in workload" is judged by the instructor.

## 9. Open questions for the human

Professor's pending items: none (RELAYED in the task).

The human's choices:

1. Q1. Confirm design C and these three phases, with J2 and J3 at about t0 + 5 min?
2. Q2. Confirm the demand rule: N = 10 consecutive minutes, primary statistic Minimum, Maximum and Average reported alongside (3.1)? Or another N or statistic. Decide it before the run.
3. Q3. Cost limits (ANSWERED: ceiling USD 3.50, human stop USD 2.80 per Update 8, time stop t0 + 130 minutes, 4.5).
4. Q4. Idle timeout: 2400 s proposed, or 1800 s (cheaper, tight) or 3000 s (2.5).
5. Q5. If no node is added by the last step End, tear down immediately after capture (pre-registered in 2.4), or keep the 30 minute tail anyway (cost 0.27 more at 2 nodes)?
6. Q6. If no scale-out is seen by about t0 + 45 minutes (J1 done), let J2 and J3 drain sequentially (N1, about 1.23 total, about 2 hours more) or cut at t0 + 60 (N3, about 0.77, J2 and J3 cancelled, one comparison only)? The instructor's phase C needs all three jobs finished. My default is to drain, within the time stop, because the cost is small against the cap and the deadline is the real limit; your decision.
7. Q7. Day and time of the window (the window needs about 2 to 3 hours of attention; deadline about 2026-11-24), and that the exp-c local runs and any sbt are finished before it.
8. Q8. Does a Terraform-only change need a full `scripts/check.sh` (S12) before the window, or are `terraform fmt -check`, `validate`, a code review and the clean Scala diff enough?
9. Q9. May experiment-engineer run a read-only capture script outside the registry, as for the earlier captures (law 7)?
10. Q10. Who starts the three script invocations: you, or deploy-engineer under S15?
11. Q11. Commit order: Terraform change, manifest and plan in one commit or separate commits, and who runs the commit.

## 10. Report items for the orchestrator

- Update 2026-11-20 (after the S13 review, findings F1 to F6, F10 and F11 applied): items 1 to 5 of 0.3 are answered by the infra report (RELAYED), see S3, S4 and S6. The manifest and the two capture scripts exist (not run, not approved).

- Parts of this plan that wait for the infra report: items 1 to 5 of section 0.3, in particular the variable names (S3), concurrent script and state machine safety (S4, S6), the final Terraform diff, and whether `scripts/run-bounded-pipeline.sh` changes (which would unregister it).
