# Report 09: code-reviewer, pass 5 (cost)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 5 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 12 step b, review PASS 5 (cost), brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md. Base commit d2a5f8c.
PASS: 5, Cost
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (I have no Bash). No hook blocked any of my Read, Grep or Glob calls.
TEST RESULTS: none were pasted, and none apply. This pass is a read-only cost review of Terraform and scripts.
VALIDATION RESULTS: none were pasted in this work order. STATE.md records that the orchestrator saw fmt and validate exit 0 for steps a1 to a3, and bash -n and shellcheck exit 0 for a4. I did not observe those runs.

FILES READ (all paths under /Users/roserobot456/Projects/scholar_chain/)
- docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md
- docs/agent-runs/phase-12/STATE.md
- docs/agent-runs/phase-12/carried-constraints.md
- docs/agent-runs/phase-12/prompt.md (cost lines only, by Grep)
- infra/terraform/README.md (all of it)
- infra/terraform/modules/foundation/main.tf and variables.tf
- infra/terraform/modules/network/main.tf and variables.tf
- infra/terraform/modules/emr/main.tf and variables.tf
- infra/terraform/modules/neptune/main.tf and variables.tf
- infra/terraform/modules/dynamodb/main.tf and variables.tf
- infra/terraform/modules/observability/main.tf and variables.tf
- infra/terraform/modules/compute/main.tf and variables.tf
- infra/terraform/modules/workflow/main.tf and variables.tf
- infra/terraform/modules/data-lake/main.tf and variables.tf
- infra/terraform/modules/vectors/main.tf
- infra/terraform/modules/identity/secrets.tf
- infra/terraform/environments/course/main.tf, variables.tf and course.example.tfvars
- scripts/run-bounded-pipeline.sh (all of it)
- scripts/plan.sh lines 200-262
- A Grep of every `resource "` line under infra/terraform, to find every billable resource type. There is no aws_nat_gateway and no aws_eip.

FINDINGS (ordered by severity)

C5-1. Major. The EMR interface endpoint keeps billing after the cluster terminates itself, and the README says it does not.
- File and line: environments/course/main.tf:9-10 and :31. network/main.tf:374-385. README.md:90-92, :240, :252.
- OBSERVED: the endpoint list depends only on `var.enable_emr_mapreduce || var.enable_emr_spark`. It does not depend on whether a cluster is alive. Auto-termination ends the cluster but does not change the variable, so the endpoint stays.
- Failing input: the human enables `enable_emr_mapreduce`, the run ends, the cluster idles out after 1800 s, and the human forgets to set the variable back to false and apply.
- Impact: `com.amazonaws.us-east-2.elasticmapreduce` keeps running in 2 AZs. At the README's own price of USD 0.02 per hour, that is USD 0.48 per day and about USD 14.6 per month, roughly 60% of the ceiling. The README says "USD 0.02 / hour while a cluster exists" (line 240) and "exists only while a cluster is enabled" (line 91). The first claim is false as built. The "largest risks" paragraph (lines 261-265) does not name this risk.
- Owner: infra-engineer.
- Required fix: state the real lifetime in the README and the cost table, and add this to the largest risks. Add a reminder to set the enable variables back to false in run-bounded-pipeline.sh on the SUCCEEDED and failed paths, not only on the timeout path at line 395. Alternatively, choose a design where the endpoint does not outlive the cluster.

C5-2. Major. Turning Neptune off does not work without cleanup_mode, so a finished Neptune window keeps billing.
- File and line: environments/course/main.tf:113-114 (`deletion_protection = !var.cleanup_mode`, `skip_final_snapshot = var.cleanup_mode`). neptune/main.tf:79-81. README.md:318-322, :344-350.
- OBSERVED: with the default cleanup_mode=false, the cluster has deletion protection on and a fixed final snapshot name, `"${var.cluster_identifier}-final"`.
- Failing input: after a load-and-query window, the human sets `enable_neptune=false` and applies, as README:318 and variables.tf:226-227 tell them to.
- Impact, UNVERIFIED AWS behavior: deletion protection is expected to make DeleteDBCluster fail. The cluster then stays at its minimum capacity of about USD 0.16 per hour, USD 3.84 per day (README price, UNVERIFIED). The only switch that clears the protection is cleanup_mode, and it also removes the safeguards on every bucket, table, vector bucket and the ECR repository. That is a much wider change than ending one window. A second window has a further problem: the destroy would try to create a snapshot whose name already exists from the first window (UNVERIFIED that AWS refuses it). The snapshot storage left after deletion is also not in the cost table. Note that prompt.md line 90 recommended "deletion protection off only in the ephemeral environment". The code turns it on in the ephemeral environment.
- Owner: infra-engineer.
- Required fix: give Neptune its own off path, for example its own protection and snapshot variables, or protection off in the course environment. Make the final snapshot name unique per window. Document the off procedure in the README and add the snapshot storage to the cost table.

C5-3. Major. Nothing hard-limits how long an EMR cluster lives, and the README's "bounded" claim depends on unverified Step Functions behavior.
- File and line: emr/main.tf:75-82. workflow/main.tf:184 and :215 (Task `TimeoutSeconds`), :112. README.md:121-122, :264-265 ("EMR is bounded by its idle timeout, the step and execution timeouts"). emr/variables.tf:127-128 ("submit the next stage by hand").
- OBSERVED: auto-termination fires only when the cluster is idle. No cluster has a maximum lifetime. The 2-hour and 4-hour timeouts belong to the Step Functions states, not to the EMR steps.
- Failing input: a Hadoop or Spark step hangs and never finishes. Two cases: (a) it was submitted by hand, which the emr/variables.tf comment suggests; (b) Step Functions does not cancel the EMR step when a Task or the execution times out (UNVERIFIED either way).
- Impact: the cluster is never idle, so it never auto-terminates. It bills about USD 0.75 per hour, about USD 18 per day. The remaining headroom of about USD 14.7 is gone in about 20 hours. The only alarm is `AppsFailed`, which does not fire for a hang, and no alarm has an action by default.
- Owner: infra-engineer.
- Required fix: verify, and record as UNVERIFIED until verified, whether an addStep.sync timeout cancels the step. Add an independent bound, such as a documented maximum-lifetime check, an alarm on `IsIdle`/`AppsRunning` duration with an action, or a step-level timeout in the step arguments. Correct the README claim.

C5-4. Major. The DynamoDB "bounded runaway" ceiling does not bound cost against USD 25, and the README understates it.
- File and line: dynamodb/variables.tf:51-81. environments/course/variables.tf:207-219. README.md:243.
- OBSERVED: each of the 9 tables allows 1000 RRU/s and 1000 WRU/s.
- Recomputed from the module's own prices (UNVERIFIED): writes are 3.6 million WRU per hour × USD 0.625 per million = USD 2.25 per hour. Reads are 3.6 million RRU per hour × USD 0.125 per million = USD 0.45 per hour. So one table at its ceiling costs USD 2.70 per hour, not the "USD 2.25 / hour per table" in README:243, which counts writes only. All 9 tables at their ceilings cost USD 24.30 per hour.
- Failing input: a loader retry loop writing to one table at about 999 WRU/s, just under the throttle point.
- Impact: no throttle event fires, so the throttle alarms stay OK, and alarms have no actions anyway (observability/variables.tf:61-68). Budgets data lags by hours. One table spends the remaining USD 14.7 in about 6.5 hours. The variable comment itself says the bounded load of about 10^5 items "takes minutes" at 1000 WRU/s, so the ceiling is about 10 times larger than the stated need.
- Owner: infra-engineer.
- Required fix: lower the default ceilings. For example, about 100 WRU/s loads 10^5 items in about 17 minutes, and the RU ceilings can be per table. Correct the README row to include reads. State the 9-table worst case in the "largest risks" paragraph.

C5-5. Minor. The worst-case run table is inconsistent with its own assumption and with the two-execution design.
- File and line: README.md:245-258. workflow/main.tf:19-22 ("the usual order is two executions"). run-bounded-pipeline.sh:45, :24-27.
- OBSERVED: each execution, `--phase hadoop` and `--phase spark`, has its own 14400 s timeout. The Hadoop execution can run up to 12 stages of up to 2 hours each, so it is limited only by its 4-hour execution timeout. The table caps the mapreduce cluster at "2 h of steps", which does not match the stated assumption of "each step at its timeout".
- Recomputed with the README's own unit prices (all UNVERIFIED):
  - mapreduce: 4 h + 0.5 h idle = 4.5 h × 0.745 = USD 3.35
  - spark: 2.5 h = USD 1.86
  - endpoint: at least 7 h × 0.02 = USD 0.14
  - other rows unchanged: Neptune 1.60, Fargate 0.10, DynamoDB 1.50, S3/KMS 0.85, standing 2.40
  - total: about USD 11.8 instead of 10.3, leaving about USD 13.2 instead of 14.7. Cluster provisioning time is not counted either.
- I re-added the published rows: 1.86+1.86+0.10+1.60+0.10+1.50+0.85+2.40 = 10.27. That sum is correct, and 25 − 10.3 = 14.7 is correct. The error is in the hour assumptions, not the addition.
- Owner: infra-engineer.
- Required fix: recompute the table for two executions and add cluster start-up time.

C5-6. Minor. Any later apply recreates an EMR cluster that has terminated itself, unless its enable variable was set back to false.
- File and line: emr/main.tf:112-115 (the comment states this). README.md:124-125 tells the human to enable the spark cluster only after the Hadoop stages finished.
- Failing input: the human applies `enable_emr_spark=true` but leaves `enable_emr_mapreduce=true`, after the mapreduce cluster has idled out.
- Impact: a new mapreduce cluster is created and idles for 30 minutes plus provisioning time, about USD 0.4 or more each time (UNVERIFIED). This cost is not in the README cost section.
- Owner: infra-engineer.
- Required fix: in the README EMR procedure, say that the mapreduce variable must be false in the same apply that enables spark. plan.sh already flags `aws_emr_cluster` as HIGH-COST (plan.sh:217), which helps.

C5-7. Minor. Spark checkpoints under the script's own example output root are not expired, so the Phase 11 finding B7 can return.
- File and line: run-bounded-pipeline.sh:33 (example `root=s3://@CURATED@/runs`). data-lake/variables.tf:77-87 (prefixes `scratch/` and `analytics/v1/_state/` only). README.md:286-289.
- Failing input: a Spark run whose output root is `s3://<curated>/runs`, without an explicit `checkpoint=` argument.
- Impact: checkpoints land under `runs/analytics/v1/_state/...`, which no lifecycle rule matches. They stay forever and are versioned. The storage cost is small at this scale (ASSUMED).
- Owner: infra-engineer. spark-engineer may also be needed for the real stage arguments.
- Required fix: align the example root with a scratch prefix that has a lifecycle rule, or add `runs/analytics/v1/_state/` to the prefixes.

C5-8. Minor. The cost table leaves out some billable items.
- File and line: README.md:226-243.
- OBSERVED as missing:
  - S3 Vectors storage, PUT and query charges. Up to 10,000 vectors × 256 × 4 B is about 10 MB, so this is likely cents (ASSUMED), but the table should say USD 0 or near 0 with the usage.
  - Neptune storage and I/O, and the final-snapshot storage from C5-2.
  - KMS requests from S3 Vectors with SSE-KMS and from the DynamoDB CMK.
  - Standing cost after November. The 30-day log retention is justified by grading (variables.tf:450-452), which means the environment may live into December at about USD 4.8 per month.
- carried-constraints.md section 1 requires every item, including free ones, to be reported with its usage.
- Owner: infra-engineer.

C5-9. Info. The alarm metric count is correct but the price may be overstated, and no alarm pages anyone.
- File and line: observability/main.tf:36-171.
- OBSERVED: 22 metrics (ECS 2, DLQ 1, pipeline 1, 2 metric-math alarms × 9 metrics, where the expression is not billed), plus 1 per enabled EMR cluster and 1 for Neptune. So README:230 has the right count.
- UNVERIFIED: the CloudWatch free tier of 10 alarm metrics would lower USD 2.20 to about USD 1.20. That is a conservative overestimate, not a defect.
- `pipeline_failed` uses `ExecutionsFailed` only (line 125). An execution-level timeout is counted in `ExecutionsTimedOut`, and that is exactly the costly case. The description at line 122 says "failed, timed out or aborted".
- With `alarm_action_arns = []`, no alarm notifies anyone. Budgets e-mails are the only paging path, and they lag.
- Owner: infra-engineer.

C5-10. Info. Budget notes, all UNVERIFIED AWS behavior.
- File and line: foundation/main.tf:37-56, foundation/variables.tf:47-49.
- OBSERVED: the 10, 15 and 20 ACTUAL alerts plus a FORECASTED alert at 100% match carried-constraints.md section 1.
- UNVERIFIED:
  - On an ANNUALLY budget, a standing USD 4.8 per month projects past USD 25 within the year, so the forecast alert may fire early and train the human to ignore alerts.
  - The validation allows any number of thresholds, while AWS limits notifications per budget (5 as remembered, UNVERIFIED). The forecast alert uses one of them.
  - The AWS budget sees only AWS. When it reaches USD 20, the combined total with Anthropic and Voyage may already be above 25. README:46-49 says this, but no code applies it, for example a variable that lowers the AWS limit by the planned external spend.
- Owner: infra-engineer, or the human for the threshold policy.

AREAS CHECKED WITH NO FINDING (OBSERVED unless marked)
- NAT absent: there is no aws_nat_gateway or aws_eip resource anywhere. The private route tables have no default route (network/main.tf:120-142). Gateway endpoints for S3 and DynamoDB only.
- Interface endpoints default to [] (network/variables.tf:46). The arithmetic "4 services × 2 AZ ≈ USD 58 per month" is correct at USD 0.01 per AZ-hour (0.08 × 730 = 58.4).
- Enable switches: Neptune, both EMR clusters and Bedrock default to false. Fargate desired count defaults to 0 and is validated to at most 2 (compute/variables.tf:108-121). Container Insights is off. There is no FARGATE_SPOT and no X-Ray (workflow/main.tf:286-288).
- EMR sizing: 1 primary + 2 core m5.xlarge, on demand, fixed. Core count is validated 1 to 4. No managed scaling and no task group. Idle timeout 1800 s, validated 600 to 7200. run-bounded-pipeline.sh refuses core counts above baseline and any TASK group (lines 271-281). The README figure of USD 0.75 per hour is consistent with 3 × 0.24 + gp3 (2 × 64 GiB) + root volumes (3 × 32 GiB) at USD 0.08 per GB-month ≈ 0.745. variables.tf says 0.72, which leaves out EBS. That is a cosmetic difference only.
- Neptune sizing: 1 to 2.5 NCU, one writer, no replica, validated maximum 8. 4 h × 2.5 × 0.16 = USD 1.60 matches the table. A NCU-hour price of 0.16 gives 3.84 per day, matching README:262's "about 3.80".
- Fargate: 0.5 vCPU / 1 GiB ARM64. 0.5 × 0.032 + 1 × 0.0036 + 0.005 IPv4 ≈ USD 0.025 per hour, matching the table. `deployment_maximum_percent = 100` prevents a second task during a deployment. The public IPv4 is billed only while a task runs (UNVERIFIED).
- Standing total recomputed from the table rows: 1.00 + 1.20 + 2.20 + 0.12 + 0.30 + under 0.10 = USD 4.82 to 4.92 per month, consistent with "about 4.8". "About USD 2.4 to the end of November" implies about 15 days of standing cost, an ASSUMED start date.
- DynamoDB load row: 2 million × 0.625/M + 2 million × 0.125/M = USD 1.50, correct. S3/KMS row USD 0.85: 100k PUT ≈ 0.50 and 100k GET ≈ 0.04, so about 0.31 is left for KMS. This is plausible as an upper bound because bucket keys are enabled (data-lake/main.tf:76).
- S3 cost controls: abort multipart uploads after 1 day, noncurrent versions expire after 7 days, expired delete markers are removed, scratch prefixes expire after 3 days, logs/ after 30 days (data-lake/main.tf:177-236).
- ECR lifecycle: keep 10 images, untagged images expire after 1 day. 10 × 0.3 GB × 0.10 = USD 0.30, correct.
- Log groups have 30-day retention, validated. The Step Functions log level is ERROR without execution data. The Neptune audit log is off.
- Secrets: 3 records × 0.40 = USD 1.20, correct. 1 KMS key = USD 1.00.
- plan.sh tags emr_cluster, neptune_cluster/instance, vpc_endpoint, ecs_service, nat_gateway and eip as HIGH-COST (plan.sh:217, 230-232).
- run-bounded-pipeline.sh: it requires the budget acknowledgement flag. The sample size is at most 100000 and the wait timeout at most 14400. It never creates or resizes a cluster (lines 256-263).

UNVERIFIED POINTS (I cannot confirm these without AWS access)
- Every unit price in the README, the module comments and this report, including the CloudWatch alarm and dashboard free tiers, DynamoDB on-demand prices after any price change, the public IPv4 price and the Neptune NCU-hour price.
- Whether Neptune deletion protection blocks the destroy that `enable_neptune=false` causes, and whether a duplicate final snapshot identifier fails the destroy (C5-2).
- Whether a Step Functions addStep.sync Task or execution timeout cancels the running EMR step (C5-3).
- AWS Budgets forecast behavior on an ANNUALLY budget, the limit on notifications per budget, and how the ANNUALLY period is aligned to the 2026-11-01 start.
- Whether a KMS key or secret that is pending deletion is billed during its 7-day window.
- How Neptune Serverless bills a cluster with no instances, if the writer is deleted and the cluster delete then fails.

ASSUMPTIONS: one bounded run as the README describes it (100,000 works, at most 4 h per execution). The environment is applied in mid-November. External Anthropic and Voyage spend is outside this pass.
RISKS: C5-1 to C5-4 are each a way for a forgotten switch or a runaway job to use most of the USD 25 within hours to days. None of them shows in the default (all-off) standing cost. All prices are unverified.

VERDICT: REQUEST_CHANGES. In the report contract's terms, this is REJECT until C5-1 to C5-4 are fixed by infra-engineer and reviewed again.
MANUAL ACTION REQUIRED: the human should confirm the UNVERIFIED AWS behaviors listed above, with the read-only describe calls or AWS documentation, before the first apply in Phase 14.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the orchestrator sends C5-1 to C5-10 to infra-engineer for the step c repair round. A fresh code-reviewer then checks the repair.
