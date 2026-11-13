# Report 13: infra-engineer, repair round 1

Source: verbatim model output of the infra-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step d, repair round 1: brief (infra-engineer)" (`briefs/13-infra-engineer-repair1.md`). Timestamp: not recorded. This is the agent's claim; the orchestrator's own observations are in `command-output.md`.

---

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: Phase 12 step d, repair round 1 (S14). Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/13-infra-engineer-repair1.md. I used the human defaults D1 to D11. No plan, no cloud call, no apply or destroy, and no secret value was involved.

Every section B finding is fixed or recorded. I disputed none outright. One finding is partly corrected: F2's `reports/v1/load/` has no production caller (details in the table). All verification commands passed (EXIT=0, log path below). No hook block happened.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/scripts/lib/plan-classify.jq. This is the single definition of the stateful resource types and the plan refusal rules. plan.sh, deploy.sh and cleanup.sh all use it.

FILES MODIFIED (all under /Users/roserobot456/Projects/scholar_chain/):
- infra/terraform/README.md (rewritten)
- infra/terraform/environments/course/{main.tf, variables.tf, naming.tf, outputs.tf, course.example.tfvars}
- infra/terraform/modules/identity/{main.tf, roles_deploy.tf, roles_workflow.tf, roles_ecs.tf, variables.tf, kms.tf, secrets.tf}
- infra/terraform/modules/network/{main.tf, outputs.tf}
- infra/terraform/modules/neptune/{main.tf, variables.tf}
- infra/terraform/modules/vectors/{main.tf, variables.tf}
- infra/terraform/modules/data-lake/{main.tf, variables.tf}
- infra/terraform/modules/dynamodb/variables.tf
- infra/terraform/modules/emr/{main.tf, variables.tf}
- infra/terraform/modules/compute/{main.tf, outputs.tf}
- infra/terraform/modules/workflow/{main.tf, variables.tf}
- infra/terraform/modules/observability/{main.tf, variables.tf, outputs.tf}
- scripts/plan.sh, deploy.sh, cleanup.sh, run-bounded-pipeline.sh (rewritten)
- scripts/rollback.sh, smoke-test.sh (edited)
- I did not touch modules/**, .gitignore, constitutional files or docs/agent-runs/**. git status shows ` M .gitignore`; that is the parallel build-engineer task (brief 14), not mine.

FINDINGS TABLE (TF = infra/terraform)

Majors:
| Id | Outcome | Change (file:line) |
|---|---|---|
| IAM-1 | fixed (D1) | The loader role is removed from PassTaskRoles. The false "no data-plane permission" comments are rewritten to state the indirect reach. Residual recorded for human acceptance. TF/modules/identity/roles_deploy.tf:1-16 and :93; identity/main.tf:1-11; README "Accepted residuals". |
| IAM-2 | fixed | The states role keeps only DescribeCluster, AddJobFlowSteps, DescribeStep, CancelSteps (tag-scoped), SendMessage, the one AddJobFlowSteps managed rule, and log delivery. Removed: RunJobFlow, AddTags, TerminateJobFlows, PassEmrRoles, the loader tasks, and three managed rules. Role description fixed. identity/roles_workflow.tf:19-55. |
| N1 | fixed | The endpoints group now also admits 443 from runtime_egress and loader_egress. network/main.tf:431. |
| N2 | fixed (whether it is needed is UNVERIFIED) | Neptune group egress 443, limited to the S3 gateway prefix list. network/main.tf:352. |
| N3 | recorded; verification is a human action | New root variable `aws_owned_s3_read_arns_extra` (environments/course/variables.tf:469), merged in main.tf. Comment in naming.tf. README item 2 under "Human actions before the first apply". |
| N4 | fixed (decision stated) | New `loader_egress` group (public subnet, no inbound, 443 out and 8182 to Neptune), with the cost justification. The interface-endpoint alternative was rejected at about USD 73/month (UNVERIFIED). Tier comment corrected. network/main.tf:279, the header, and outputs. No loader task definition (Phase 13). |
| S3-1 / C5-2 / P8-02 | fixed (D3) | Own switches: `neptune_deletion_protection` (course/variables.tf:274) and `neptune_skip_final_snapshot`, wired at course/main.tf:128. Two-apply off procedure in the README. plan.sh supports it with `--approve-neptune-teardown`. |
| S3-2 | fixed (D4) | Comments corrected (vectors/main.tf:34, vectors/variables.tf, `cleanup_mode` description). plan.sh refuses index or vector-bucket deletes unless `--approve-vector-rebuild <bucket>` is given. deploy.sh refuses them unless plan.sh recorded that approval. |
| S3-3 | fixed (D5) | The `names` output gains `name_suffix` and `environment` (course/outputs.tf:12-13). plan.sh and cleanup.sh refuse a mismatch with the applied values. Stateful replacements are refused without a token. Bucket sub-resources are classed as stateful. |
| C5-1 | fixed | The true endpoint lifetime is stated in course/main.tf locals, variables.tf, emr/main.tf and the README. run-bounded-pipeline.sh prints the disable reminder on every exit after the cluster check (success, failure, timeout and error trap). |
| C5-3 | fixed | New `emr-<runtime>-busy-too-long` alarm on IsIdle, with `emr_max_busy_hours` (default 5) and `emr_busy_alarm_action_arns` (observability/main.tf:169, root variables). It notifies only. Step Functions timeout behaviour is marked UNVERIFIED in emr/main.tf, workflow/main.tf and the README. |
| C5-4 | fixed | DynamoDB RU/WU ceilings lowered from 1000 to 100 (dynamodb/variables.tf:62 and :81, root variables, tfvars). README rows include reads: about USD 0.27/h per table and 2.43/h for all nine (UNVERIFIED). |
| P8-01 / C5-5 | fixed | Worst case recomputed per cluster and per execution and labelled an estimate. mapreduce 4.75 h = 3.54; spark 2.75 h = 2.05; endpoint 0.15; Neptune 1.65; Fargate 0.10; DynamoDB 1.50; S3/KMS 0.85; S3 Vectors 0.10; standing to 2026-11-30 3.10. Total about USD 13.0 (was 10.3). All prices UNVERIFIED. It holds only if a Step Functions timeout cancels the step. |
| S6-01 | fixed | New compute output `task_definition_arn` (ARN only; compute/outputs.tf:25, course/outputs.tf:92). deploy.sh step 8 releases exactly that revision after checking family, ACTIVE status and image tag = HEAD. It no longer clones or registers. |
| S6-02 / F5 | fixed | If the jar is absent, run-bounded-pipeline.sh builds it (`sbt --batch packageJobs`, one-sbt check, clean-tree recheck) from `target/modules/{hadoop,sparkAnalytics}`. It uploads with `gitsha` and `sha256` metadata. On reuse it refuses a gitsha mismatch. `jarSha256` and `jarSource` go into provenance. |
| F1 | fixed (prefixes checked in code) | Runtime role PutObject on `query-audit/v1/*`, `query-answer/v1/*` and `query-resolutions/v1/*` (identity/roles_ecs.tf:113). Evidence: ServiceComposition.scala:134; AuditStage.scala:147-149; ResultStore.scala:117-118. |
| F2 | fixed; partly corrected | Loader role PutObject on `curated/v1/`, `reports/v1/load/`, `graph/v1/opencypher/`, `graph/v1/vector-index/`, `semantic-context/v1/`, `embedding-text/` and `embedding-identity/v1/` (roles_ecs.tf:220). Correction: `reports/v1/load/` is only a defined layout (S3Layout.scala:229) with no production caller found. I granted it anyway and say so in the comment. `embedding-text/` and `embedding-identity/v1/` are ASSUMED to be in the rag bucket. |

Minors:
| Id | Outcome | Change |
|---|---|---|
| IAM-3 | fixed (documentation) | The deployment role is documented as optional (roles_deploy.tf header, README). |
| IAM-4 | fixed (D2) | No root fallback. Validation requires at least one IAM user/role ARN (identity/variables.tf:174-189). The root variable has no default. plan.sh and cleanup.sh require it. tfvars has a placeholder that fails validation on purpose. |
| IAM-5 | fixed (D11) | Single root variable `vector_kms_indexing_principal` (course/variables.tf:143). It is passed into the module and the module default is removed. Still UNVERIFIED; listed as a human action. |
| N5 / P8-11 | fixed (D6) | Network header and descriptions corrected; the endpoint route-table comment made precise. |
| N6 | fixed (documentation) | README text. |
| S3-4 | fixed (documentation) | secrets.tf comment, cleanup.sh warning, README. |
| S3-5 | fixed | Unique `<id>-final-<window id>` snapshot name (neptune/main.tf:85). The window id is required when Neptune is enabled (course/variables.tf:296). |
| S3-6 | fixed | `apply_immediately` on cluster and instance; `auto_minor_version_upgrade = false` (neptune/main.tf:91, :117, :121). |
| S3-8 | fixed | cleanup.sh step 1 allow-lists UPDATE addresses. |
| S3-9 / S6-07 / P8-07 | fixed | Shared scripts/lib/plan-classify.jq. It includes log groups, SQS queues and bucket sub-resources. |
| C5-6 | fixed | Procedure in the README and a variable comment. |
| C5-7 | fixed | `runs/analytics/v1/_state/` added to the scratch prefixes; the script example now uses `checkpoint=`. |
| C5-8 | fixed | Cost rows added for KMS requests, Neptune storage and I/O, snapshot, S3 Vectors, and post-November cost. |
| P4-F2 | fixed (fails closed) | `DenyKmsUploadsWithoutKeyId` (data-lake/main.tf:165). |
| P4-F3 | fixed (D10) | Default false; plan.sh prints the read-only pre-check hint; README updated. |
| S6-03 | fixed (fails closed) | `--skip-build` now requires the `org.opencontainers.image.revision` label to equal HEAD. The Dockerfile label itself is build-engineer's. |
| S6-04 / P8-09 | fixed | Mask applies only in account contexts (ARN, `.dkr.ecr.`, "account …") in all six scripts. Tested on synthetic strings: SHAs are untouched. |
| S6-05 | fixed | `TF_VAR_allowed_account_ids` is mandatory in plan.sh, cleanup.sh (both via plan JSON), deploy.sh, rollback.sh and run-bounded-pipeline.sh. smoke-test stays advisory. cleanup.sh refuses any root except this repo's course directory. |
| S6-08 | fixed | STARTED record written right after start-execution. The ERR handler writes UNKNOWN-SCRIPT-ERROR. |
| S6-09 | fixed | Any URI scheme is matched case-insensitively and only s3/s3a URIs in the four buckets are allowed. Instance types are compared with the Terraform `emr.capacity` output. |
| F6 | fixed | `SCHOLARCHAIN_*` script variables renamed to `SC_OPS_*`. A grep found the old prefix only in comments and in the STEP/RESULT markers. |
| F9 | fixed | `analytics_table_name` validation (course/variables.tf:217). naming.tf comment corrected. |
| F10 | fixed | Lifecycle expiry narrowed to `logs/emr/` (data-lake/main.tf:251); `logs/v1/` never expires. |
| P8-03 to P8-06, P8-08, P8-10, P8-12, P8-13 | fixed | Text corrections. Exit-1 contract in `sc_on_err` of all scripts. Pipeline alarm now covers failed, timed-out and aborted executions. cleanup.sh separates data sources. KMS comment. States role description. |
| P4-F1 | deferred to build-engineer | Brief 14. |

Info items: P8-15, P8-16 and P8-17 are fixed in text. N7, N8, N9, IAM-6, IAM-7, IAM-8, S3-10, S3-11, C5-9, C5-10, P4-F4 to P4-F9, S6-10 to S6-14 and P8-14 are recorded in the README sections "Limits and recorded review items" and "Accepted residuals". S3-10 and S3-11 also got README text fixes.

Deferred to other owners: F3 and F8 (settable `LoadNames`: spark-engineer), F4 (hadoop-engineer), F7 and P8-06 (dimension and baseline label: rag-engineer and storage-engineer), loader task definitions (storage-engineer and rag-engineer), the Dockerfile label (build-engineer), and the registry (factory-engineer).

COMMANDS RUN (all observed):
- `terraform fmt -recursive`: reformatted environments/course/outputs.tf.
- An intermediate `init -backend=false` and `validate`: "Success! The configuration is valid."
- Read-only jq tests of the classifier on synthetic plan JSON in the scratchpad. Results: no tokens gives REFUSE-COUNT 4; correct tokens give 1 (the bucket public-access-block delete stays refused); a wrong token gives 4; a protected Neptune cluster gives NEPTUNE-DELETION-PROTECTED.
- A sed/jq test of the mask and the URI scan on synthetic strings.
- The final verification, logged to /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/d1-verify.log:
  - fmt -check: EXIT=0
  - init -backend=false: EXIT=0
  - validate: "Success! The configuration is valid." EXIT=0
  - bash -n and shellcheck on all six scripts: every one EXIT=0
  - jq parse of plan-classify.jq: EXIT=0

TEST RESULTS: No sbt was run. `find -newer .claude/.last-test-run` found no .scala or .sbt files. Scripts are mode 755.

VALIDATION RESULTS: As above. Not run: terraform plan, tfsec (not in this brief's allowed list), and any AWS or MCP call.

ASSUMPTIONS:
- Every price and every AWS behaviour marked UNVERIFIED stays so. That includes: Step Functions timeout cancelling the EMR step, whether the Neptune loader traffic needs the new egress rule, the S3 behaviour behind P4-F2, the EMR IsIdle metric, the secret-name collision, the PITR backups, and the indexing principal.
- `embedding-text/` and `embedding-identity/v1/` are written to the rag bucket.
- Item size is at most 1 KB for the DynamoDB timing.
- Cluster provisioning takes about 0.25 h.

RISKS:
- `.meta` approvals are unsigned local files (accepted residual, documented).
- `--skip-build` is unusable until the Dockerfile gets a revision label.
- The busy alarm only notifies.
- plan.sh now has arguments and new refusals, so reviewers should re-check passes 3, 5 and 6.

MANUAL ACTION REQUIRED:
- The human accepts or rejects the D1 residual and the other items in README "Accepted residuals".
- Before apply: confirm the indexing principal (D11), verify the EMR bucket list (N3), run the EBS pre-check (D10), and back up state after every apply (D5).
- No plan file exists (decision 2), so there is no plan or cost artifact to review yet. The plan, cost review and human apply gates stay OPEN.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: A fresh code-reviewer re-review of this repair (passes 1 to 8 scope). Then the orchestrator routes the cross-owner items above.
