# Report 32: tfsec triage (infra-engineer) and its review (code-reviewer), assembled by the orchestrator

Date 2026-11-15. Closes Phase 13 human decision 9 (tfsec triage) and review-findings R1-N11.

## Triage (infra-engineer, STATUS COMPLETE)
Deliverable: `infra/terraform/TFSEC-TRIAGE.md`. Change: seven `#tfsec:ignore:<rule>` comment lines above `aws_s3_bucket.this` in `infra/terraform/modules/data-lake/main.tf` (10 added lines, comments only). tfsec v1.28.14, command per module `tfsec <module> --no-colour --no-module-downloads --format json --soft-fail` (same flags as `scripts/check.sh`).
- ORCHESTRATOR-OBSERVED (2026-11-15, own rerun): per-module results after the change: data-lake MEDIUM=8, dynamodb MEDIUM=6, compute LOW=1, identity HIGH=1, network MEDIUM=1 (17 in total); `terraform fmt -check -recursive infra/terraform` exit 0; `git diff` of `main.tf` is the ten comment lines only. The "before" count of 45 (data-lake 36, dynamodb 6, compute 1, identity 1, network 1) is agent-reported and consistent with test-engineer's earlier figure.
- Agent-reported only: `terraform init -backend=false -lockfile=readonly` and `terraform validate` Success; no plan was run, so "no plan effect" is reasoned.
- Decisions: 28 data-lake findings (24 HIGH) silenced as false positives (tfsec cannot follow `for_each` links), 13 accepted with reasons (S3 access logging x4, DynamoDB PITR x6, VPC flow logs, Container Insights, identity AVD-AWS-0057), versioning x4 left visible.
- Left HIGH and accepted: identity AVD-AWS-0057, statement `VendedLogDelivery` (`roles_workflow.tf` 75-94, `Resource "*"`; `logs:PutResourcePolicy` is the widest part, already IAM-8). The "no resource-level permissions" reason is UNVERIFIED against AWS documentation.
- tfsec cannot scan `environments/course` (`check` block at `naming.tf:150`), so the root is unscanned.
- Hook block (agent-reported): D8 fail-closed on two redirect targets using shell variables; not retried; the agent rescanned with pipes.

## Review (code-reviewer, read-only, APPROVE WITH FINDINGS; claims from reading, tfsec not run by the reviewer)
- The key claim holds: all four buckets come from one `aws_s3_bucket.this` over `local.roles`; the public-access block (four literal `true` flags), KMS encryption (`aws:kms`, bucket keys) and the TLS-only policy (`DenyInsecureTransport`) use the same `for_each` with no per-bucket conditional; one module call without `count`. The ignores hide no real gap.
- Ignore placement valid (directly above the resource); only the seven rules are silenced; versioning and logging stay visible.
- Residual (low): the ignores are static; if the public-access or encryption resources are later removed or made conditional, tfsec stays silent.
- Identity 0057: acceptance supported by the file's comments; no cheap scoping fix found; optional hardening: split `PutResourcePolicy` into its own statement (no permission change).
- Other rows match the code (DynamoDB PITR only on the three audit tables, `containerInsights = disabled`, no VPC flow log resource).
- Medium, informational: the root module is unscanned.
- Recommendation: commit as is. Optional one-line note in the data-lake comment: re-examine the ignores if those resources change (not done; the orchestrator does not edit infra-engineer files).

## Carried (not done)
The optional comment note; the optional split of `PutResourcePolicy`; a root-module scan once tfsec can parse the `check` block; AWS-doc check of the vended-log-delivery actions.
