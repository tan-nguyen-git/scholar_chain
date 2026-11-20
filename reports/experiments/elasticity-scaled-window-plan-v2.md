# Elasticity plan v2: the scaled cloud window (PROPOSAL, nothing run, nothing approved)

Author: experiment-engineer (stage S18, planning only), 2026-11-20. Supersedes the capacity part of `reports/experiments/elasticity-plan-v1.md` sections 2 to 5 (the 4-cell, 8-step design is no longer affordable in time or budget). It does not touch any manifest, script, spec or Terraform file. No AWS call, registered script, sbt or Terraform command was run to write it. It authorizes no spend. Every price is an ASSUMED list price, to be re-checked by the human on the AWS pricing page and in the billing console.

Labels used throughout: OBSERVED = read from a repository file or log in this session (source named), or a fact relayed as observed by the orchestrator (marked "relayed"). ASSUMED = reasoned or remembered, not observed. UNVERIFIED = not checked and capable of changing the plan.

## 0. Facts this plan rests on

| # | Fact | Label and source |
|---|---|---|
| F1 | Stage 0 smoke succeeded on window 3: 10k cohort, 1 primary + 1 core m5.xlarge, no managed scaling policy, step 01:29:01Z to 02:06:28Z = 37 min 27 s = 2247 s, 259 tables, equal to local after run-id normalisation (257 equal, 2 differing at about 1e-16), 343,253 rows. Cluster ready in about 5 min. | relayed (`docs/emr-elasticity-attempt-2026-11.md` sections 11 and 17 say the numbers were not seen as raw output by the author). UPDATE 2026-11-20: the baseline raw outputs are now filed under `experiments/raw/exp-b-stage0/` (describe-step, describe-cluster, list-steps, list-instances CORE and MASTER, run record), checksums in `experiments/raw/checksums.sha256`. The step time is OBSERVED in `window3-describe-step.json`: Start 19:29:01.522 -06:00, End 20:06:28.224 -06:00, 2246.702 s. |
| F2 | The 37 min comes from ONE run. Windows 1 and 2 failed (driver memory, then driver out-of-memory from huge SQL plan events). There is no repetition and no cloud variance estimate. | OBSERVED (`docs/emr-elasticity-attempt-2026-11.md` sections 11 to 13) |
| F3 | Spec revision 3 of the 10k job: driver 4g plus 768m overhead (container 4864 MiB), executor 3g plus 1g overhead (4096 MiB), executor cores 2, dynamic allocation min 1, initial 1, max 2, shuffle tracking on, 48 shuffle partitions, event log and UI off, broadcast joins off. | OBSERVED (`scripts/pipeline-specs/exp-b-spark-10000.json`, read) |
| F4 | The 50k spec still has the OLD settings: driver 2g plus 512m, executor 3g plus 1g, dynamic allocation min 2, initial 2, max 6, no eventLog, UI or slow-event settings, no `autoBroadcastJoinThreshold=-1`, no UI retention settings. Both specs carry `code=a4d6099...`. | OBSERVED (`scripts/pipeline-specs/exp-b-spark-50000.json`, read) |
| F5 | NodeManager limit per core node: 12288 MiB memory, 4 vCores (NM log line quoted in the manifest). With rev 3 only one executor fits beside the driver. | relayed as observed (manifest `revision_2026_11_19_scale_10k_spec_rev3`) |
| F6 | Managed scaling policy (Terraform module `modules/emr`): created only when `max_units > min_units`. EMR rejects max equal to min (ValidationException observed 2026-11-19). Unit type Instances, core group only, no task group, no Spot. The policy has never run on a cluster: the attempt that created it was rejected, and window 3 had none. `core_instance_count` must lie between min and max (precondition). `ignore_changes` on the core instance count. Hard maximum 4 core nodes; the course default max is 3. | OBSERVED (`infra/terraform/modules/emr/main.tf` and `variables.tf`, `environments/course/variables.tf`, read) |
| F7 | Course environment variable names: `enable_emr_spark`, `enable_emr_mapreduce`, `emr_core_instance_count` (default 1), `emr_managed_scaling_min` (default 1), `emr_managed_scaling_max` (default 3), `emr_idle_timeout_seconds` (default 1800; the module validates 600 to 7200), `emr_spark_applications` (default Spark). | OBSERVED (`environments/course/variables.tf` lines 392 to 510, read) |
| F8 | Idle auto-termination applies only when the cluster is idle (no step, no YARN work). A busy cluster is never bounded by it. EMR also creates its own interface endpoint `emr-service-vpce`, outside Terraform. It blocks security-group removal unless the human deletes it first. | OBSERVED (module comments; `docs/emr-elasticity-attempt-2026-11.md` sections 5 and 14) |
| F9 | `scripts/run-bounded-pipeline.sh` runs one Step Functions execution on an already-enabled cluster. It refuses a CORE count above `SC_OPS_EMR_CORE_BASELINE` (default 2, ceiling 4), so the scaled window needs `SC_OPS_EMR_CORE_BASELINE=3`. It never creates, resizes or stops a cluster, and its timeout does not stop the EMR step. It may run `sbt packageJobs` if the jar for HEAD is absent. Whether the baseline check runs only at start or also while polling is UNVERIFIED. | OBSERVED in plan v1 F6 and section 5 (script header, read by an earlier instance); not re-read now |
| F10 | Local scalability campaign, 10k cohort, wall seconds per run (`target/phase15-logs/exp-c/run-records.jsonl`, read): N=1: 661, 660. N=2: 481, 496. N=4: 406, 435. N=8: 495 (r1 as given by the orchestrator); the file also holds other N=8 r1 entries (270 and one with no value) and r2 375 that I have NOT reconciled. N=14: 526, 421. 50k: N=4 1621, N=8 1501, N=14 1667 (one run each). | OBSERVED (file) for the numbers shown. The extra N=8 entries are UNEXPLAINED here; the exp-c owner must explain them before any figure is cited. |
| F11 | Local N=1 to N=4 speedup at 10k is about 1.6 (661 to 406..435 s), and there is no further gain beyond N=4. Local 10k runs with identical inputs have differed by up to 31 percent (585 versus 406 s, earlier a/b runs). | OBSERVED (F10 file, `elasticity-local-plan-v1.md` O3) |
| F12 | The 10k inputs exist in the curated bucket under `experiments/elasticity-v1/in/10000`: 30 export objects, 7,881,359 bytes, and the assignments file, 20,679,470 bytes. | relayed (`docs/emr-elasticity-attempt-2026-11.md` section 6; not re-read from AWS after window 3; I did not call AWS) |
| F13 | 50k inputs in S3: NOT documented anywhere I read. The manifest says `upload.status: not_done` and the Stage 0 plan says "no 50k input". Treat as NOT UPLOADED (status UNKNOWN until the human lists `in/50000/`). | UNKNOWN |
| F14 | Budget: professor's cap USD 25 gross usage including credits. Tally of the three windows of 2026-11-19 about USD 2.0 (computed from unverified list prices, not billed). Human limits so far (ceiling 2.50, stop 2.20 for the smoke) are used up. The project spend limit was reported removed on 2026-11-19 (advanced features), so nothing caps spend except the human. | relayed (`target/phase15-logs/smoke-approval-2026-11-19.md`, read; the tally is the orchestrator's) |
| F15 | Deadline about 2026-11-24. The professor accepted a smaller, carefully explained elasticity experiment. The human runs every apply, step and teardown. Agents never touch keys. | relayed |
| F16 | `scripts/check.sh` passed (exit 0, 9 gates, 3,379 tests passed, 0 failed, 4 canceled) on the working tree that became `a6cc5fb`. It ran on the UNCOMMITTED tree (tree=dirty, HEAD was `3610f6d` then). Equality of that tree with `a6cc5fb` was not verified by hash. HEAD is `a6cc5fb`. `git diff --name-only a6cc5fb HEAD -- modules project build.sbt prompts` printed nothing (trivially, HEAD equals `a6cc5fb`). | the check result is relayed (approval record, S13 review); the empty diff is OBSERVED |
| F17 | Phase 15 elasticity gate: "at least one scale-out and one scale-in event with synchronised timestamps". | OBSERVED (plan v1 F14) |

Cost unit prices used below (ALL ASSUMED, re-check before approval):

| Item | Assumed value | Basis |
|---|---|---|
| m5.xlarge EC2 on-demand, us-east-2 | USD 0.192 per hour | list price from memory and module comments |
| EMR surcharge per instance | USD 0.048 per hour | same |
| Node total (primary or core) | USD 0.24 per node-hour | sum |
| EBS | about USD 0.01 per node-hour | 64 GiB data plus 32 GiB root, gp3, rounded |
| Interface endpoints | about USD 0.01 per AZ-hour each; I assume 2 AZ and 2 endpoints (ours, plus EMR's own `emr-service-vpce`), so USD 0.04 per hour while both exist | AZ count and the price UNVERIFIED |
| S3 requests, KMS, CloudWatch reads, small download for the equality check | allowance USD 0.05 to 0.15 per window | guess |

## 1. The question, the hypotheses and what the experiment can support

Question. When the Spark graph-analytics job (S06) of the 10k cohort runs on an EMR cluster that starts with one core node and has a managed scaling policy of 1 to 3 core nodes, does EMR add core nodes during the step and release them afterwards, and does the step then finish sooner than the 37 min baseline measured with one fixed core node?

Hypotheses as pre-registered in `experiments/manifests/exp-b-elasticity-v1.yaml` (status: PROPOSED, NOT confirmed by the human; the human's approvals of 2026-11-19 and 2026-11-20 covered Stage 0 only and say so explicitly):

- H1 (elasticity observed). The manifest states it for the 50k cohort: during the step, EMR requests more than one core node, and afterwards the count returns to 1, with AWS timestamps. UNCONFIRMED rule. This plan proposes to test H1 on the 10k cohort instead, because 50k is not affordable and was never run in the cloud (section 2). That is a change of scope that needs the human's confirmation.
- H2 (size effect). Manifest: at 10k the scaled cluster is NOT faster than the fixed one and may cost more; at 50k it is faster. UNCONFIRMED. With only a 10k run, only the 10k half of H2 can be tested. The 50k half is NOT testable in this window and is reported as "not tested".
- H3 (determinism, multiset equality of outputs per dataset, float last-digit differences reported as their own class). UNCONFIRMED but cheap to check.

Decision rules in the manifest (`decision_rules`, status PROPOSED, not confirmed) require both scaled repetitions to beat both fixed repetitions. That rule cannot be applied to one fixed run and one scaled run. Section 4 proposes replacement rules for the human to confirm.

What the recommended experiment CAN support:
- An existence statement: under this one job configuration, on this one cluster shape, managed scaling did or did not add core nodes during a 10k step, with AWS timestamps for each node, and did or did not release them afterwards.
- The delay from the start of the step to the first extra node becoming ready, from instance timelines.
- Node-hours and computed cost of that run.
- Whether the output equals the local reference.

What it CANNOT support:
- Any speedup or efficiency claim with a statistical basis: n is 1 scaled run (2 at most) against 1 baseline run, and cloud run-to-run variance is unknown (F2). A difference inside the noise band of section 4 is reported as "no difference distinguishable".
- Any statement about 50k, 100k or larger inputs.
- Any statement about managed scaling in general. A missing scale-out means "none under this job configuration".
- Cost-efficiency (cost per unit of speedup), network shuffle behavior, or scale-in behavior on other workloads.

## 2. Candidate designs

Common timing facts (OBSERVED unless marked): cluster ready in about 5 min after apply; EMR's own endpoint deletes in about 2.5 min; teardown apply about 3 to 5 min (the human's observation, relayed). Idle timeout default 1800 s (module validates 600 to 7200).

### 2.1 YARN arithmetic (reasoned from F3 and F5; the NodeManager limit is relayed as observed, everything else is ASSUMED)

Per core node: 12288 MiB, 4 vCores. Driver container (cluster mode, runs on a core node): 4096 + 768 = 4864 MiB, 1 vCore. Executor container: 3072 + 1024 = 4096 MiB, 2 vCores (executor-cores 2). Container rounding by YARN is ignored (minimum allocation unknown, UNVERIFIED).

| Core nodes | Memory-only fit (YARN counts memory only) | Fit if vCores are enforced (4 per node) |
|---|---|---|
| 1 | driver 4864 + 1 executor 4096 = 8960; the second executor would need 8192 + 4864 = 13056 > 12288, so only 1 executor fits (matches the observed one-executor fit) | driver 1 + executor 2 = 3 vCores; a second executor needs 5, so 1 executor |
| 2 | node A: driver + 1 executor; node B: 3 executors (3 x 4096 = 12288, exactly the limit) = 4 executors | A: 1; B: 2 = 3 executors |
| 3 | A: driver + 1; B: 3; C: 3 = 7 executors | A: 1; B: 2; C: 2 = 5 executors |

Whether the exact-fit case (3 x 4096 on one 12288 node) is accepted is UNVERIFIED. Which resource calculator EMR uses (memory-only or memory plus vCores) is UNVERIFIED. So 3 core nodes hold 5 to 7 executors, 2 core nodes hold 3 to 4, 1 core node holds 1.

Consequences:
1. The rev 3 setting `maxExecutors=2` asks for at most 2 executors. On one core node the second cannot be placed, so it stays pending. Whether the baseline step had a pending container is UNKNOWN (CloudWatch ContainerPending for the baseline cluster is a free read-only check, section 5 step 0). With the policy, one pending 4096 MiB container might make EMR add ONE core node (2 core nodes hold 4 executors), but never a third node, because a 3rd node is useful only if more than 4 (memory-only) or 3 (vCore-enforced) executors are wanted.
2. To make a 1 to 3 scale-out possible, `maxExecutors` must be at least 5 (above the capacity of 2 nodes in both models, and within the capacity of 3 nodes in both). `maxExecutors=6` fits 3 nodes in the memory-only model (7) and leaves one pending in the vCore model (5). Both are fine because the policy caps at 3 nodes. So the scaled spec needs `maxExecutors=6`. All other rev 3 settings stay identical.
3. This spec change is part of the treatment (the experiment's independent variable is cluster capacity availability), not a tuning of production code or of an evaluation set. It is a pre-registered design change made BEFORE any run and recorded in a new manifest. It must not be altered after seeing a result (law 5). The baseline ran with `maxExecutors=2`. Because only one executor ever fits on one node, the running configuration of baseline and of the scaled run is the same until capacity arrives. This is an argument, not a proof, and is listed as a limitation.
4. With 48 shuffle partitions and 2 cores per executor, 1 executor runs 2 task slots and 6 executors run 12. The local data (F11) show the job gains little beyond 4 threads, so the speedup from extra capacity is expected to be small (an expectation, not a measurement).

### 2.2 Design A: one managed-scaling window, 10k, 1 to 3 core nodes (A with an optional second step: A+)

- Cluster: 1 primary + 1 core at start, managed scaling min 1, max 3, idle timeout proposed 1200 s (20 min; the human tears down earlier once scale-in is seen).
- Run: one 10k step with the scaled spec. Optional A+: after scale-in has been observed (cluster back to 1 core node), a second identical 10k step with a new run id on the same cluster. This is a replicate of the scale-out and scale-in cycle and a second timing sample. A second step started while the cluster is still at 3 nodes would measure a fixed-3 steady state and hide scale-in, so the order is fixed: step 2 only after scale-in.
- Terraform: no code change. Environment variables from F7: `TF_VAR_enable_emr_spark=true`, `TF_VAR_enable_emr_mapreduce=false`, `TF_VAR_emr_core_instance_count=1`, `TF_VAR_emr_managed_scaling_min=1`, `TF_VAR_emr_managed_scaling_max=3`, `TF_VAR_emr_idle_timeout_seconds=1200`, plus the earlier non-default values (`plan.sh` refuses `*.tfvars` other than the example). Script environment: `SC_OPS_EMR_CORE_BASELINE=3`.
- Spec: a new file (proposed name `scripts/pipeline-specs/exp-b-spark-10000-scaled.json`, authored by infra-engineer because `scripts/**` is theirs) identical to rev 3 except `spark.dynamicAllocation.maxExecutors=6`. The rev 3 file and its sha256 stay untouched, so the Stage 0 pin remains valid. The new file gets its own sha256 pin in the new manifest.
- 50k spec: NOT used. Not revised in this window.
- Inputs: the 10k inputs already exist in S3 (F12, relayed). The human re-lists them before the run. No upload.

Cost (ASSUMED prices, computed with node-hours x 0.24 + EBS 0.01 per node-hour + endpoints 0.04 per hour + allowance):

| Scenario | Assumptions | Node-hours | Nodes | EBS | Endpoints | Allowance | Total USD |
|---|---|---|---|---|---|---|---|
| A low | start 5 min; step 28 min, extra nodes ready at about minute 6 to 10; tail 12 min at 3 nodes average; human tears down right after scale-in | 2.45 | 0.59 | 0.02 | 0.04 | 0.05 | 0.71 |
| A central | step 36 min with 4 nodes from about minute 9; scale-in within a 20 min tail (3 nodes average for 20 min) | 3.26 | 0.78 | 0.03 | 0.05 | 0.08 | 0.95 |
| A upper bound | 4 nodes running for the whole window; step 60 min (the human stop); full 20 min idle tail; endpoints 0.1 h before the cluster and 0.25 h after | 5.66 | 1.36 | 0.06 | 0.07 | 0.15 | 1.64 |
| A+ extra low | second step 28 min, back to 2 nodes first then 4 nodes | 2.58 | 0.62 | 0.03 | 0.03 | 0.03 | 0.71 |
| A+ extra central | second step 36 min, second tail 20 min | 3.49 | 0.84 | 0.03 | 0.05 | 0.05 | 0.97 |
| A+ extra upper bound | second step 60 min and 20 min tail at 4 nodes | 5.33 | 1.28 | 0.05 | 0.05 | 0.10 | 1.49 |

RE-CHECK 2026-11-20 (COMPUTED, ASSUMED prices): the archived window 3 timelines show cluster creation 19:16:06 and step start 19:29:01 (13 minutes, not the 5 assumed above), and cluster end 6 minutes after the step end. CORRECTED after the second review (my first version stated 2 nodes for the extra minutes but used 4 nodes for the upper bound). Node count applied to the 8 extra minutes, per scenario: low and central, 2 nodes (1 primary + 1 core, because managed scaling can add nodes only once the step creates demand); upper bound, EITHER 4 nodes (the plan's own definition of the upper bound: 4 nodes for the whole window) OR 2 nodes (what can physically run before the step). Extra cost per 8 minutes at 2 nodes: 0.267 node-hours x 0.24 = 0.064 for nodes, plus EBS 0.003 and endpoints 0.005 (8 minutes x 0.04 per hour) = 0.072. At 4 nodes: 0.533 node-hours x 0.24 = 0.128, plus EBS 0.005 and endpoints 0.005 = 0.138. Results (COMPUTED, ASSUMED prices, rounded to 0.01): low 0.71 + 0.07 = 0.78; central 0.95 + 0.07 = 1.02; upper bound 1.64 + 0.07 = 1.71 (2 nodes extra) or 1.64 + 0.14 = 1.78 (4 nodes extra, the plan's own upper-bound definition). With node cost only (no EBS or endpoint share) the figures are 0.77, 1.01 and 1.70. None moves by more than 10 percent (the 4-node upper bound is +8.5 percent). The ceiling 2.00 holds. The upper bound is 1.70 to 1.78 depending on the model, that is AT OR ABOVE the human stop of 1.70 in every version, so in the worst case the stop rule ends the window before the step finishes. The human must confirm whether to keep 1.70; the numbers 2.00 and 1.70 are not changed.

Ranges (as first written): A (one step) USD 0.71 to 1.64, central about 0.95. A+ (two steps) USD 1.42 to 3.13, central about 1.92. Proposed ceilings if the human approves: A USD 2.00 with human stop at USD 1.70 computed; A+ USD 3.50 with human stop at USD 3.10, counted from the apply and including both endpoints.

Duration (elapsed, human attended): apply and cluster ready about 10 min (observed about 5 min for the cluster; the endpoint and security groups come first); step 25 to 45 min (baseline 37 min); scale-in and idle tail up to 20 min (the policy's scale-in delay is UNVERIFIED); evidence collection 10 min; teardown with endpoint deletion about 10 min. Total A about 1.5 to 2 h; A+ about 2.5 to 3.5 h.

Risks: see section 7. Information gain: the only design that can meet the Phase 15 gate F17 (scale-out and scale-in with timestamps), and the only one that exercises the managed scaling policy at all (F6: never run).

### 2.3 Design B: fixed 2-core and fixed 3-core windows

- Two windows, each one 10k step, no managed scaling (min equal to max, so no policy, per F6). Window 2c: `emr_core_instance_count=2`, min=max=2, `maxExecutors=4`. Window 3c: `emr_core_instance_count=3`, min=max=3, `SC_OPS_EMR_CORE_BASELINE=3`, `maxExecutors=6`. Two new specs from infra-engineer. The existing 1-core baseline (F1) is the third point, one run.
- Terraform: no code change.
- Cost (same assumptions, tail 0 because the human tears down right after the evidence read):

| Window | Low | Central | Upper bound |
|---|---|---|---|
| 2 core (3 nodes) | 0.56 | 0.69 | 1.09 |
| 3 core (4 nodes) | 0.72 | 0.89 | 1.40 |
| Both windows | 1.28 | 1.58 | 2.49 |

Duration: two separate windows, each about 1.2 to 1.7 h elapsed, 2.5 to 3.5 h in total.

Information gain: three static points (1, 2, 3 core nodes), n=1 each, on cluster size versus wall time. It gives no elasticity at all (no scale-out, no scale-in, no policy), so it does NOT meet gate F17 and cannot answer the elasticity question. Given the local result (F11: flat beyond 4 threads), the expected finding is a small difference inside the unknown noise band. Cost is higher than A for less relevant information.

### 2.4 Design C: no more cloud

- Report Stage 0 (one 10k run, 37 min, fixed 1 core, output equal to local) plus the local scalability campaign (exp-c: 10k N in {1, 2, 4, 8, 14}, 50k N in {4, 8, 14}), clearly labelled as scalability on one machine, not elasticity. State plainly that managed scaling was never exercised, with the reasons (six cluster creations failed on a tag requirement, two Spark windows failed, one succeeded).
- Cost USD 0. Duration: writing only. Risk: the elasticity requirement of the course is met only in the weaker form the professor accepted (a smaller, carefully explained experiment); whether a purely local-plus-smoke report satisfies that is a question for the human and the professor (open question Q2).
- Information gain: none new. It is the fallback if A is not approved or fails.

### 2.5 Comparison

| | A | A+ | B | C |
|---|---|---|---|---|
| Cost range USD (assumed) | 0.71 to 1.64 | 1.42 to 3.13 | 1.28 to 2.49 | 0 |
| Elapsed | 1.5 to 2 h | 2.5 to 3.5 h | 2.5 to 3.5 h | none |
| Exercises the managed scaling policy | yes | yes, twice | no | no |
| Can meet gate F17 | yes | yes | no | no |
| Speed comparison | one scaled run versus one baseline run | two scaled runs versus one baseline run | three static points, n=1 each | none |
| Main risk | weak result from scaling lag | same, plus more spend | weak result, no elasticity | requirement not met in full |

## 3. Recommendation

Run Design A (one scaled window, one 10k step), with the second step of A+ left as a decision the human takes after step 1 under the rule below. Do not run B. Keep C as the fallback and as the base of the report in any case.

Reasoning, with the weak points stated:

1. The question is elasticity, and only A exercises the policy and can produce the scale-out and scale-in timestamps that the Phase 15 gate asks for (F17). B cannot, and C does not try.
2. The cost is small against the cap: about USD 0.7 to 1.6 (A), against a USD 25 cap and about USD 2.0 spent today (assumed prices). The binding constraint is time to the 2026-11-24 deadline and the human's attention, not money.
3. The honest expectation for the SPEED result is weak. Reasoning (ASSUMED, from local data F10 and F11): locally the job gains about 1.6 times from 1 to 4 threads and nothing beyond, so it is largely sequential (many short iterative Spark jobs). If an extra node became ready about 8 minutes into a 37 minute step and then sped the remaining 29 minutes up by 1.5 times, the step would shrink to about 27 minutes, a 28 percent reduction, which is at the edge of the 30 percent noise band proposed in section 4 and inside the 31 percent spread seen between identical local runs. The most likely outcome for P2 is therefore "no difference distinguishable", not a win. A clear speed claim is unlikely and is not the aim. The plan should be written and explained as an existence and timing test of managed scaling, not as a speedup test.
4. Scaling lag: nodes took about 5 min to become ready at cluster start, and EMR evaluates scaling on its own schedule (UNVERIFIED). Extra capacity may arrive only after a quarter of the step has passed, and it may arrive after the demand has already fallen. A short or demand-light job can finish before any benefit. That is a result, not a failure of the experiment.
5. P1 (scale-out and scale-in observed) is the likely success path, but is not guaranteed. Scale-out needs EMR to react to pending containers (UNVERIFIED how it computes demand). Scale-in needs EMR to release nodes within the idle tail (UNVERIFIED delay), before the idle timeout terminates the whole cluster; the two must be told apart in the evidence (section 4).
6. A second step (A+) is worth its cost only if step 1 shows both scale-out and scale-in. It then gives a replicate of the cycle and a second timing sample, which lifts the result from a single observation to two, still without a confidence interval. If step 1 shows no scale-out, a second step would repeat a null result and should not be run.
7. Do NOT run if any of these holds: the human is not willing to approve a new ceiling after the earlier limits were used up; the ledger re-read shows the combined total at or above USD 15 (stop rule in the manifest); the filed baseline raw data (now archived under `experiments/raw/exp-b-stage0/`, UPDATE 2026-11-20) is not committed before the window, because the baseline would then not be pinned; or the human prefers to spend the remaining days on the report. In those cases, choose C. The expected information gain of A on speed is low (point 3); its gain on elasticity existence is moderate and is the reason to run it.
8. 50k stays out of the window (section 6). That is a stated gap, not hidden.

## 4. Pre-registered decision rules and metrics for Design A (ACCEPTED by the human on 2026-11-20, Update 5; revised wording of 2026-11-20 below)

These replace the manifest's two-repetition H2 rule for this window. The human accepted them on 2026-11-20. The independent review then required the clarifications marked REVISED in 4.2, 4.3 and 4.5 (no change of the accepted intent; the human sees them in the manifest sha256 they approve). They are fixed in the new manifest `experiments/manifests/exp-b-elasticity-scaled-v2.yaml` before the run and not changed afterwards.

### 4.1 Metrics and sources (all read-only, UTC, from AWS; raw output filed unedited with sha256 under `experiments/raw/<experiment-id>/<run id>/`, written once)

| Metric | Source | Label |
|---|---|---|
| Step wall time (End minus Start of the step Timeline) | `aws emr describe-step`, `list-steps` | the same source as the baseline (F1) |
| Cluster ready time | `aws emr describe-cluster` Timeline | |
| Core node count over time, exact per-node ready and end times | `aws emr list-instances` (all states, with per-instance Status.Timeline: Creation, Ready, End) and `aws emr list-instance-groups`-equivalent: note `list-instance-groups` does NOT exist as used by the script earlier (commit `17dc04f`); the instance-group and policy state come from `describe-cluster` and `aws emr get-managed-scaling-policy` (name UNVERIFIED, check the CLI help) | the timelines are the PRIMARY evidence for P1 |
| CoreNodesRunning, CoreNodesPending, TotalNodesRunning, YARNMemoryAvailablePercentage, ContainerPending, ContainerAllocated, AppsRunning | CloudWatch namespace `AWS/ElasticMapReduce`, dimension JobFlowId, `aws cloudwatch get-metric-statistics`, read after the window | metric names are ASSUMED; EMR publishes at 1 or 5 minute resolution (UNVERIFIED), so a short scale-out can be visible only in the instance timelines |
| Executor count over time | the driver container stderr in the EMR log bucket (executor requested and registered lines). Event log is off in rev 3, so no Spark event log exists | UNVERIFIED that the lines are present at the default log level; if absent, "not measured" |
| Node-hours and computed cost | sum of instance Ready-to-End runtime times 0.24, plus endpoint hours times 0.04, plus EBS | computed, ASSUMED prices, labelled computed |
| Measured cost | AWS billing console by service, next day, before credits | pending until read |
| Output equality | multiset comparison per dataset of the cloud output against the local reference, with run-id normalisation, as in window 3 (257 equal, 2 float-only). Download about 300 MB (egress about USD 0.03, ASSUMED) | scratch tool, labelled so |

### 4.2 Primary question P1: was elasticity observed (H1, tested on 10k)

- SUCCESS: from the instance timelines, at least one additional core instance (beyond the first) reaches a Ready time while the step is RUNNING (REVISED: the parenthesis "or before the idle timeout fires" is removed), AND at least one core instance later gets an End time, dated before the cluster's own termination time and not caused by the human's teardown or by idle auto-termination (cluster state-change reason and times prove which). CloudWatch CoreNodesRunning (when available) is consistent with the timelines. Timestamps for scale-out request, ready and scale-in are listed.
- PARTIAL (scale-out only): extra core nodes appeared, but none was released before the cluster terminated or the human stopped the window. Reported as "scale-out observed, scale-in not observed within the tail of N minutes". The gate F17 is not met.
- FAILURE (a result): ContainerPending greater than 0 for at least 10 consecutive minutes while the step ran, and CoreNodesRunning stayed 1. Reported as "no scale-out under this job configuration". It is not repaired and does not falsify managed scaling in general.
- NO SCALE-OUT, DEMAND BELOW THRESHOLD (REVISED, new named outcome): CoreNodesRunning stayed 1 for the whole step and ContainerPending was above 0 for less than 10 consecutive minutes. Not a failure of managed scaling and not a success. Reported as inconclusive-for-scaling, with the demand evidence.
- INCONCLUSIVE: the cluster did not reach WAITING in 30 minutes; the step FAILED or timed out; the instance timelines or metrics are missing; or the human stopped the window before 25 minutes of the step. Reported with the failure class of section 5.

### 4.3 Secondary question P2: was the step faster (H2, 10k half only)

Baseline: one run, 2247 s (F1), relayed. Proposed noise band: plus or minus 30 percent of the baseline, taken from the 31 percent spread of identical local runs (F11), assuming the cloud spread is similar (UNVERIFIED, no cloud repetition exists). Band: 1573 s to 2921 s (26.2 to 48.7 min). REVISED note: the band is deliberately wide (conservative), so FASTER is hard to reach and "no difference distinguishable" is the expected outcome.
- FASTER: scaled step time below 1573 s, AND P1 is SUCCESS or PARTIAL. Stated as "faster than the single baseline run by more than the assumed noise band", with n=1 versus n=1.
- SLOWER: above 2921 s. Stated the same way.
- NO DIFFERENCE DISTINGUISHABLE: between the two. This is the expected outcome (section 3 point 3).
- With A+, both scaled times must lie on the same side of the band for the claim; otherwise "no difference distinguishable".
- No confidence interval is given for any n below 3. Both values and the range are reported.
- Cost per run is reported beside the time (node-hours, computed). A scaled run that is not faster costs more node-hours than the baseline. COMPUTED from the archived window 3 timelines (CORE and MASTER instance Creation 19:16:19.9 to End 20:12:36.8 -06:00, 56.3 min each, 2 nodes = 1.876 node-hours for the whole cluster life; the step alone, 37.4 min on 2 nodes, is 1.247 node-hours; `NormalizedInstanceHours` 16 in `window3-describe-cluster.json`, which is 2 instances x 8 per xlarge x 1 hour, INFERRED as rounded up per instance): the central scaled case (2 nodes for 9 min, then 4 nodes for 27 min) uses 2.1 node-hours in the step, about 1.7 times the baseline step, and the upper bound (4 nodes for 60 min) 4.0, about 3.2 times. This is stated. The earlier figure "0.5 node-hours per 37 minutes" was wrong and is withdrawn.

### 4.4 Equality check P3 (H3)

- SUCCESS: 259 tables present, none missing, every table multiset-equal to the local reference except tables that differ only in float last-digit values, reported by count (window 3 had 2).
- FAILURE: a missing table, a row-count difference, or a difference that is not float last-digit. Route to spark-engineer. Not repaired in the experiment.

### 4.5 Stopping rule for the window

- Human stop at USD 1.70 computed spend for A (USD 3.10 for A+), counted from the first apply, endpoints included. The ceiling is USD 2.00 (A) or USD 3.50 (A+). These are the human's stop rules, not AWS-enforced caps.
- Abort and tear down if the cluster is not WAITING within 30 minutes.
- If the step is not COMPLETED 60 minutes after its start, tear down (the script timeout does not stop the EMR step).
- After the step: wait for scale-in at most 20 minutes after the step ends, then tear down regardless (REVISED: the earlier "plus 5 minutes" is removed, because the 1200 s idle timeout can end the cluster at about 20 minutes, UNVERIFIED how EMR counts idle time). The cluster state-change reason and times are mandatory evidence for scale-in; without them a node End time is not counted.
- Stop on any exit code 1 or 6 of the pipeline script. Exit 7 means the WAIT timed out, NOT that the step failed: read the step state from EMR before any teardown decision (REVISED). A retry needs a new human decision, a new run id, and stays inside the ceiling only if budget remains; one cluster window only.
- Failed runs are kept and reported. Nothing is edited to improve a number (law 5).

## 5. Approval checklist, sequencing and teardown

### 5.1 Step 0, no cost, before any approval

1. DONE 2026-11-20: the baseline raw data is archived under `experiments/raw/exp-b-stage0/` (describe-cluster, describe-step, list-steps, list-instances for window 3, `j-04672041CTG0LNKRG4LZ`), with sha256 in `experiments/raw/checksums.sha256`. The human commits it before the window. Check whether the EMR logs bucket still holds the logs (expiry 14 days, `emr_logs.tf`, read by the documentation author).
2. (Still open) Free diagnostic: read CloudWatch ContainerPending, YARNMemoryAvailablePercentage and CoreNodesRunning for that baseline cluster (metrics persist for some days, retention UNVERIFIED). If ContainerPending was greater than 0 during the baseline (the second executor of `maxExecutors=2` could not be placed), that shows the scaling signal existed even in the baseline.
3. Re-read the AWS billing console, the Budgets page, the Anthropic and Voyage usage pages and fill the cost tally of section 6 (replaces the orchestrator's USD 2.0 estimate, which is computed from unverified prices). Check the AWS pricing page for m5.xlarge us-east-2, the EMR surcharge, and the interface endpoint price per AZ-hour.
4. Confirm the 10k inputs still exist: `aws s3 ls s3://<curated>/experiments/elasticity-v1/in/10000/ --recursive --summarize` (expect 31 objects and 28,560,829 bytes if F12 is exact: 7,881,359 + 20,679,470; the sum is my arithmetic).

### 5.2 Artifacts to create (owners)

| Artifact | Owner | Note |
|---|---|---|
| `scripts/pipeline-specs/exp-b-spark-10000-scaled.json` = rev 3 with `maxExecutors=6` only | infra-engineer | experiment-engineer cannot write `scripts/**`. The diff against rev 3 must show exactly one changed value. |
| New manifest `experiments/manifests/exp-b-elasticity-scaled-v2.yaml` (hypothesis, variables, metrics, decision rules of section 4, stopping rule, cost limit, spec sha256, production commit rule) | experiment-engineer, on a later work order after the human picks a design | A new file rather than an edit of the pinned `exp-b-elasticity-v1.yaml`, so the Stage 0 approvals and hashes stay valid. |
| Dry validation of the new manifest with `scripts/run-experiment.sh --manifest ...` (no cloud call, `--execute` refused) | experiment-engineer | whether the validator accepts the new key set is UNVERIFIED |
| Cost tally rows | human (the ledger under `docs/agent-runs/` is human-owned) | |

### 5.3 Approval items the human records in chat (nothing starts before this)

1. Design chosen: A, A+, or C.
2. New manifest path and its sha256, measured with `shasum -a 256` after the commit.
3. Scaled spec path and sha256, measured the same way, and the one-value diff against rev 3.
4. Production commit: the commit that contains the new manifest and spec (HEAD at run time). Confirm clean tree, and `git diff --stat a6cc5fb HEAD -- modules project build.sbt prompts` is empty (Scala identical to the commit whose full check passed, F16). If any Scala differs, a new full check is required first.
5. Cost ceiling and human stop: proposed A USD 2.00 / 1.70, A+ USD 3.50 / 3.10, computed from the apply, endpoints included.
6. Capacity change (law 6): core nodes up to 3, one window. This is the approval with a cost estimate that law 6 requires. The proposed core maximum is 3, not 4.
7. Confirmation of the section 4 decision rules (they are still unconfirmed), of the scope change (H1 on 10k instead of 50k), and of the idle timeout (1200 s proposed).
8. Who runs what (below).

### 5.4 Who runs what

| Action | Who |
|---|---|
| Set `TF_VAR_*` and `SC_OPS_EMR_CORE_BASELINE=3`, plan review, apply, teardown apply | the human, outside agent sessions (apply is denied to every agent). `scripts/plan.sh` is deploy-engineer's under S16 and may be run by the human. |
| Run the step: `scripts/run-bounded-pipeline.sh --phase spark --pipeline-spec scripts/pipeline-specs/exp-b-spark-10000-scaled.json --dataset-id dblp --dataset-version 2026-11-01 --sample-size 10000 --run-id run-<new lowercase version-4 uuid> --i-acknowledge-the-usd-25-budget --timeout-seconds 3600` (REVISED: the script requires the `run-` prefix; its `--timeout-seconds` range is 60 to 14400, observed in the script) | deploy-engineer under S15, or the human. The script waits at most 3600 s but does not stop the step. Exit 7 means the wait ended, not that the step failed. |
| Read-only evidence calls and pasting them unedited | the human, or experiment-engineer under an explicit orchestrator instruction (as for the Stage 0 baseline captures, which were read-only describe and list calls). The evidence collector for the scaled window is still outside the registry: no registered script collects it, so each capture is a single read-only aws call logged in a capture-commands file. |
| Filing raw results with sha256, summary report | experiment-engineer |
| Equality comparison against the local reference | the human or spark-engineer with the scratch tool, labelled untracked |
| Full check, if any Scala changed | test-engineer (`scripts/check.sh`, S12) |

### 5.5 Sequencing with sbt and the stop hooks

1. The local exp-c campaign must be finished and no sbt running before anything else uses sbt. Check with `ps -axo pid,command | grep "[j]ava.*sbt"` (rule 2 of `docs/agents.md` section 16). `run-bounded-pipeline.sh` runs `sbt packageJobs` if the jar for the new HEAD is not in S3, so a new commit means a new jar build: one sbt at a time, run under `nohup` with a literal log path under `target/phase<N>-logs/` and a final `EXIT=` line if it is slow (rule 3).
2. No full check is needed if the commit changes only the spec, the manifest, reports and docs and the Scala diff of 5.3 item 4 is empty. If Scala changed, test-engineer runs `scripts/check.sh` once, and a second failure goes to the human (rule 1).
3. The orchestrator must not start a competing sbt to clear the Stop hook while a subagent holds sbt (rule 5). SubagentStop stays strict (rule 6): an agent that changed Scala and ran only `<project>/test` records the expected block, it does not write the marker.
4. A hook block is evidence, not something to rephrase around (rule 4). Hook false positives on prose that mentions forbidden verbs were already hit in this project (documentation author, section 17).

### 5.6 Sequence of the window (all human-run, one command at a time, no keys, profile values or account ids in any paste)

1. Commit manifest, spec and this plan; record HEAD; clean tree.
2. Human approval (5.3).
3. Export the earlier non-default `TF_VAR_*` again (otherwise the plan shows unrelated diffs), then the A variables of 2.2. Check names only: `env | grep '^TF_VAR_' | sed 's/=.*//'`.
4. `scripts/plan.sh`. Review. Reasoned from code, NOT observed: adds the cluster, the managed scaling policy (now created, because max 3 is greater than min 1), three security groups plus egress rules, the `elasticmapreduce` interface endpoint and two alarms; in-place update of the dashboard. Stop on any destroy or replace.
5. Human applies. Record the UTC time: the billing clock and the human stop clock start here.
6. `aws emr describe-cluster` until WAITING (abort at 30 minutes).
7. Run the step. In a second terminal, poll every 2 to 3 minutes and paste: `aws emr list-instances --cluster-id <id>` and, if available, the CloudWatch CoreNodesRunning. This live view is only for the human's decisions; the filed evidence is the full read at the end.
8. When the step ends, keep polling until scale-in is seen or the tail limit of 4.5 is reached.
9. A+ only: second step after scale-in, new run id, same procedure.
10. Evidence read before teardown (read-only, unedited): `describe-cluster`, `list-steps`, `describe-step`, `list-instances`, `get-managed-scaling-policy` (name UNVERIFIED), `aws stepfunctions describe-execution`, CloudWatch `get-metric-statistics` for the metrics of 4.1, one `aws s3 ls --summarize` of the output prefix, and one listing of the driver stderr in the EMR log bucket.
11. Teardown, in this order:
    1. Delete EMR's own endpoint first: `aws ec2 delete-vpc-endpoints` on `emr-service-vpce` (the id is read by the human with `aws ec2 describe-vpc-endpoints`). Left in place it blocks the security-group removal for about 10 minutes (observed).
    2. `export TF_VAR_enable_emr_spark=false`, `scripts/plan.sh`, review (only the cluster, the policy, the security groups and egress rules, the interface endpoint and the alarms go; the in-place security updates from earlier commits are not tied to the flag and stay), and the human applies.
    3. Verify: `aws emr list-clusters --active` returns nothing, `aws ec2 describe-vpc-endpoints` shows no interface endpoint, Terraform outputs show `emr.spark.enabled` false and `cluster_id` null. Record the teardown time.
12. Next day: read the billing console by service, before credits, and fill the cost tally.

## 6. Does the 50k spec need revising, and are the 50k inputs uploaded?

- This plan does NOT run 50k. Reasons: the 10k step took 37 min on one executor; 50k took about 3 times as long locally (1500 to 1670 s versus 406 to 526 s on the machine), so a cloud 50k step on the same cluster would be of the order of 1.5 to 2 h (ASSUMED, no cloud measurement), which at 4 nodes costs of the order of USD 2 to 3 for one run alone; the plan-size problem that killed window 2 was shown fixed in the cloud only at 10k (F1), and plans at 50k are larger (UNVERIFIED); and the inputs for 50k are not known to be uploaded (F13).
- If the human decides to add 50k anyway, these items are mandatory first: (1) revise the 50k spec to the rev 3 settings (driver 4g plus 768m, `autoBroadcastJoinThreshold=-1`, eventLog off, UI off, the three retention settings, slow-event logging off), with `maxExecutors` as decided for the scaled window; the old settings (driver 2g, min 2, initial 2) would not fit one core node (2 initial executors at 4096 MiB plus a 2560 MiB driver is 10752 MiB, which fits memory-wise, but the 2g driver is the setting that failed at 10k); the infra-engineer authors it and the sha256 is re-pinned; (2) upload the 50k export and assignments to `experiments/elasticity-v1/in/50000/` (the human, `aws s3 cp` outside the registry, with a dry run first, then count and bytes, then one sample checksum); the local 50k output is 2.2 GB, the Hadoop export about 91 MB (plan v1 F10); (3) a new cost estimate and approval.
- Status of the 50k upload today: UNKNOWN. The human lists `in/50000/` to settle it (open question Q5).

## 7. Risks, UNVERIFIED items and limitations

Risks:
1. Scaling may not trigger, or trigger late (UNVERIFIED how EMR computes demand; `maxExecutors=6` makes pending containers likely). Result: P1 FAILURE or PARTIAL.
2. Scale-in may not happen before the idle timeout ends the cluster, or may not happen at all while shuffle-tracked executors or the driver hold a node. Cluster termination and scale-in must be told apart from the state-change reason.
3. Scale-in during the step could remove a node that holds an executor, shuffle data or the driver container, and fail the run (UNVERIFIED whether EMR protects the ApplicationMaster node on a core group). A failed run is kept and reported.
4. The speed comparison rests on one baseline run with unknown cloud variance, and the baseline spec differs by `maxExecutors` (2 versus 6). The argument that the running configuration is equal until capacity arrives is not proven.
5. Step wall time includes Spark driver start-up on a possibly changing set of nodes; the two runs may not be comparable if the first executor is placed differently.
6. The managed scaling policy has never run in this account (F6). Creation with max 3 and min 1 could be rejected for a reason not yet seen (the plan could show it before any billing, the apply could fail after the endpoint exists and bills).
7. Cluster creation has been fragile: six creations failed before the tag fix, two Spark windows failed. Window 3 is one success.
8. EMR creates `emr-service-vpce` outside Terraform. Forgetting the first teardown step blocks the apply for about 10 minutes and the endpoints keep billing.
9. No cap exists outside the human (project spend limit reported removed). A hung step bills until the human acts.
10. Prices are ASSUMED. The endpoint count, AZ count and EBS cost are guesses; the billing console is the only source.
11. `SC_OPS_EMR_CORE_BASELINE=3` is needed, and whether the script checks the core count again during polling is UNVERIFIED; a refusal mid-run is a failed run, kept.
12. (Resolved 2026-11-20) The baseline raw data is filed under `experiments/raw/exp-b-stage0/`. Remaining: it is untracked until the human commits it.
13. The exp-c run records contain N=8 entries I could not reconcile (F10). I cite no N=8 figure beyond the one the orchestrator gave, and the local-scaling argument in section 3 uses only N=1, 2, 4 values.

UNVERIFIED list: EMR's scaling evaluation interval and demand formula; scale-in delay and whether the AM node is protected; the CloudWatch metric names and resolution; whether `get-managed-scaling-policy` is the right CLI name; the resource calculator (vCore enforcement); exact-fit of 3 executors on 12288 MiB; YARN minimum allocation rounding; the endpoint price, AZ count and whether any other endpoint bills; whether driver stderr logs carry executor lines at the default level; whether the validator accepts a new manifest key set; whether the second pending executor existed in the baseline; whether the 50k inputs exist in S3; whether `run-bounded-pipeline.sh` re-checks the core count during polling; the retention of CloudWatch data for the baseline cluster.

## 8. Cost-tally template for the human (fill from the billing console and the pricing page; rows only, no numbers invented here)

| Row | Window or item | Start (UTC) | End (UTC) | Resource | Computed estimate USD (node-hours x price, endpoint hours x price) | Console reading USD (service, before credits) | Date and page read | Note |
|---|---|---|---|---|---|---|---|---|
| 1 | 2026-11-19 endpoint overnight and first apply | | | interface endpoints | | | | |
| 2 | 2026-11-19 failed clusters (0 instances) | | | EMR, EC2 | | | | |
| 3 | 2026-11-19 window 1 (Spark, failed) | | | EMR nodes, endpoints | | | | |
| 4 | 2026-11-19 window 2 (Spark, failed) | | | EMR nodes, endpoints | | | | |
| 5 | 2026-11-19 window 3 (Spark, succeeded, baseline) | | | EMR nodes, endpoints | | | | |
| 6 | Scaled window, cluster | | | EMR primary, core, EC2, EBS | | | | |
| 7 | Scaled window, endpoints (ours and `emr-service-vpce`) | | | VPC endpoints | | | | |
| 8 | S3 storage, requests, KMS | | | S3, KMS | | | | |
| 9 | CloudWatch reads | | | CloudWatch | | | | |
| 10 | Data transfer out (equality download) | | | data transfer | | | | |
| 11 | Anthropic | | | | | | | |
| 12 | Voyage | | | | | | | |
| 13 | Other standing costs (Fargate, Neptune if any, DynamoDB, ECR) | | | | | | | |
| 14 | Total gross usage including credits | | | | | | | compare with the professor's USD 25 cap |

Prices to confirm on the pricing page, with date and link: m5.xlarge on-demand us-east-2; EMR surcharge per m5.xlarge hour; interface endpoint per AZ-hour and per GB; gp3 per GB-month; S3 data transfer out.

## 9. Open questions for the human

1. Do you approve Design A (or A+), with the scope change that H1 is tested on 10k instead of 50k? Or do you prefer C, with no more cloud spend?
2. Does a report with Stage 0 plus local scalability plus an honest "scaling not exercised" statement meet what the professor accepted? Did the professor's acceptance require a cloud scale-out observation?
3. New limits for this window: proposed A USD 2.00 ceiling and USD 1.70 stop, A+ USD 3.50 and USD 3.10, counted from the apply and including endpoints. What are your numbers? The earlier limits (2.50 and 2.20) are used up.
4. Do you accept the proposed decision rules of section 4, in particular the plus or minus 30 percent noise band taken from local runs, and the rule that a second step runs only after scale-in?
5. Are the 50k inputs uploaded to the curated bucket? (Not documented. List `in/50000/`.) If 50k is wanted at all, who revises the 50k spec and who uploads?
6. Is the baseline raw data of window 3 (describe-step, list-instances) still available to archive? Is the 37 min taken from describe-step Timeline?
7. Idle timeout: 1200 s proposed (more time to observe scale-in, about USD 0.2 to 0.3 more at 4 nodes) versus 600 s. Which?
8. Production commit: accept the commit that contains the new manifest and spec as the run commit, with the empty Scala diff against `a6cc5fb`?
9. Who writes the new scaled spec? It needs infra-engineer (`scripts/**`). Is the diff of one value (`maxExecutors` 2 to 6) acceptable as a pre-registered treatment, not as tuning?
10. Time: the window needs about 1.5 to 2 h (A) or 2.5 to 3.5 h (A+) of the human's attention, and the deadline is about 2026-11-24. Which day?
11. Can the exp-c owner explain the extra N=8 entries in `run-records.jsonl` before any local figure goes into the report?
