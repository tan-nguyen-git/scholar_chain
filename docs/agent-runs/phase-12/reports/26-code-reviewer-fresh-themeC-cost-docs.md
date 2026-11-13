# Report 26: code-reviewer, fresh full-diff review, theme C (cost, contracts and documentation)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 fresh full-diff review brief (code-reviewer)", theme C (`briefs/24-26-code-reviewer-fresh-full-review.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; the reviewer ran nothing and the orchestrator has not independently re-verified them.

---

STATUS: COMPLETE
OWNER: code-reviewer (S13)
THEME: C. Cost, contracts and documentation (brief 24-26, fresh full review)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). No hook block occurred.

ORDER-OF-WORK DISCLOSURE: I found my own findings first and did not open `reports/`, `review-findings.md` or `repairs.md` until they were written. One exception: I read `infra/terraform/README.md` as one whole file, because its cost sections are in my subject. That means I saw the README's "Accepted residuals" and "Limits" sections before step 3. None of my findings is drawn from those sections.

FILES READ
- infra/terraform/README.md; environments/course/{variables.tf, naming.tf, main.tf, course.example.tfvars}
- modules: foundation/{main,variables}.tf, dynamodb/{main,variables}.tf, data-lake/{main,variables}.tf, observability/{main,variables}.tf, emr/{main,variables}.tf, workflow/{main,variables}.tf, compute/{main,variables}.tf, neptune/{main,variables}.tf, vectors/{main,variables}.tf, identity/secrets.tf, identity/roles_ecs.tf; grep of identity/kms.tf and identity/roles_emr.tf; a resource inventory of every module
- docs/infrastructure.md; root README.md lines 99-128 and greps
- App code: core ScholarChainConfig.scala, Operational.scala (ttlField), Vectors.scala (VectorIndexName); storage DynamoItems.scala, S3Layout.scala, Loaders.scala:40-80, VectorMetadataCodec.scala:30-75, ModelVectorTargets.scala (grep), DynamoDB client calls (grep); services Main.scala, ServiceSettings.scala:150-202, BearerAuth.scala:80-137; spark AnalyticsConfig.scala:120-145, GraphExport.scala (grep); rag AuditStage/WorkBuilder and services ResultStore prefixes (grep)
- Spec lines 1748-1871; carried-constraints.md; then review-findings.md, repairs.md, and greps of reports 08, 09, 12, 16, 17

FINDINGS (all NEW unless marked otherwise; owner infra-engineer unless noted)

C-1 | minor | NEW | The claim that 512 CPU is "the smallest CPU that pairs with 1024 MiB" is false
- Where: environments/course/variables.tf:509 ("smallest CPU that pairs with 1024 MiB"), modules/compute/variables.tf:84-85 ("the smallest size that pairs with 1024 MiB"), docs/infrastructure.md:127 ("Smallest pairing").
- Failing input: Fargate accepts cpu=256 with memory 512, 1024 or 2048 MiB (UNVERIFIED offline, well-documented AWS sizing).
- Impact: the default runs 0.5 vCPU where 0.25 vCPU is allowed, which is overstated sizing (about USD 0.008/h more per task, UNVERIFIED). The documentation repeats a false fact.
- Fix: correct the comments and the doc row (documentation-engineer for docs/infrastructure.md), or justify 512 on load grounds.

C-2 | minor | NEW | The CPU and memory validations accept combinations Fargate rejects
- Where: modules/compute/variables.tf:88-90 and :102-105.
- Failing input: `services_task_cpu = 1024` with `services_task_memory_mib = 1024` (or 512). Both pass validation, but Fargate requires at least 2048 MiB for 1024 CPU (UNVERIFIED offline).
- Impact: validate and plan pass, and the human's apply fails at task-definition registration.
- Fix: validate the pair, for example with a map of allowed memory per CPU.

C-3 | minor | NEW | The worst-case table does not label its Neptune and Fargate durations as assumptions
- Where: infra/terraform/README.md:394-399 ("Bounds taken from the code" lists only the EMR bounds) and :406-407 (Neptune 4 h, Fargate 4 h); copied into docs/infrastructure.md:171-179.
- Failing input: no code bounds the Neptune window or the smoke task. The README itself says Neptune "does NOT stop by itself". A Neptune window kept for 24 h at maximum capacity costs about USD 9.6 instead of 1.60 (UNVERIFIED prices).
- Impact: the "worst case" mixes code bounds with chosen durations. The 4 h rows are a plan, not a bound.
- Fix: mark the Neptune and Fargate hours ASSUMED (chosen window), or rename the table "planned run".

C-4 | minor | NEW | A code comment states as fact the cost bound that the README calls UNVERIFIED
- Where: modules/workflow/variables.tf:48-50 says the 2 h step timeout is "bounding a hung step to 2 cluster-hours, about USD 1.44".
- Contradiction: workflow/main.tf:33-35 and README:229-231 say it is UNVERIFIED whether a timeout cancels the EMR step. Also 2 × 0.745 = 1.49 including EBS, not 1.44.
- Impact: this is the bound the whole worst-case figure depends on.
- Fix: reword the comment as conditional and UNVERIFIED.

C-5 | minor | NEW | Two placeholders in the example var file pass validation
- Where: environments/course/course.example.tfvars:16 (`name_suffix = "replaceme"`, matches `^[a-z0-9]{4,10}$` at variables.tf:39) and :19 (`budget_alert_emails = ["alerts@example.org"]`, matches the regex at foundation/variables.tf:58). The tfvars comments at :22 and :26-27 say the other placeholders "fail the validation on purpose".
- Failing input: a human copies the file and forgets these two lines.
- Impact: budget alerts go to example.org, so the only cost-alert path is silently lost. The suffix "replaceme" becomes sticky for the life of the environment (README "Sticky names").
- Fix: use placeholders that fail validation, for example `"REPLACE-ME"`, and an address that fails validation.

C-6 | minor | NEW | Raw-bucket versioning is described as protecting overwrites, but only does so for 7 days
- Where: environments/course/variables.tf:197-198 says raw versioning makes an overwrite recoverable. data-lake/main.tf:212-227 applies `noncurrent_version_expiration` (7 days, data-lake/variables.tf:41) plus `expired_object_delete_marker` to every bucket, raw included. README:445-447 says "raw snapshots never expire".
- Failing input: an accidental overwrite or delete of a raw snapshot.
- Impact: the prior version is gone after 7 days. "Never expire" holds only for current versions of the source of truth.
- Fix: state the 7-day recovery window for raw, or exempt raw from noncurrent expiry.

C-7 | minor | NEW | Root README contradicts itself on the cleanup script | owner documentation-engineer
- Where: README.md:126 says "Cleanup script in Phase 13". README.md:120 says cleanup.sh was AUTHORED in Phase 12.
- Fix: update line 126.

C-8 | info | NEW | docs/infrastructure.md cites the wrong line range for the identity module | owner documentation-engineer
- Where: docs/infrastructure.md:60 cites "main.tf 44 to 95". The module block is environments/course/main.tf:44-83.
- All other main.tf and variables.tf line citations in sections 2 and 4 were checked and are correct.

C-9 | info | NEW | Stale status lines in the docs
- docs/infrastructure.md:3: the git-status snapshot omits ` M README.md`, `?? docs/infrastructure.md`, and the modified provenance-ledger and tool-versions files (current git status). Owner documentation-engineer; re-date at commit as the file says.
- README.md:118 still calls Phase 11 uncommitted, but 7e07e10 and d2a5f8c are committed. README.md:127 calls tool-versions.md untracked, but it is tracked and modified. Possibly not Phase 12 edits. Owner documentation-engineer.
- repairs.md:51-52 says "No round 2 has been started", which contradicts the round 2 and round 3 sections above it. Owner orchestrator.

C-10 | info | NEW | Stale TTL statement in docs/storage.md | owner documentation-engineer, storage-engineer to confirm
- Where: docs/storage.md:126 says `expiresAt` is written only for ENTITY_LINK_CACHE and QUERY_SESSION.
- The code permits it on five tables: Operational.scala:114-188 adds QUERY_JOB, IDEMPOTENCY (required) and EVIDENCE_INDEX.
- dynamodb/main.tf follows the code correctly, but its header cites docs/storage.md sections 3.3, 3.4 and 4 as the contract source.

C-11 | info | NEW | Terraform README does not say Main wires only in-memory backends
- Where: services Main.scala:125-134 wires LocalObjectStore, LocalDynamoDbClient and LocalRuleModel.
- Impact: even with the bind fixed, the task's S3, DynamoDB and vector environment variables (course/main.tf:229-256) would not be used. docs/infrastructure.md:265 discloses this. README "Runtime compute" (:281-291) does not, and its "Plain environment" bullet reads as if the keys are consumed.

C-12 | info | NEW | No ACTUAL budget notification at USD 25, and the annual period is UNVERIFIED
- Where: foundation/main.tf:37-56 has ACTUAL alerts at 10, 15 and 20 plus a FORECASTED alert at 100%, but no ACTUAL notification at 25. The instructor asked only for 10, 15 and 20, so this is not a defect.
- How AWS aligns an ANNUALLY budget whose start is 2026-11-01 (calendar year or anniversary) is UNVERIFIED.

KNOWN-FIXED-BUT-PRESENT: none found. I checked these recorded fixes against the code:
- C5-4: ceilings are 100 (dynamodb/variables.tf:62 and :81).
- C5-1: the endpoint follows the enable variable (course/main.tf:13-14).
- C5-3: the busy-too-long alarm exists (observability/main.tf:169-185).
- C5-7: the `runs/analytics/v1/_state/` prefix is present (data-lake/variables.tf:89).
- F1 and F2: the S3 write prefixes match the code (roles_ecs.tf:112-116 and :256-264 against AuditStage:147, ResultStore:117-118, S3Layout, WorkBuilder:74, EmbeddingIdentityRegistry:94).
- F6: the scripts use the `SC_OPS_` prefix.
- F9: the analytics_table_name validation is present (variables.tf:230-237).
- F10: only `logs/emr/` expires (data-lake/main.tf:250-265).
- P8-01 and C5-5: worst-case total recomputed by me, see below.
- C5-9: alarm count recomputed by me, see below.

KNOWN-ACCEPTED items touching this theme, still present as recorded:
- C5-3 / B-N3: whether a timeout cancels the EMR step, and IsIdle semantics.
- F3 and F8: Spark LoadNames placeholders, AnalyticsConfig.scala:136-143.
- F4: JobMain local runner.
- F7 and P8-06: dimension 256 vs 1024.
- S6-14: `--sample-size` is not enforced (run-bounded-pipeline.sh:19, 283-285).
- N8: endpoint in 2 AZs.
- C5-9 and C5-10.

AREAS CHECKED WITH NO FINDING
- Cost arithmetic, recomputed:
  - Standing cost: 1.00 + 1.20 + 2.40 + under 0.10 + 0.12 + 0.30 = about 5.1 per month, × 18/30 = 3.07.
  - Alarm metrics: 2 + 1 + 3 + 18 = 24, matching the code.
  - EMR node-hour: 3 × 0.24 = 0.72, plus EBS (2 × 64 + 3 × 32 = 224 GB × 0.08 / 730 = 0.0245) = 0.745.
  - Worst-case rows: 3.54, 2.05, 0.15, 1.65, 0.10; DynamoDB 1.25 + 0.25 = 1.50; total 13.04; remaining about 12.0.
  - DynamoDB runaway: 0.225 + 0.045 = 0.27 per table, × 9 = 2.43.
  - Fargate: 0.016 + 0.0036 + 0.005 = 0.025 per hour.
  - Endpoint 0.48 per day and 14.6 per month; Neptune 3.84 per day; hung EMR 18 per day; interface endpoints 73 per month; idle 30 min about 0.37; busy alarm about 3.7; 17 minutes per 10^5 items.
- Every enable switch defaults off or 0 and is bounded: EMR core 1-4, Neptune NCU 1-8, desired count 0-2, DynamoDB 1-40000, timeouts, ECR 2-30 images, log retention list.
- Every SCHOLARCHAIN_* name in course/main.tf:229-256 equals `ScholarChainConfig.envName` of a known key, so the loader refuses none.
- Index order matches VectorIndexName.
- Table key schema `pk`/`sk` and sort-key presence match DynamoItems.designs. TTL tables match Operational.ttlField. The analytics table uses `recordKey`/`windowId` (GraphExport.scala:310-311).
- Bucket and prefix layout matches S3Prefix.bucketOf and S3Layout.
- Non-filterable keys equal VectorMetadataCodec.NonFilterableKeys.
- Secret env names match ServiceSettings (`SC_API_QUERY_TOKEN`). One token is enough for BearerAuth.of.
- Name grammar regexes match the core loader.
- The README "Data stores", "Workflow", "Observability" and "Runtime compute" bullets match the code: lifecycle rules, ECR policy, deployment percent, circuit breaker, Container Insights off, 12-stage bound, 2 h and 4 h timeouts, SQS 14 days and 3 receives, log groups under `/scholarchain/course/`, Neptune switches and snapshot name.
- docs/infrastructure.md sections 2, 4, 7 and 8 copy the README values correctly (except C-1 and C-8). Its section 1 observed-versus-not split does not claim any plan, apply or run. Its "reviewers recomputed" claim (line 156) is supported by report 16:61 and report 17:79.
- The root README Phase 12 edits (lines 101-104, 119-121) claim nothing that was not observed.
- Spec gate "default capacity is bounded": met.

UNVERIFIED POINTS (offline, not confirmable)
- Every AWS price used above.
- Fargate CPU and memory pairings (C-1, C-2).
- CloudWatch metric-math alarm billing per metric and the 10-query limit.
- Whether Secrets Manager bills a secret that has no version.
- ANNUALLY budget period alignment.
- Neptune Serverless minimum NCU.
- EMR root volume type (gp2 or gp3) and its price.
- Whether a Step Functions timeout cancels an EMR step.
- IsIdle behaviour under the local runner.

VERDICT: APPROVE. There is no critical or major finding and no known fix that is still broken. C-1 to C-7 are minor and should be fixed or recorded before the final report quotes them.

NEXT GATE: orchestrator routes C-1 to C-6 to infra-engineer, C-1 (doc row), C-7 to C-10 to documentation-engineer and the orchestrator, and C-10 to storage-engineer for confirmation. The human decides whether these are a repair or recorded limits.
