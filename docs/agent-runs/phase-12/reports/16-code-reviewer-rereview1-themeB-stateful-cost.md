# Report 16: code-reviewer, re-review of repair round 1, theme B (stateful resources, cost, data and contracts)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step e brief: fresh re-review of repair round 1 (code-reviewer)", theme B (`briefs/15-17-code-reviewer-rereview1.md`). Timestamp: not recorded. Findings and CLOSED statuses are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 12 step e, re-review of repair round 1, THEME B (stateful resources, cost, data and contracts). Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/15-17-code-reviewer-rereview1.md
THEME: B (passes 3, 5 and 7: S3-1 to S3-11, C5-1 to C5-10, F1 to F10; decisions D3, D4, D5, D8, D9)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. The reviewer has no Bash. No hook blocked any Read, Grep or Glob call. No Grep pattern used the guarded words. I read nothing under `.terraform/` and no state file.
TEST RESULTS: none were pasted. This is a read-only review. STATE.md says the orchestrator saw fmt, validate, `bash -n` and shellcheck exit 0 (`target/phase12-logs/d1-orchestrator-verify.log`). I did not see that output myself.
VALIDATION RESULTS: as above. I did not observe them.

## Verdict: APPROVE

No critical or major finding is open. Every first-round finding in Theme B is closed, except C5-3, which is partly closed. All seven new findings are minor or info.

## FILES READ (all under /Users/roserobot456/Projects/scholar_chain/)

- Phase evidence: docs/agent-runs/phase-12/{briefs/15-17-code-reviewer-rereview1.md, review-findings.md, STATE.md, briefs/13-infra-engineer-repair1.md, reports/13-infra-engineer-repair1.md, reports/07-code-reviewer-pass3-stateful.md, reports/09-code-reviewer-pass5-cost.md, reports/11-code-reviewer-pass7-contracts.md}
- Terraform environment: infra/terraform/environments/course/{main.tf, variables.tf, naming.tf, outputs.tf, course.example.tfvars, versions.tf}
- Terraform modules:
  - modules/neptune/{main.tf, variables.tf, outputs.tf}
  - modules/vectors/{main.tf, variables.tf}
  - modules/data-lake/{main.tf, variables.tf, outputs.tf}
  - modules/dynamodb/variables.tf
  - modules/observability/{main.tf, variables.tf, outputs.tf}
  - modules/emr/{main.tf, outputs.tf}
  - modules/identity/roles_ecs.tf
  - Grep only: workflow/main.tf, every `resource "` line under modules
- infra/terraform/README.md (all of it)
- Scripts:
  - scripts/lib/plan-classify.jq, scripts/plan.sh, scripts/cleanup.sh, scripts/run-bounded-pipeline.sh: read in full
  - scripts/deploy.sh: lines 225-274 plus Grep
- Application code and build:
  - modules/storage/.../s3/S3Layout.scala (full)
  - Grep in Loaders.scala, NeptuneLoader.scala, S3VectorsStore.scala, EmbeddingIdentityRegistry.scala, WorkBuilder.scala, AuditStage.scala, ResultStore.scala, ServiceComposition.scala, RuntimeConfig.scala
  - Grep in build.sbt

## First-round findings: status

| Id | Status | Evidence |
|---|---|---|
| S3-1 / C5-2 / (P8-02) | CLOSED | Neptune has its own switches: course/main.tf:128-130, course/variables.tf:274-308. The classifier refuses a delete while protection is on (plan-classify.jq:70, :75, :82; plan.sh:308-314). The approval token is matched to the cluster identifier, read from both the cluster and the instance (jq:58-62). The two-apply off procedure is in README:492-508 and course/variables.tf:277-282. |
| S3-2 (D4) | CLOSED, guard is procedural only | The comments are corrected (vectors/main.tf:33-45, vectors/variables.tf:97-104, course/variables.tf:180-187). Index and vector-bucket deletes are refused unless the token equals the bucket name being deleted (jq:60-63, :68-69). deploy.sh re-runs the classifier with the token from `.meta` (deploy.sh:238-239, :254-260). A human apply that bypasses the scripts is still possible; README:526-534 says so. |
| S3-3 (D5) | CLOSED | The `names` output gains name_suffix and environment (course/outputs.tf:12-13). The sticky checks are plan.sh:288-302 and cleanup.sh:295-303. Bucket sub-resources count as stateful (jq:41, `s3_bucket_[a-z_]+`), so a replacement is refused even without the sticky check. README:102-108. |
| S3-4 | CLOSED | README:561-565; cleanup.sh:233-236. |
| S3-5 | CLOSED; residual in new finding B-N2 | The snapshot name is `<id>-final-<window id>` (neptune/main.tf:85). The window id is required when needed (course/variables.tf:304-307), and the README is corrected (README:500-508). |
| S3-6 | CLOSED | `apply_immediately` is set on the cluster and the instance (neptune/main.tf:91, :117). `auto_minor_version_upgrade = false` (neptune/main.tf:121). |
| S3-7 (D5) | CLOSED (documented) | The state-backup procedure is in README:91-100. The reminder prints in deploy.sh:269 and cleanup.sh:344. |
| S3-8 | CLOSED | The step 1 UPDATE allow-list is cleanup.sh:313-316. The addresses match the real resources: data-lake/main.tf:25 `aws_s3_bucket.this`, vectors/main.tf:21, dynamodb/main.tf:49, neptune/main.tf:54 `[0]`, compute/main.tf:28 `aws_ecr_repository.services`. Creates and deletes are refused (cleanup.sh:310-311). |
| S3-9 | CLOSED | One list in jq:40-41, which now includes `cloudwatch_log_group` and `sqs_queue`. plan.sh:275, deploy.sh:254 and cleanup.sh:221 all use it. |
| S3-10 | CLOSED | README:572-574 now says "MODULE COPIES". |
| S3-11 | CLOSED | README:557-560; cleanup.sh:237-238. |
| C5-1 | CLOSED (documented and reminded; the design is unchanged by choice) | The true lifetime is stated in course/main.tf:8-12, course/variables.tf:445-449, emr/main.tf:127-130, README:182-186 and :366. The reminder prints on every exit after the cluster check (run-bounded-pipeline.sh:121-128, :132, :148, :346, :482, :487, :493). It is listed under largest risks (README:406-407). |
| C5-3 | PARTLY CLOSED | The busy-too-long alarm exists (observability/main.tf:169-185, `emr_max_busy_hours` default 5, validated 1-24). The README claim is corrected (README:216-224). Gap: `emr_busy_alarm_action_arns` and `alarm_action_arns` both default to `[]` (course/variables.tf:569, :583; observability/variables.tf:110-117), and no SNS topic exists in the configuration. So with defaults the "independent bound" pages nobody; it only changes state in the console. README:221-224 discloses this honestly. The fix needs a human choice of a topic (and a key-policy change if it is encrypted). Also see the UNVERIFIED IsIdle point in B-N3. |
| C5-4 | CLOSED | Ceilings lowered to 100 (dynamodb/variables.tf:62, :81; course/variables.tf:252, :261; tfvars:70-71). Recomputed: 100 × 3600 = 0.36 M per hour; writes 0.36 × 0.625 = 0.225, reads 0.36 × 0.125 = 0.045, total 0.27 per hour per table, × 9 = 2.43. This matches README:372 and :410-412. |
| C5-5 / P8-01 | CLOSED | Recomputed from README:385-393: 3.54 + 2.05 + 0.15 + 1.65 + 0.10 + 1.50 + 0.85 + 0.10 + 3.10 = 13.04, so "about USD 13.0" and "about USD 12.0 left" are correct. Row checks: 4.75 × 0.745 = 3.539; 2.75 × 0.745 = 2.049; 7.5 × 0.02 = 0.15; 4 × 0.40 = 1.60 plus the snapshot; 4 × 0.025 = 0.10. |
| C5-6 | CLOSED | README:225-229; course/variables.tf:379-382. |
| C5-7 | CLOSED | `runs/analytics/v1/_state/` was added (data-lake/variables.tf:89; the prefix passes the validation at :92). The script example uses `checkpoint=` under `scratch/` (run-bounded-pipeline.sh:52-55). |
| C5-8 | CLOSED | Rows were added for KMS requests, Neptune storage and I/O, the final snapshot, S3 Vectors, and post-November standing cost (README:354, :363, :368-369, :371). Standing total recomputed: 1.00 + 1.20 + 2.40 + under 0.10 + 0.12 + 0.30 ≈ 5.1 per month, and × 18/30 ≈ 3.06, matching README:363. The alarm count of 24 (2 + 1 + 3 + 18) matches the code (observability/main.tf:37-160). |
| C5-9 | CLOSED | The pipeline alarm now sums Failed, TimedOut and Aborted (observability/main.tf:126-160). The free tier is recorded (README:622-623). |
| C5-10 | CLOSED (recorded) | README:83-87, :624. |
| F1 | CLOSED; prefixes checked in the code | roles_ecs.tf:112-116. Checked against ServiceComposition.scala:134 (`auditBucket = ragBucket`), AuditStage.scala:147 (`query-audit/v1`), and ResultStore.scala:117-118 (`query-answer/v1`, `query-resolutions/v1`). |
| F2 | CLOSED; two ASSUMED buckets are stated | roles_ecs.tf:248-256. Checked against S3Layout.scala:137 (curated, which maps to the curated bucket at :41), :158 and :173 (graph, opencypher), :221 (graph, vector-index), :197 (semantic-context, which maps to the rag bucket at :43), WorkBuilder.scala:74, and EmbeddingIdentityRegistry.scala:94. `reports/v1/load/` and `logs/v1/` have no production caller: a Grep finds `loadReportKey` and `runLogKey` only in tests, at S3ObjectStoreSpec.scala:231-232 and AwsIntegrationSpec.scala:74. So the claim in report 13 holds. |
| F3 (spark-engineer) | Deferred; stated honestly | README:476-479 calls it "a blocker for the bounded run". Also listed at :649. |
| F4 (hadoop-engineer) | Deferred; stated honestly | emr/main.tf:24-28, README:211-215 and :645, run-bounded-pipeline.sh:59-61. The old "JobMain refuses to overwrite" claim is gone (Grep of README for `overwrite`: only line 214, which now states the limit). |
| F5 | CLOSED | run-bounded-pipeline.sh:376-379 and :401 use `target/modules/{hadoop,sparkAnalytics}`. This matches build.sbt:106, :217, :226, :234 and :248. |
| F6 | CLOSED | A Grep for `SCHOLARCHAIN_[A-Z]` under scripts/ finds no match. Only the `SCHOLARCHAIN STEP` and `RESULT` markers remain, with a space, not an underscore. |
| F7 (rag-engineer, storage-engineer; D9) | Deferred; assumption stated | README:520-524 and :649-650. The dimension statement is checked against S3VectorsStore.scala:280 (`found.dimension.contains(spec.dimension)`). |
| F8 (D8) | CLOSED for infrastructure; open for spark-engineer, stated | naming.tf:58, course/variables.tf:217-238, README:472-476. |
| F9 | CLOSED | A validation was added (course/variables.tf:230-237). The comment is corrected (naming.tf:11-15). |
| F10 | CLOSED | Expiry now covers `logs/emr/` only (data-lake/main.tf:250-265, data-lake/variables.tf:97-109). README:430. |
| D3, D4, D5, D8, D9 | Implemented as recorded | See the rows above. |

## NEW FINDINGS (introduced or exposed by the repair; ordered by severity)

**B-N1 | MINOR | Stale claim that EMR node volumes are encrypted by the environment root**
- File and line:
  - emr/main.tf:38-40 says "Node EBS volumes rely on EBS encryption by default, which the environment root turns on (environments/course/main.tf)".
  - course/main.tf:198-200 says "The cluster starts only after ... the EBS default encryption exist".
- Since D10, `manage_ebs_encryption_by_default` defaults to false (course/variables.tf:466). `aws_ebs_encryption_by_default.this` has `count = 0` (course/main.tf:157), and the `depends_on` at :200 points at an empty resource.
- Failing input: the default variables with `enable_emr_mapreduce = true` in an account where EBS default encryption is off.
- Impact: the module text says the node volumes are encrypted, but they are not. The README (:69-73, :230-232) and plan.sh:232-233 are correct. Only these two comments are wrong.
- Owner: infra-engineer.
- Required fix: reword both comments to say "only if the account setting is on (D10, not managed by default)".

**B-N2 | INFO | The window id makes the snapshot name configurable but does not enforce uniqueness**
- File and line: course/variables.tf:304-307 checks only that the value is non-null. neptune/main.tf:85 builds the name from it.
- Failing input: a second Neptune window that reuses the first window's `neptune_snapshot_window_id`, for example `20261115a`.
- Impact: the final-snapshot name collides at teardown, as in the original S3-5 (UNVERIFIED AWS behaviour: DBClusterSnapshotAlreadyExists). The off-procedure delete then fails part-way. README:40 and :297 tell the human to use a unique value, so this is procedural.
- Owner: infra-engineer.
- Fix: record it as a procedural residual. A cheap guard is for plan.sh to print the planned snapshot name next to the Neptune approval.

**B-N3 | INFO, UNVERIFIED | The busy-too-long alarm may never fire for the Hadoop phase as built**
- File and line: observability/main.tf:169-185 alarms on `IsIdle` Maximum < 1 for 5 hourly periods. F4 (emr/main.tf:24-28) says JobMain runs the MapReduce local runner in one JVM, so no YARN application runs.
- Failing input: a hung local-runner JobMain step.
- Impact: if EMR reports `IsIdle = 1` while only a non-YARN step runs (UNVERIFIED offline), the alarm never fires. If EMR's idle test also ignores the running step, auto-termination could even end the cluster mid-step (UNVERIFIED). Either way, the C5-3 bound depends on F4 being fixed or on the IsIdle semantics being checked.
- Owner: infra-engineer (record it). hadoop-engineer (F4).
- Fix: add this to the README C5-3 paragraph as an UNVERIFIED dependency.

**B-N4 | INFO | Code line citations in the F2 comment have drifted**
- File and line: roles_ecs.tf:225-246 cites Loaders.scala line 842 and line 354, NeptuneLoader.scala lines 307 and 332, and S3VectorsStore.scala line 345.
- The current code has:
  - `curatedTableKey` at Loaders.scala:831
  - `semanticTextKey` at Loaders.scala:608
  - `graphBulkLoadKey` and `graphBulkLoadManifestKey` at NeptuneLoader.scala:298 and :326
  - `vectorIndexSpecKey` at S3VectorsStore.scala:340, with the write at :347
- The prefixes themselves are correct, so the impact is limited to evidence quality.
- Owner: infra-engineer.
- Fix: correct the line numbers.

**B-N5 | INFO | The graph bucket for the vector index specification is an unlabeled assumption**
- File and line: roles_ecs.tf:234-236 and :252 grant `graph/v1/vector-index/*` in the graph bucket.
- S3VectorsStore takes `specBucket` as a constructor argument (S3VectorsStore.scala:72, :347). A Grep for `new S3VectorsStore` or `S3VectorsStore(` in main sources finds only the class definition at :68, so nothing wires the bucket yet. Only the key prefix (`S3Prefix.Graph.dir`) is fixed.
- Failing input: the Phase 13 composition passes the rag or curated bucket as `specBucket`.
- Impact: AccessDenied on `createIndex`.
- Owner: infra-engineer, to label it ASSUMED as was done for `embedding-text/` and `embedding-identity/v1/`. storage-engineer, who confirms it in Phase 13.

**B-N6 | INFO | The run-window alarm metrics are not counted in the cost table**
- File and line: observability/main.tf:169-221 adds 2 alarm metrics per enabled EMR cluster and 1 for Neptune. The README worst-case table (:383-394) does not count them.
- Impact: cents (prorated, about USD 0.10 per metric-month, UNVERIFIED). This is not a defect in the total.
- Owner: infra-engineer. Fix it only if cheap.

**B-N7 | INFO | The scripts point at a README section name that is not a heading**
- File and line: deploy.sh:269 and cleanup.sh:344 cite README "State backup". README:89 is headed "State: local, backup after every apply, sticky names". "State backup" is only a paragraph label at :96.
- Impact: a reader may not find the section quickly.
- Owner: infra-engineer.

## AREAS CHECKED WITH NO FINDING

**Variables and wiring**
- Every variable used in course/main.tf, naming.tf and outputs.tf is declared in course/variables.tf.
- The module inputs `deletion_protection`, `skip_final_snapshot`, `final_snapshot_window_id` (neptune/variables.tf:110-138), `emr_max_busy_hours` and `emr_busy_alarm_action_arns` (observability/variables.tf:94-117) exist.
- Required root variables with no default each have a source:
  - `name_suffix`, `budget_alert_emails`, `deployment_trusted_principal_arns`: tfvars:16, :19, :28, and checked by plan.sh:225-227 and cleanup.sh:176-178.
  - `services_image_tag`: set to HEAD by plan.sh:207-210, required by cleanup.sh:167.
- The cross-variable validation at course/variables.tf:305 needs Terraform 1.9 or later. The pin is `~> 1.17.0` (versions.tf:6).

**Outputs and classifier**
- Every output the scripts read exists:
  - `names.name_suffix` and `names.environment` (outputs.tf:12-13)
  - `data.cleanup_mode` (:50)
  - `data.buckets.*` (:51)
  - `identity.kms_key_arn` (:124)
  - `workflow.state_machine_arn` (:104)
  - `emr.<k>.enabled`, `cluster_id` and `capacity.primary.type` / `capacity.core.type` (outputs.tf:72-83; emr/outputs.tf:21-27)
  - `compute.task_definition_arn` (:92)
- The classifier's `--arg` inputs are all supplied by every caller: plan.sh:275-276, cleanup.sh:221, deploy.sh:254-255.

**Routine changes are not refused**
- Turning EMR off deletes `aws_emr_cluster`, the EMR security groups and the interface endpoint. None of these is stateful.
- Turning Neptune off deletes the subnet group and the parameter groups, which are not stateful. The cluster and instance are covered by the token.
- Task-definition revisions are not stateful.

**Prices and arithmetic**
- `emr_max_busy_hours` comment: 5 × 0.745 = 3.7 (observability/variables.tf:100-101) is correct.
- DynamoDB timing: 10^5 items at 100 WRU/s is 1000 s, about 17 minutes. Correct.

**S3**
- The jar upload names the environment key by full ARN (run-bounded-pipeline.sh:404), so the new `DenyKmsUploadsWithoutKeyId` statement (data-lake/main.tf:164-184) does not refuse the script's own upload.
- Lifecycle: noncurrent expiry, multipart abort and delete-marker cleanup are unchanged on every bucket. Raw, graph, rag, reports and `logs/v1` have no current-version expiry (data-lake/main.tf:198-265).

## UNVERIFIED POINTS (offline, no AWS access)

- Whether the provider and AWS accept a `final_snapshot_identifier` update in place, and whether Terraform's delete uses the identifier stored in state from the last apply. This is the basis of off-procedure step 2.
- Whether AWS refuses a duplicate final-snapshot name (B-N2), and whether Neptune defers a DeletionProtection change without `apply_immediately`.
- EMR `IsIdle` and auto-termination semantics for a step that runs no YARN application (B-N3). Whether a Step Functions timeout cancels the EMR step (C5-3).
- S3 Vectors attribute names in the plan JSON (`vector_bucket_name` in `change.before` for the bucket and the index), which the token match relies on (jq:60-61). The orchestrator's synthetic jq tests are agent-reported only.
- Whether `force_destroy` on `aws_s3vectors_vector_bucket` is an in-place update. If it forced a replacement, cleanup step 1 would refuse it, which fails closed.
- Every price in the README, and the DynamoDB on-demand maximum-throughput lower bound.
- No plan exists (decision 2), so no replacement or destroy line was observed.

ASSUMPTIONS: The repair report's claims were checked only against the code lines cited above. Everything else in this report is OBSERVED in those lines, except the items marked UNVERIFIED.
RISKS: C5-3 and B-N3 together mean a hung Hadoop step may have no working automatic signal under the default variables. The worst-case total of about USD 13.0 holds only if Step Functions timeouts cancel the step, and README:379-381 says so.

FINDINGS: B-N1 minor; B-N2 to B-N7 info (details above). Owner of all: infra-engineer, with B-N3 shared with hadoop-engineer and B-N5 with storage-engineer.

VERDICT: APPROVE. In the code-reviewer contract terms this is APPROVE WITH FINDINGS. No critical or major finding is open in Theme B. B-N1 should be fixed with the next infra-engineer edit. C5-3's missing default alarm target needs a human choice of an SNS topic, or the human records it as an accepted residual.

MANUAL ACTION REQUIRED: The human decides whether to provide an SNS topic for `emr_busy_alarm_action_arns`, or to accept a console-only busy alarm (C5-3). Before enabling EMR, the human confirms the IsIdle behaviour (B-N3).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The orchestrator merges this with Themes A and C. Route B-N1 and the info items to infra-engineer. F3, F4, F7 and F8 stay with their owners.
