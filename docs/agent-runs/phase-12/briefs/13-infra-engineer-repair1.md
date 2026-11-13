# Phase 12 step d, repair round 1: brief (infra-engineer)

Stage S14, owner infra-engineer. Written by the orchestrator 2026-11-12. The human answered "Yes, use defaults" (chat, 2026-11-12) to the eleven decisions of `review-findings.md` section A, using the defaults listed below.

## Read first
`CLAUDE.md`, `docs/agents.md`, `.claude/agents/infra-engineer.md`, `docs/agent-runs/phase-12/STATE.md`, `carried-constraints.md`, `review-findings.md` (your work list, section B), and the eight reviewer reports `reports/05` to `reports/12` (each finding has file, line, failing input, impact and a suggested fix). Reviewer findings are CLAIMS from reading: check each one against the code before changing anything. If a finding is wrong, say so with the file and line instead of changing code.

## Human decisions (defaults accepted)
- D1: remove the loader role from the deployment role's PassRole; rewrite the false "no data-plane permission" comments to say the deployment role can reach the runtime role and secrets indirectly through task definitions; record that residual in the README as an accepted residual for human acceptance.
- D2: validation requiring at least one explicit `deployment_trusted_principal_arns` entry (no account-root default).
- D3: Neptune gets its own protection and final-snapshot switch independent of `cleanup_mode`, a unique final-snapshot identifier, and a documented and script-supported off procedure. `apply_immediately` for the ephemeral cluster; no engine-version drift (`ignore_changes` or auto-upgrade off).
- D4: keep S3 Vectors indexes in Terraform; plan.sh REFUSES (not warns) on any `aws_s3vectors_index` or vector-bucket delete or replacement unless an explicit rebuild approval argument is given; correct the false comments and the `cleanup_mode` description.
- D5: keep local state (decision 4 stands) and document a state-backup step after every apply; make the `name_suffix` and `environment` sticky (plan.sh and cleanup.sh compare with the `names` output and refuse a mismatch) and refuse stateful replacements without a rebuild token.
- D6: the Neptune 8182 group-to-group rule is inside the accepted egress decision; fix the module header comments to say so.
- D7: leave the printed apply command text in scripts as is (they never execute it); keep the report honest about it.
- D8: analytics table name stays `scholarchain-course-analytics` with the override variable; add a regex `validation` to the variable; note in the README that spark-engineer must make the name settable (open cross-owner item, not yours).
- D9: treat the Voyage label as the baseline model and state that assumption in the README (open cross-owner item for rag-engineer and storage-engineer).
- D10: `manage_ebs_encryption_by_default` defaults to false; plan.sh prints a read-only pre-check hint; document it.
- D11: the S3 Vectors indexing principal: expose ONE root variable (single source), keep it marked UNVERIFIED and listed as a human action before apply.

## Work list
All of `review-findings.md` section B: majors first (IAM-1, IAM-2, N1 to N4, S3-1 to S3-3, C5-1, C5-3, C5-4, P8-01, S6-01, S6-02, F1, F2), then the minors, then record the info items (a line in the README limits section is enough). Notes:
- IAM-2: remove the unused states-role statements (RunJobFlow, AddTags, PassEmrRoles, loader tasks, unused managed rules); keep only what the state machine uses.
- F1, F2: derive the exact S3 prefixes from the application code named in the reviewer reports (ServiceComposition, AuditStage, ResultStore, S3Layout, Loaders, NeptuneLoader, S3VectorsStore, WorkBuilder, EmbeddingIdentityRegistry); read those files, do not copy the reviewer's list blindly.
- N4: loaders and embedding tasks: decide placement and state it (the human accepted the public-IP trade-off for the runtime task; use the same shape with an outbound-only group, or justify interface endpoints with cost). No loader task definition is required in this round.
- C5-1: tie the EMR interface endpoint's cost to reality (document the true lifetime, add a reminder to set enable variables back to false on every path of run-bounded-pipeline.sh); C5-3: add an independent bound (alarm on cluster age or idle state with an action variable, and document the Step Functions timeout behaviour as UNVERIFIED); C5-4: lower DynamoDB default ceilings (reason and number), recompute README rows including reads; P8-01: recompute the worst-case table per execution and per cluster from the actual bounds, label it an estimate with UNVERIFIED prices.
- S6-01: release from the Terraform-managed revision (export its ARN; ARN only) or refuse on a defined diff; S6-02: build or checksum the jar and record the sha256 in provenance; F5 jar path `target/modules/<projectId>`; F6 rename script variables to a non-reserved prefix `SC_OPS_`; S6-04 mask only account-ID contexts; S6-07 one shared stateful regex.
- Cost numbers in README and comments: every price stays marked UNVERIFIED.
- Hard limits unchanged: no plan, no cloud call, no apply or destroy, no secret values.

## Rules
- Never run `terraform plan`, `apply`, `destroy` or any cloud call. Allowed: `terraform fmt`, `terraform init -backend=false`, `terraform validate`, `bash -n`, `shellcheck`. A hook block is evidence: report it verbatim and do NOT retry the same result with another tool; return BLOCKED-ON.
- Write with the Write and Edit tools only at literal absolute paths. No shell loops that write files, no `$VAR` write targets, no `rm`, no sed or python rewrites. Avoid the words `.env`, `credentials`, `tfstate` and the apply/destroy command words in Bash or Grep patterns.
- Do not touch `modules/**`, `.gitignore` (build-engineer), constitutional files or `docs/agent-runs/**`. Do not register scripts.
- One Terraform process at a time. No sbt. Log fmt, validate, `bash -n` and shellcheck to `/Users/roserobot456/Projects/scholar_chain/target/phase12-logs/d1-verify.log` with `EXIT=` lines, after your last edit.
- ONE final structured report: STATUS; a table with one row per finding id (fixed / recorded as accepted limit / disputed with evidence / deferred to another owner, with file and line of the change); commands run with real outcomes; assumptions versus observed; anything you could not do and why; BLOCKED-ON. Do not claim any command you did not run. Do not claim a finding fixed without naming the change.
