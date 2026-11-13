# Report 07: code-reviewer, pass 3 (stateful resources)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step b brief: eight read-only review passes (code-reviewer)", pass 3 (`briefs/05-12-code-reviewer-passes.md`). Timestamp: not recorded. Findings are the reviewer's claims from reading; none was verified by the orchestrator yet, and the reviewer ran nothing.

---

STATUS: COMPLETE
OWNER: code-reviewer
PASS: 3, Stateful resources (brief docs/agent-runs/phase-12/briefs/05-12-code-reviewer-passes.md)
WORK ORDER: Phase 12 step b, stage S13, base d2a5f8c. Read-only review of the stateful resources.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash). There were no hook blocks. I did not read any `.terraform/` directory or state file.
TEST RESULTS: none were pasted. This pass reviews code only, and it needs no test output.
VALIDATION RESULTS: none were pasted to me. STATE.md says the orchestrator observed `fmt -check` and `validate` with exit 0. I did not re-verify that.

FILES READ
- /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/{briefs/05-12-code-reviewer-passes.md, STATE.md, carried-constraints.md, prompt.md lines 40-69}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/environments/course/{main.tf, variables.tf, naming.tf, backend.tf, outputs.tf, versions.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/data-lake/{main.tf, variables.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/dynamodb/{main.tf, variables.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/neptune/{main.tf, variables.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/vectors/{main.tf, variables.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/identity/{kms.tf, secrets.tf}
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/compute/main.tf and the ecr_keep_images section of compute/variables.tf
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/workflow/main.tf
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/modules/emr/main.tf
- /Users/roserobot456/Projects/scholar_chain/infra/terraform/README.md lines 40-79 and 110-369
- /Users/roserobot456/Projects/scholar_chain/scripts/cleanup.sh (complete), deploy.sh lines 195-239, plan.sh lines 200-249
- /Users/roserobot456/Projects/scholar_chain/.gitignore

FINDINGS

S3-1 | MAJOR | Neptune cannot be turned off after its window without lifting every safeguard
- Evidence (OBSERVED):
  - environments/course/main.tf:113 sets `deletion_protection = !var.cleanup_mode`, and modules/neptune/main.tf:79 uses it.
  - Every Neptune resource is `count = enabled ? 1 : 0` (neptune/main.tf:15).
  - deploy.sh:218 counts `neptune_cluster` as stateful, and deploy.sh:228 refuses any plan with a stateful delete.
  - The cost model assumes a bounded window that then ends: neptune/variables.tf:5-6 ("created only for a short load-and-query window and removed afterwards"), README:253 ("4 h load-and-query window") and README:262.
- Failing input: after a window with `enable_neptune=true`, the human sets `TF_VAR_enable_neptune=false` with `cleanup_mode=false`.
- What happens:
  - The plan deletes the writer instance and the cluster. deploy.sh refuses the plan.
  - If the human applies it directly, the writer instance is deleted first. The cluster delete is then refused because deletion protection is still on (ASSUMED AWS behaviour). This leaves a partial state, and every later plan repeats the failing delete.
  - The only path that works is `cleanup_mode=true`. That also sets `force_destroy` on all four buckets and the vector bucket, removes DynamoDB deletion protection and sets ECR `force_delete` (main.tf:85, 94, 126, 247).
- Impact: the cluster keeps billing (README:262, about USD 3.8 per day at the minimum, UNVERIFIED price) until a full cleanup, or until the whole environment is left unprotected. This conflicts with the USD 25 ceiling.
- Owner: infra-engineer.
- Required fix:
  - Add a Neptune-only teardown switch, for example a `neptune_deletion_protection` variable or a two-step `neptune_teardown`, that is independent of `cleanup_mode`.
  - Add a documented and scripted path that permits exactly the Neptune deletions after explicit approval.
  - Add the procedure to the README Neptune section.

S3-2 | MAJOR | S3 Vectors data has no effective deletion safeguard, and the code comment and cleanup_mode text claim it does
- Evidence (OBSERVED):
  - vectors/main.tf:29 and 33-36 say `force_destroy` false means "a bucket that still holds indexes cannot be deleted".
  - The five indexes are Terraform-managed resources that depend on the bucket (vectors/main.tf:39-60).
  - On any destroy or replacement of the bucket, Terraform destroys the indexes first, deleting their vectors, and then deletes a bucket that is now empty. So `force_destroy` never applies.
  - environments/course/variables.tf:157 says "every data store is protected" when `cleanup_mode=false`.
- Failing inputs, each with `cleanup_mode=false`:
  - (a) a plain destroy;
  - (b) a different `TF_VAR_name_suffix` (naming.tf:83; there is no default, see variables.tf:27-38);
  - (c) `vector_sse_type="AES256"`, the documented fallback (variables.tf:288-293, vectors/variables.tf:82-83). The comment at vectors/main.tf:35-36 says an encryption change replaces the bucket;
  - (d) a replacement of the KMS key.
- Impact: all vectors are lost. Rebuilding them means regenerating the Voyage embeddings, which costs money against the USD 25 ceiling. deploy.sh:218 refuses `s3vectors_` deletes, but plan.sh:237-238 only warns, and the human applies outside the scripts.
- Owner: infra-engineer.
- Required fix:
  - Correct the comments and the `cleanup_mode` description.
  - Make plan.sh refuse, not warn, on any `aws_s3vectors_index` or vector-bucket delete unless an explicit rebuild approval token is given.
  - Or stop managing the indexes in Terraform, since the storage adapter's `ensureIndexes` and `createIndex` already create them, so that `force_destroy=false` really protects the bucket. Each option has trade-offs; the human decides.
- UNVERIFIED: that DeleteIndex succeeds on a non-empty index and that DeleteVectorBucket needs zero indexes.

S3-3 | MAJOR | A changed name_suffix or environment produces a bucket replacement that fails partway and strips the live data buckets of their protections
- Evidence (OBSERVED):
  - Bucket names derive from `var.name_suffix` (naming.tf:27-30). It has no default and is supplied again on every plan through `TF_VAR_name_suffix` (variables.tf:27-38; cleanup.sh:46 "as for plan.sh").
  - Each bucket has dependent resources that reference `each.value.id`: ownership controls, public-access block, SSE, versioning, policy and lifecycle (data-lake/main.tf:46-236).
  - No `create_before_destroy` is set.
- Failing input: `TF_VAR_name_suffix` is mistyped or changed between plans.
- What happens (ASSUMED Terraform and provider destroy behaviour, UNVERIFIED offline):
  - The dependents are destroyed first: the public-access block is deleted, the bucket policy is deleted, SSE is reset to the default, versioning is suspended and the lifecycle rules are removed.
  - The bucket delete then fails because `force_destroy=false` and the bucket is not empty.
- Impact: the raw, curated, graph and rag buckets keep their data but lose their bucket-level public-access block, their TLS-only and KMS-only policy, SSE-KMS for new objects, versioning and lifecycle rules. The apply errors and leaves them in that state. This is a security and data-protection regression from one wrong variable.
- Owner: infra-engineer.
- Required fix:
  - Make `name_suffix` sticky: plan.sh and cleanup.sh compare `TF_VAR_name_suffix` with `terraform output -json names` and refuse a mismatch.
  - Make plan.sh refuse stateful replacements unless a cleanup or rebuild token is given.
  - State in the README that `name_suffix` and `environment` are fixed for the life of the environment.

S3-4 | MINOR | Re-creating the environment within 7 days of a cleanup fails on the secret names
- Evidence (OBSERVED): secrets.tf:43 sets fixed names `${name_prefix}/...`. secrets.tf:46 and variables.tf:146-151 set `recovery_window_in_days` to 7, and 0 is refused.
- Failing input: a cleanup step 2 apply, then a new apply of `course` within 7 days.
- Impact: CreateSecret fails because the name is scheduled for deletion (ASSUMED AWS behaviour, UNVERIFIED). The course timeline, due about 2026-11-24, makes a cleanup followed by a rebuild likely. cleanup.sh:199 mentions the recovery window but not the collision.
- Owner: infra-engineer.
- Required fix: document the restore-secret plus `terraform import` path, or the wait, in the README "Cleanup mode" section and in the cleanup.sh warning.

S3-5 | MINOR | The Neptune final-snapshot safeguard never runs, and its identifier is fixed
- Evidence (OBSERVED):
  - main.tf:113-114 sets `deletion_protection = !cleanup_mode` and `skip_final_snapshot = cleanup_mode`. A delete is possible only when `cleanup_mode=true`, and that same setting skips the snapshot. So in `course` a final snapshot is never taken.
  - README:321 ("final snapshot and deletion protection unless cleanup_mode") and neptune/variables.tf:119-121 imply otherwise.
  - neptune/main.tf:81 fixes the name as `"${cluster_identifier}-final"`.
- Failing input: once S3-1 is fixed (protection off, snapshot on), a second enable and disable cycle collides on the existing `<cluster>-final` snapshot (ASSUMED DBClusterSnapshotAlreadyExists). The persistent variant hits the same collision.
- Impact: the snapshot outlives cleanup, is billed, and is encrypted with a KMS key that is scheduled for deletion.
- Owner: infra-engineer.
- Required fix: decide explicitly whether a snapshot is taken in `course`, use a unique identifier, and correct the README.

S3-6 | MINOR | Neptune modify timing and version drift
- Evidence (OBSERVED): `aws_neptune_cluster` has no `apply_immediately` (neptune/main.tf:54-92). `auto_minor_version_upgrade = true` (neptune/main.tf:105) is set together with a pinned `engine_version` on both the cluster and the instance (main.tf:59, 100).
- Failing inputs:
  - (a) A cleanup step 1 change to `deletion_protection` or to the scaling configuration may wait for the maintenance window, so step 2 fails (UNVERIFIED for DeletionProtection).
  - (b) After AWS applies a minor upgrade, the next plan tries to set the engine version back to 1.4.5.0, a downgrade (UNVERIFIED provider behaviour).
- Owner: infra-engineer.
- Required fix: `apply_immediately = true` for this ephemeral cluster, and either `ignore_changes = [engine_version]` or auto-upgrade off.

S3-7 | MINOR | The single local state file is the only record of billable resources
- Evidence (OBSERVED): backend.tf:1-4 uses the local backend, git-ignored (.gitignore:32-34). cleanup.sh:181-184 depends entirely on `terraform state list` and refuses when it is empty. Remote state is "required before the first apply" only for the persistent variant (README:361).
- Failing input: the working-tree state is lost (deleted, a new clone, another machine).
- Impact: resources are orphaned, including Neptune with deletion protection, and the scripted cleanup refuses to run. Human decision 4 ("document only") accepts the local backend.
- Owner: infra-engineer for the documentation. The human decides whether to bootstrap remote state before the first `course` apply.
- Required fix: at minimum, a documented state-backup step after every apply, or remote state before the first apply.

S3-8 | MINOR | cleanup step 1 does not enforce "only safeguard attribute changes"
- Evidence (OBSERVED): cleanup.sh:252-254 refuses only DELETE and CREATE lines. README:348-349 says the step-1 plan "must show only those attribute changes".
- Failing input: a stale `TF_VAR_services_desired_count=1` or any other drift. The ECS service update passes step 1 and is applied together with the safeguard removal.
- Owner: infra-engineer.
- Required fix: allow-list the step-1 UPDATE addresses (buckets, vector bucket, DynamoDB tables, Neptune cluster, ECR repository) and refuse anything else.

S3-9 | MINOR | deploy.sh and plan.sh disagree on which types are stateful
- Evidence (OBSERVED): plan.sh:215 includes `cloudwatch_log_group` in its stateful set. deploy.sh:218 does not. Neither includes `aws_sqs_queue`.
- Failing input: a log-group replacement, for example a changed `log_group_name` or `kms_key_id`, passes the deploy.sh plan-safety check.
- Impact: log evidence is deleted (README:200 and cleanup.sh:200 treat logs as evidence).
- Owner: infra-engineer.
- Required fix: one shared stateful type list in both scripts.

S3-10 | INFO | The persistent-variant description is not achievable as written
- Evidence (OBSERVED): README:354-359 says "the same modules" with a literal `prevent_destroy`, as "a separate root or module copy". A separate root cannot add `prevent_destroy` to resources that live inside the shared modules. Only module copies, or module-level literals, can.
- Owner: infra-engineer.
- Required fix: say "module copies" in the README.

S3-11 | INFO | PITR system backups on table deletion
- ASSUMED: AWS may keep a system backup for 35 days when a table with PITR is deleted. If so, the three PITR tables leave backups encrypted with a key that is scheduled for deletion, and those backups cannot be restored after day 7.
- Owner: infra-engineer.
- Required fix: one sentence in the README cleanup section.

AREAS CHECKED WITH NO FINDING
- DynamoDB deletion protection is on by default (dynamodb/variables.tf:43-49). A name or key change fails safely instead of deleting the table. PITR is on the three audit tables with a written reason. The never-TTL precondition is enforced (dynamodb/main.tf:105-110).
- Data-lake buckets:
  - Versioning is Enabled on all four, with a reason per bucket.
  - Every bucket has abort-multipart after 1 day, noncurrent expiry after 7 days and removal of expired delete markers.
  - Curated scratch prefixes expire after 3 days and `logs/` after 30. No current-version expiration exists on raw, graph or rag. The lifecycle depends on versioning (data-lake/main.tf:170-236).
  - Note: an accidental delete in raw becomes permanent after 7 days. This is a documented choice for an ephemeral environment.
- KMS deletion ordering: every store references `module.identity.kms_key_arn`, so Terraform orders the key last. The deletion window is 7 to 30 days, validated (identity/variables.tf:128-138). cleanup.sh:193-195 warns. The EBS default encryption uses the AWS-managed key.
- ECR: IMMUTABLE tags. The lifecycle keeps 10 images, at least 2 by validation, so a rollback target survives. `force_delete` is set only in cleanup_mode.
- EMR: stateless. Outputs go to S3, `termination_protection` is false, and the auto-termination drift is documented (emr/main.tf:112-116).
- Account-wide EBS default encryption: the destroy side effect is disclosed in README:128-130, variables.tf:372-380 and cleanup.sh:196-198.
- cleanup.sh two-step:
  - Step 2 checks the applied `cleanup_mode` through the `data` output (outputs.tf:48, cleanup.sh:211-212).
  - Deletions are matched exactly against the state list (cleanup.sh:257-260).
  - Creates are refused in both steps.
  - It never runs apply or destroy and only prints the human's command.
- deploy.sh refuses plans with `cleanup_mode=true` (deploy.sh:227).
- SQS and Step Functions: deleted with the environment by documented decision. Run records also exist in the run ledger.
- State: provider pinned to `= 6.73.0` with the lock file committed. The remote-state design is versioned S3 with `prevent_destroy` and native locking (backend.tf, README:51-59). State and `.terraform/` are git-ignored.

UNVERIFIED POINTS (offline, no AWS access)
- AWS refusing a Neptune delete while deletion protection is on, and whether a DeletionProtection change needs `apply_immediately`.
- The S3 Vectors DeleteIndex and DeleteVectorBucket emptiness rules.
- The provider destroy behaviour of `aws_s3_bucket_versioning`, which I believe suspends versioning, and of the other bucket sub-resources.
- That Secrets Manager refuses a name that is scheduled for deletion.
- DynamoDB system backups of PITR tables at deletion.
- The Neptune minor-upgrade drift.
- No plan exists, so I could not observe any replacement or destroy line.

ASSUMPTIONS: AWS and Terraform behaviours are labelled where used above. Everything else is OBSERVED in the cited lines.
RISKS: S3-1 and S3-3 are reachable through ordinary operator actions, toggling Neptune off and a varying `TF_VAR_name_suffix`, before any cleanup is intended.

VERDICT: REQUEST_CHANGES. In the code-reviewer contract this is REJECT, driven by three major findings: S3-1, S3-2 and S3-3.

MANUAL ACTION REQUIRED: none from the human for this pass. The orchestrator routes S3-1 to S3-11 to infra-engineer for the repair round.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: an infra-engineer repair (fmt and validate re-run), then a fresh code-reviewer re-read of pass 3.
