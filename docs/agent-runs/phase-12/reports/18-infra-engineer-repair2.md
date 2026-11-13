# Report 18: infra-engineer, repair round 2

Source: verbatim model output of the infra-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step d, repair round 2: brief (infra-engineer)" (`briefs/18-infra-engineer-repair2.md`). Timestamp: not recorded. This is the agent's claim; the orchestrator's own observations are in `command-output.md`.

---

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: Phase 12 step d, repair round 2 (S14). Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/18-infra-engineer-repair2.md

Summary: all 7 minor findings and all 10 info items in the brief are fixed. No finding is disputed. I checked every reviewer claim against the code before editing, and each one held. No hook blocked anything. Nothing was planned, applied or sent to the cloud.

FILES CREATED: none in the repository. Only scratchpad test inputs (listed under ASSUMPTIONS). One verification log, written as instructed: /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/d2-verify.log

FILES MODIFIED (all under /Users/roserobot456/Projects/scholar_chain/):
- infra/terraform/modules/emr/main.tf
- infra/terraform/environments/course/main.tf
- infra/terraform/environments/course/naming.tf
- infra/terraform/environments/course/variables.tf
- infra/terraform/modules/identity/variables.tf
- infra/terraform/modules/identity/roles_emr.tf
- infra/terraform/modules/identity/roles_ecs.tf
- infra/terraform/modules/workflow/main.tf
- infra/terraform/modules/vectors/main.tf
- infra/terraform/README.md
- scripts/plan.sh
- scripts/deploy.sh
- scripts/rollback.sh
- scripts/smoke-test.sh
- scripts/cleanup.sh
- scripts/run-bounded-pipeline.sh

FINDINGS TABLE (line numbers are the current ones)
| Id | Outcome | Change |
|---|---|---|
| A-R1 / B-N1 (minor) | fixed | emr/main.tf:38-43 now says node EBS volumes are encrypted only if the account setting is on, that the root does not manage it by default (D10), and points to the plan.sh pre-check and the README. course/main.tf:204-208: the `depends_on` comment was reworded. The `depends_on = [module.network, aws_ebs_encryption_by_default.this]` stays: with count 0 the dependency is simply empty, and validate passes (log). |
| A-R3 (minor) | fixed (IAM extended, not just documented) | course/main.tf:16-19 adds one merged list, `local.aws_owned_s3_read_arns_merged` (the naming.tf defaults plus `aws_owned_s3_read_arns_extra`). It feeds the network module (:41) and a new identity input (:64). identity/variables.tf:95-107 adds `emr_aws_owned_s3_read_arns`, with no default, required to be non-empty, and each entry validated as `arn:aws*:s3:::<bucket>/*`. identity/roles_emr.tf:99-111: `ReadEmrRegionalArtifacts` is still `s3:GetObject` only, now on that list. README:63-71 and naming.tf:131-133 say so. Why this is safe: the statement is read-only, on named bucket object paths, with no wildcard bucket or principal; it is an identity policy, so it adds no cross-account write path. One side effect: the list includes the ECR layer bucket, which EMR does not need. I kept one list so the endpoint and IAM cannot drift apart; this is noted in the comment at roles_emr.tf:104-107. |
| A-R4 (minor) | fixed | plan.sh:226-235 (step 4, before init) and cleanup.sh:174-183 (preflight, after the root is pinned) run `find <root> -maxdepth 1` for files or symlinks named `*.tfvars`, `*.tfvars.json` or `*.auto.tfvars*`, excluding `course.example.tfvars`. Any match is listed, then the script refuses with a clear message and exit 2. Header text: plan.sh:37-39 and cleanup.sh:47-49. README plan refusals: README:138-143. |
| N-C1 (minor) | fixed | The mask has two new rules in all six scripts: `(([Aa]ccount\|[Oo]wner\|[Rr]egistry)_?[Ii][Dd][^0-9A-Za-z]{1,6})[0-9]{12}([^0-9A-Za-z]\|$)` and a quoted standalone `(["'])[0-9]{12}(["'])`. The existing "account" rule's trailing class was also tightened from `[^0-9]` to `[^0-9A-Za-z]`. Without that, `account 123456789012abcdef...` would have masked the first 12 characters of a SHA. Comments and headers are updated (plan.sh:40-44, deploy.sh:72-73). |
| N-C2 (minor) | fixed | The one-sbt checks are now `ps -axo pid,command \| grep '[j]ava.*sbt' >/dev/null` at run-bounded-pipeline.sh:433 and deploy.sh:314. Those were the only `ps \| grep -q` uses. I also removed every other `grep -q` pipeline: plan.sh:299-330 (5 uses), cleanup.sh:243, smoke-test.sh:270, and run-bounded-pipeline.sh:466 (the leftover @PLACEHOLDER@ check, which would have failed open). Left as they are: three `printf '%s' <short arg> \| grep -Eq` checks (run-bounded-pipeline.sh:212, 269, 270). Each writes a few bytes in one write, which finishes before grep can match, so SIGPIPE cannot occur. |
| N-C3 (minor) | fixed | run-bounded-pipeline.sh:392-416 adds `sc_jar_head`. It captures the output and exit code of head-object, clearing the ERR trap inside the `$(...)`. Only `An error occurred (404\|NotFound)` counts as absent. Any other error prints the CLI output and refuses with exit 2, and nothing is built or uploaded. Lines 443-452 re-check right before `aws s3 cp` and refuse unless the object is still absent, so an existing `artifacts/<sha>/<jar>` is never overwritten. I did not use `--if-none-match`: its CLI support is UNVERIFIED, and the refusal is the control. Header: :46-49. |
| N-C4 (minor) | fixed | workflow/main.tf:119 Comment now says: "Success, caught failures and refused input are recorded in the run-events queue; TIMED_OUT and ABORTED executions write no record." |
| A-R2 (info) | fixed | naming.tf:100-102 no longer claims the Step Functions role has task-definition scope. It notes that role has no ECS grant since IAM-2. |
| B-N4 (info) | fixed | roles_ecs.tf:222-246 has the line numbers re-read on 2026-11-12: S3Layout 125, 150, 168, 187, 216, 230; Loaders 831 and 608; NeptuneLoader 298 and 326; S3VectorsStore 340 (key) and 347 (write). I confirmed them with grep. The reviewer's numbers were right, and S3Layout's curatedTableKey and loadReportKey had also drifted (120 to 125, 229 to 230). |
| B-N5 (info) | fixed | roles_ecs.tf:238-245 labels the graph bucket for `graph/v1/vector-index/` as ASSUMED. The bucket comes from the `specBucket` constructor argument (S3VectorsStore.scala:72), and grep finds no production code that constructs it. storage-engineer confirms it in Phase 13. |
| B-N7 (info) | fixed | deploy.sh:275 and cleanup.sh:361 now cite the README section "State: local, backup after every apply, sticky names". |
| N-C5 (info) | fixed | README:509-524: the snapshot switch is set in step 1 together with `neptune_deletion_protection=false`, and step 2 keeps the step 1 values (Terraform semantics UNVERIFIED). Same note in course/variables.tf:292-294. |
| N-C6 (info) | fixed | README:196-198 now says the reminder prints on every exit after the cluster is found enabled, and not on a signal. The script header run-bounded-pipeline.sh:35-36 is aligned. |
| N-C7 (info) | fixed | run-bounded-pipeline.sh:280-291: the run id is generated after the preflight tool loop, which already lists `uuidgen`. |
| B-N3 (info) | fixed | README:235-242 records the UNVERIFIED `IsIdle` dependency on hadoop-engineer F4 in the C5-3 paragraph. |
| vectors/main.tf header (info) | fixed | vectors/main.tf:6-8 now says UNCHANGED only if the adapter's configured dimension equals var.dimension. |
| Not touched, per the brief | not changed | A-R5, A-R6, A-R7, B-N2, B-N6, S6-12, S6-13, the SNS topic for C5-3, F3, F4, F7, F8. |

COMMANDS RUN (all observed, offline):
- Read-only greps of scripts/, infra/terraform/ and modules/storage, modules/rag, modules/services, to check the cited line numbers.
- `terraform fmt -check -recursive infra/terraform`: FMT_EXIT=0 (pre-check).
- Synthetic bash tests in the scratchpad:
  - ERR-trap behaviour inside `$(...)` on bash 3.2.57. Without `trap - ERR`, the trap fired inside the substitution and the exit code became 1. With it, exit code 254 was kept and no trap fired.
  - The head-object classifier with a stubbed `aws`.
  - The tfvars `find` on synthetic directories.
  - The mask.
- `bash <scratchpad>/d2-verify.sh > /Users/roserobot456/Projects/scholar_chain/target/phase12-logs/d2-verify.log 2>&1`: RUNNER_EXIT=0.

VALIDATION RESULTS (from d2-verify.log):
- terraform version: Terraform v1.17.2, EXIT=0
- `terraform fmt -check -recursive`: EXIT=0
- `terraform init -backend=false`: "Terraform has been successfully initialized!", EXIT=0
- `terraform validate`: "Success! The configuration is valid.", EXIT=0
- `bash -n` and `shellcheck` on plan, deploy, rollback, smoke-test, run-bounded-pipeline and cleanup: EXIT=0 for all 12 checks
- `jq -n -r -f scripts/lib/plan-classify.jq --arg mode regex --arg neptune_token "" --arg vector_token ""`: printed the stateful-type regex, EXIT=0
- summary mode with the same three `--arg` inputs on `{"resource_changes":[]}`: "COUNTS create=0 update=0 delete=0 replace=0 / TERRAFORM-STYLE Plan: 0 to add, 0 to change, 0 to destroy. / REFUSE-COUNT 0", EXIT=0
- Mask test: I extracted `sc_mask_account` from EACH of the six scripts and ran it on 19 synthetic lines. All six gave identical output, for example:
  - `registry_id = "<account>" -> null`
  - `"registryId": "<account>",`
  - `AccountId: <account>`
  - `["<account>", '<account>']`
  - A 40-hex SHA (bare and quoted), a 64-hex sha256 (bare and quoted), `registry_id = "123456789012abcdef..."`, `account 123456789012abcdef...` and a run id were all unchanged. `"1234567890123"` (13 digits) was unchanged.
  - `id = "000011112222"` was masked. That is intended by the quoted rule.
- head-object classifier with stubbed aws: present gives present; a 404 gives absent; a 403 gives error rc=254; a network error gives error rc=255.
- tfvars find: the synthetic dirty directory found terraform.tfvars and x.auto.tfvars.json. The clean directory found nothing, and so did the real environments/course.

TEST RESULTS: none of the six scripts was executed end to end (they need AWS). No sbt was run, and no Scala or sbt file was touched.

ASSUMPTIONS (not observed):
- The AWS CLI 404 error text "An error occurred (404) when calling the HeadObject operation: Not Found" is UNVERIFIED offline. If the real text differs, the script refuses (fails closed).
- Terraform's destroy using snapshot settings stored in state (N-C5) is UNVERIFIED.
- Whether EMR nodes sign the AWS-owned bucket reads (A-R3) is UNVERIFIED.
- `IsIdle` semantics (B-N3) are UNVERIFIED.
- The quoted rule over-masks any quoted standalone 12-digit value, by design.
- Scratchpad files (not in the repository), under /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-rBLlWl/3617c689-1167-4056-9e4f-02cdb8734a10/scratchpad/: d2-verify.sh, mask-test.sh, mask-input.txt, jar-head-test.sh, tfroot/, tfroot-clean/.
- The scripts stay AUTHORED, NOT REGISTERED. The registry is factory-engineer's after human ratification.

RISKS:
- A-R3 changes an IAM policy (the EMR instance role gains GetObject on the ECR layer and AL2023 repository buckets). This is a security change for human review (docs/agents.md section 7).
- N-C3 is now stricter. If the operator profile lacks `s3:ListBucket` on the curated bucket, S3 answers 403 for a missing jar (UNVERIFIED), and the script refuses instead of building. The operator profile then needs ListBucket.
- N-C3 residual: two runs of the same commit in the seconds between the re-check and the upload are not excluded.
- Pre-existing and not in scope: on bash 3.2, the ERR trap runs inside an `if X="$(...)"` substitution under errtrace (observed in a synthetic test), so other `if X="$(cmd)"` sites, such as plan.sh:290, may print misleading FAIL lines on their normal false path. I removed the jar-check instance. The others are untouched.

MANUAL ACTION REQUIRED: none from this round beyond the existing human items: D1 residual acceptance, D11 principal confirmation, N3 and A-R3 bucket-list verification, the D10 EBS pre-check, the C5-3 SNS choice, and A-R6. No plan file exists, because no plan was authorized.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (no hook block occurred)
NEXT GATE: code-reviewer re-review of round 2 (S13), then any finding still open goes to the human (two-round limit).
