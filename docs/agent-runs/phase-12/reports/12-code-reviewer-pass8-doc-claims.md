# Report 12: code-reviewer, pass 8 (documentation claims not supported by the code)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 8 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 12 step b, PASS 8 (documentation claims not supported by the code), brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md, base d2a5f8c
PASS: 8, documentation claims not supported by the code
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. The reviewer has no Bash. I used only Read, Grep and Glob, and no hook blocked any call.
TEST RESULTS: none pasted. No Scala change. Terraform has no tests.
VALIDATION RESULTS (quoted from command-output.md, observed by the orchestrator): a1, a2 and a3 each show "FMT_EXIT=0" and "Success! The configuration is valid. VALIDATE_EXIT=0". a4 shows `bash -n` and `shellcheck` "EXIT=0" for all six scripts. For tfsec, only log lines 37 and 309-311 were observed: the whole-tree scan "scan failed ... Blocks of type "check" are not expected here", and the modules-only scan "216 passed, 46 potential problem(s) detected. EXIT=1", not triaged.

FILES READ
- infra/terraform/README.md
- environments/course/{main,naming,variables,outputs,versions,backend,providers}.tf and course.example.tfvars
- every main/variables/outputs file of the modules foundation, network, identity (main, kms, secrets, roles_ecs, roles_emr, roles_workflow, roles_deploy, variables), data-lake, dynamodb, neptune, vectors, emr, compute, workflow and observability
- all six scripts, read in full
- reports 01 to 04, STATE.md, carried-constraints.md, command-output.md, the prompt.md headings, .gitignore
- cross-checked citations: build.sbt (lines 1-30 and 560-575), project/dependency-ledger.properties, packaging/Dockerfile, docs/hadoop-jobs.md (285-304), docs/entity-resolution.md (283-294), docs/spark-jobs.md (130-144), the docs/services.md headings and lines 373-378, ScholarChainConfig.scala (keys and envName), VectorMetadataCodec.scala (35-69), S3VectorsStore.scala (grep), Loaders.scala (55-66), AnalyticsMain.scala (grep), AnalyticsConfig.scala (grep), StableIds.scala (grep)

FINDINGS (ordered by severity)

P8-01 MAJOR. The README "worst case" cost is not the worst case the code allows.
- Where: infra/terraform/README.md:245-258 and 264-265.
- The claim: "each step at its timeout", with "2 h of steps" per cluster, a total of about USD 10.3, and "EMR is bounded by ... the step and execution timeouts".
- What the code does:
  - One execution is capped at 14400 s (workflow/main.tf:112; workflow/variables.tf:57-62).
  - The default is 12 stages at 7200 s each (workflow/variables.tf:43-49, 70-75).
  - Hadoop and Spark run as two separate executions (workflow/main.tf:19-22; run-bounded-pipeline.sh:45, 52, 74), each with its own 14400 s limit.
- Failing input: a hadoop-phase execution with 2 or more stages that each run near 7200 s.
- Recomputed with the table's own prices:
  - The mapreduce cluster runs 4 h of steps plus 0.5 h idle, so 4.5 h × about USD 0.745/h ≈ USD 3.35, not 1.86.
  - The endpoint runs 7 h, so USD 0.14, not 0.10.
  - The total becomes about USD 11.8, not 10.3.
- UNVERIFIED: whether a Step Functions task or execution timeout cancels the running EMR step. The step uses `ActionOnFailure = "CONTINUE"` (workflow/main.tf:189). If the step is not cancelled, it keeps the cluster busy after the timeout, and "bounded by the step and execution timeouts" does not hold.
- Impact: the number that STATE.md:89 already carries into the final report understates spend against a USD 25 cap.
- Owner: infra-engineer.
- Required fix: recompute the worst case per execution and per cluster from the actual bounds, label the step-cancel behaviour UNVERIFIED, or stop calling the figure a "worst case".

P8-02 MAJOR. Neptune is documented as "removed afterwards", but the code gives no way to remove it without lifting every data-store safeguard.
- The claims:
  - modules/neptune/variables.tf:4-6: "created only for a short load-and-query window and removed afterwards".
  - environments/course/variables.tf:226-227.
  - README.md:262-263 and 318-325.
- What the code does:
  - environments/course/main.tf:113 sets `deletion_protection = !var.cleanup_mode`.
  - neptune/variables.tf:112 says "a destroy fails until an apply turns it off".
  - The only switch that turns it off is cleanup_mode. The same switch also sets S3 `force_destroy` (main.tf:85), turns off DynamoDB deletion protection (:94), sets vector `force_destroy` (:126) and ECR `force_delete` (:247).
  - The final snapshot name is fixed at "<id>-final" (neptune/main.tf:81).
- Failing input: after a load window, the human sets `enable_neptune=false` with `cleanup_mode=false`. The plan destroys a cluster that still has deletion protection on, and the apply fails (UNVERIFIED AWS behaviour; it is the code's stated intent). A second enable-and-disable cycle also collides on the snapshot name.
- Impact: the operator either leaves Neptune billing at about USD 3.84 per day, which is the README's own "largest risk", or removes the protection of every data store to stop it.
- Owner: infra-engineer, with a human decision.
- Required fix: document a supported disable path, or give Neptune its own protection switch and a unique final-snapshot name.

P8-03 MINOR. The EMR interface endpoint is said to cost money only while a cluster exists. In the code it exists while the enable variable is true.
- The claims: README.md:96-97 ("only during a run window"), 121-123 ("a forgotten cluster costs at most its run plus 30 minutes"), 240 ("while a cluster exists"), and environments/course/variables.tf:365-366.
- What the code does:
  - The endpoint is tied to `enable_emr_*` (main.tf:9-10, 31), not to the cluster's lifetime.
  - README.md:122-123 and emr/main.tf:112-115 themselves say the cluster terminates itself while the variable stays true.
- Failing input: the cluster idles out and the human re-applies 48 h later. The endpoint bills 48 h × USD 0.02 = about USD 0.96, and the next plan recreates the cluster.
- Owner: infra-engineer.
- Required fix: correct the wording, and add the endpoint hours to the cost table.

P8-04 MINOR. "Every outcome is sent to the queue" and "recorded as failed" are not true for a timed-out execution.
- The claims:
  - workflow/main.tf:24-27: "Every outcome, success or failure, is sent to the run-events queue".
  - workflow/variables.tf:61: "A longer run is stopped and recorded as failed".
  - observability/main.tf:123: the alarm description "failed, timed out or was aborted".
  - README.md:183-186.
- What the code does:
  - The execution-level `TimeoutSeconds` (workflow/main.tf:112) ends the execution as timed out. The Catch blocks (:103-107) do not catch it (UNVERIFIED AWS semantics), so RecordFailure never runs.
  - The alarm watches only `ExecutionsFailed` (observability/main.tf:125). The dashboard plots `ExecutionsTimedOut` separately (:222), so the code itself treats the two as different metrics.
  - RecordSuccess and RecordFailure (:232-261) have no Catch, so a failed send also leaves no record.
- Failing input: a hadoop execution that reaches 14400 s. Its status is TIMED_OUT, no queue record is written, and the pipeline-failed alarm stays OK.
- Impact: the scenario that costs the most is the one that is neither recorded nor alarmed.
- Owner: infra-engineer.
- Required fix: add alarms on timed-out and aborted executions, or correct the text.

P8-05 MINOR. Stale "two secret records".
- The claims: README.md:14 ("two API-key secret records"), identity/main.tf:1-2, identity/secrets.tf:1.
- What the code does: secrets.tf:19-37 defines three records. README.md:41-42 and 229 also say three.
- Owner: infra-engineer.

P8-06 MINOR. README.md:333-334 says the matching metadata keys mean "the adapter finds the indexes unchanged".
- What the code does: the adapter also compares the dimension (S3VectorsStore.scala:280 `found.dimension.contains(spec.dimension)`). The Phase 7 manifest and Spark use 1024, while the indexes default to 256 (vectors/variables.tf:27-36; report 02 RISK 3).
- Failing input: a 1024 specification against the 256 index. The adapter reports a mismatch.
- Owner: infra-engineer, which must state the condition. The dimension itself belongs to rag-engineer and storage-engineer.

P8-07 MINOR. plan.sh warns that deploy.sh will refuse a plan that deploy.sh actually accepts.
- The claim: scripts/plan.sh:238 says "deploy.sh refuses such a plan" for every STATEFUL-DESTROY-OR-REPLACE line.
- What the code does: the stateful regex in plan.sh:215 includes `cloudwatch_log_group`, but the one in deploy.sh:218 does not.
- Failing input: a plan that replaces `module.compute.aws_cloudwatch_log_group.services`. plan.sh prints the warning, and deploy.sh passes `stateful_deletes=0` (deploy.sh:228).
- Owner: infra-engineer.
- Required fix: align the two regexes, or correct the warning.

P8-08 MINOR. The exit-code contracts in all six script headers are false.
- The claims: plan.sh:37-38, deploy.sh:51-52, rollback.sh:32-33, smoke-test.sh:34-35, run-bounded-pipeline.sh:65-66 and cleanup.sh:48-49 all say "1 unexpected command failure".
- What the code does: `sc_on_err` exits with the failing command's own code (`exit "$rc"`, for example plan.sh:65-71; the same in every script).
- Failing input: aws exits 2 or 254, jq exits 5, git exits 128. The script then exits 2, 5 or 128. An exit 2 looks like "refused", and in smoke-test.sh an exit 5 looks like "checks failed".
- Owner: infra-engineer.
- Required fix: make `sc_on_err` exit 1, or document that it passes the code through.

P8-09 MINOR. The account-ID mask can corrupt the printed approval tokens.
- The claims: plan.sh:19-20 says "The only change to the printed text is that standalone 12-digit numbers (account IDs in ARNs) are shown as <account>". Report 04 RISK 5 also misses this case.
- What the code does: the regex (plan.sh:79, and the same in every script) treats hex letters as non-digits. A sha256 or Git SHA that contains a run of exactly 12 decimal digits is therefore masked in these printed lines:
  - the "plan sha256:" line and the printed deploy.sh command (plan.sh:256, 259)
  - cleanup.sh:277
  - deploy.sh:203, 211 and 237
- Likelihood, my own arithmetic and not observed: about 2.6% per sha256 and about 1.5% per Git SHA.
- The `.meta` files are written by redirection and are not affected.
- run-bounded-pipeline.sh:192-197 regenerates generated run IDs for exactly this reason, but it does not protect SHAs or a user-supplied `--run-id`.
- Impact: the guard fails closed (deploy.sh refuses), but the human gets a confusing refusal.
- Owner: infra-engineer.

P8-10 MINOR. cleanup.sh overstates what it lists and what it checks.
- cleanup.sh:185 says the state list holds resources "all of which step 2 deletes". `terraform state list` also prints data sources, for example network/main.tf:16 and :25 and identity/main.tf:13-14, and a destroy does not delete those (UNVERIFIED CLI output).
- cleanup.sh:19-21 says step 1 "may only UPDATE (it lifts ... safeguards)", and README.md:348-349 says the plan "must show only those attribute changes". The check at cleanup.sh:252-254 refuses only creates and deletes, so any update, for example to IAM or a security group, passes.
- cleanup.sh:283 says "the KMS key last". Terraform orders the key only after the resources that depend on it.
- Owner: infra-engineer.

P8-11 MINOR. Network comments contradict the code.
- network/main.tf:4-5 says the public tier has "outbound TCP 443 only", but :286-293 adds outbound 8182 to the Neptune group.
- network/main.tf:12 says the endpoints "are attached to every route table", but the DynamoDB endpoint is not on the data table (:227).
- carried-constraints.md:31 records "outbound HTTPS only", while the code adds 8182 to the Neptune group. README.md:68-69 is correct. The human should note the difference from the decision text.
- Owner: infra-engineer.

P8-12 MINOR. kms.tf:16-20 says "Who can actually use the key is decided by the IAM role policies of this module".
- What the code does: the root-delegation statement (kms.tf:9-23) lets any principal in the account whose own identity policy grants kms actions use the key, for example the human's administrator.
- The claim is overstated. Owner: infra-engineer.

P8-13 MINOR. The states role describes things the system never does.
- The claim: roles_workflow.tf:147 "create and operate tagged EMR clusters, run loader tasks", backed by the statements at :38-49 and :81-109.
- What the code does:
  - The only state machine uses `addStep.sync` and `sqs:sendMessage` (workflow/main.tf:100-101).
  - Terraform creates the clusters (emr/main.tf:63).
  - No loader task definition exists. compute/main.tf creates only the services family.
- These grants and the description are unused. Pass 1 should weigh least privilege.
- Owner: infra-engineer.

P8-14 INFO. README.md:28 says the lock file is "(committed)".
- What the repository shows: git status reports `?? infra/` (command-output.md:32 and 85; this session's start snapshot).
- The claim is true only after the phase commit.

P8-15 INFO. README.md:148-149 says "at most one task during a deployment".
- What the code does: `deployment_maximum_percent = 100` (compute/main.tf:194), and desired_count may be 2 (compute/variables.tf:117-120). Report 03's "at most 100%" is the accurate wording.

P8-16 INFO. README.md:39 and course.example.tfvars:28 say the example shows "every bounded default".
- These are omitted: budget_limit_usd, budget_alert_thresholds_usd, neptune_backup_retention_days, emr_interface_endpoint_services, manage_ebs_encryption_by_default, vector_sse_type, vector_distance_metric, dynamodb_pitr_tables, bucket_versioning, kms_deletion_window_days, secret_recovery_window_days, deployment_trusted_principal_arns and alarm_action_arns.

P8-17 INFO. Small arithmetic and wording drift.
- README.md:237: the standing rows sum to about USD 4.82-4.92 per month.
- "USD 2.4 to end of November" assumes about 15 days. From 2026-11-12 it is about 18 days, or about USD 2.9.
- emr/variables.tf:113-114 says about USD 0.005 per hour per node for 64 GiB gp3. At the stated USD 0.08 per GB-month it is about USD 0.007.
- outputs.tf:91 `reachable = false` is a hard-coded literal. It is true as built, but it will not change when Phase 13 fixes the bind.
- network/main.tf:174-182: the AwsOwnedReadOnly statement's `"*"` principal has no inline reason. It is covered only by the block comment at :146-150.

AREAS CHECKED WITH NO FINDING (each claim matched the files)
- Versions: Terraform `~> 1.17.0`, provider `= 6.73.0`.
- Region default us-east-2 and validation.
- Budget: ANNUALLY from 2026-11-01, alerts at 10, 15 and 20, plus a FORECASTED 100%.
- No 12-digit token anywhere under infra (grep). `amazonaws` appears only in service principals, ViaService hosts, endpoint service names, comments and validation.
- The `"*"` audit in report 02 (only Deny statements in data-lake and vectors) and in report 03 (none in the a3 modules).
- Network:
  - `map_public_ip_on_launch=false` everywhere
  - the default security group is locked
  - endpoint route-table placement matches report 01
  - security-group chaining as README.md:68-69, 97-98
- DynamoDB:
  - keys, TTL tables, PITR on the three audit tables, on-demand ceilings
  - USD 0.45 per hour for reads and USD 2.25 per hour for writes per table, recomputed
  - DynamoDB worst-case loads of USD 1.50, recomputed
- Vectors: the nine non-filterable keys equal VectorMetadataCodec:57-67, and the five index names match.
- Data lake: lifecycle prefixes and days, TLS and KMS deny statements, versioning.
- EMR:
  - release labels match ledger lines 24-26 and build.sbt 12-17
  - capacity validation at most 4
  - auto-termination 1800 s, no Spot
  - the per-cluster rate of about USD 0.72 per hour, or 0.75 with gp3
- Compute: immutable ECR tags, scan on push, keep 10 images, untagged images expire after 1 day, FARGATE only, Container Insights off, ARM64, 512 and 1024, desired 0, circuit breaker, `ignore_changes`, secrets by ARN only.
- The SCHOLARCHAIN_* names agree with `ScholarChainConfig.envName`.
- Citations checked: services 4.4, 7, 9, 13, 14 and 17.1, and `Main` exit 2 (services.md:376-378); Dockerfile lines 15 and 18; build.sbt 574; hadoop-jobs.md 294 and 297; entity-resolution.md 290; spark-jobs.md 138; AnalyticsConfig.scala 138; Loaders.scala 59-64; the AnalyticsMain grep found no LoadNames; StableIds RunShape.
- Workflow: input check, 12-stage bound, MaxConcurrency 1, ERROR-level logs without execution data, SQS 3 receives and 14 days with SSE-SQS, no EventBridge rule.
- Observability: thresholds, notBreaching, the 22 alarm metrics, the dashboard text widget.
- Scripts, against the claims in report 04:
  - strict mode and ERR traps
  - no `read` or `select` builtin (grep matched only comments)
  - `-input=false`, `sbt --batch`, `--password-stdin`
  - clean tree in five scripts
  - SHA tag guards
  - approval-token checks
  - the deploy, rollback and smoke revision verification
  - smoke checks are only describe and list calls, the HTTP check is always SKIP, exit 5
  - pipeline bounds: sample size 1..100000, timeout at most 14400, poll at least 10 s, baseline core count, no TASK group, S3 URI scope, run-id grammar
  - provenance record fields
  - no `get-secret-value`
  - no script runs terraform apply or destroy. They only print the command, which is already disclosed in report 04 RISK 2 and left for the human.
- "validate passes": supported by the orchestrator's own output for a1 to a3. a4 made no .tf change (agent-reported).

UNVERIFIED POINTS (not assertable offline)
- Whether a Step Functions task or execution timeout cancels a running EMR step, and whether the execution timeout can be caught (P8-01, P8-04).
- Neptune DeleteDBCluster with deletion protection on, and the snapshot-name collision (P8-02).
- Whether `terraform state list` prints data sources (P8-10).
- Whether Neptune bulk-loader S3 traffic is subject to the cluster security group's egress. The neptune group has no egress rule (network/main.tf:262-267), while neptune/main.tf:9-11 says the loader reads through the S3 gateway endpoint. Route to pass 2.
- Every price; ExecutionsTimedOut as a separate metric; the S3 Vectors indexing principal; release-label validity; the EBS-default-encryption destroy behaviour; the native S3 lock in Terraform 1.10 or later.
- Report 03's tfsec triage ("No SQS, Step Functions, ECR, log-group or EMR finding was raised", findings #1-46): the orchestrator observed only lines 37 and 309-311 and did not triage the rest. The final report must not present that triage as observed.
- The ARM64 default rests on the human's machine. build.sbt sets no `--platform` (grep). deploy.sh:274-278 checks the architecture at run time.

ASSUMPTIONS: AWS service semantics were not observed and are labelled UNVERIFIED above. The probabilities in P8-09 are my own arithmetic, not observations.

RISKS: as reported, the final report would carry an understated worst-case cost (P8-01) and a Neptune "off after the window" story that the code does not support (P8-02).

VERDICT: REQUEST_CHANGES. Findings P8-01 and P8-02 are major. In section 13 terms the verdict is REJECT, until infra-engineer corrects the cost table and the Neptune disable path, or the human accepts them as documented limits. The minor findings can go into the same repair round.

MANUAL ACTION REQUIRED: the human decides on Neptune protection versus cleanup_mode coupling (P8-02), and on the printed "apply" text in scripts (already raised in report 04 RISK 2).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook block occurred in this pass.
NEXT GATE: the orchestrator routes P8-01 to P8-13 to infra-engineer for repair round 1 (step d), then reruns fmt and validate, then a fresh code-reviewer re-review.
