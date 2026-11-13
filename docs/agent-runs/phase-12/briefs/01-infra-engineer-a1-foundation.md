# Phase 12 step a1 brief (infra-engineer)

Stage S14, owner infra-engineer. Base commit `d2a5f8c`. Written by the orchestrator 2026-11-12.

## Read first
`CLAUDE.md`, `docs/agents.md`, `.claude/agents/infra-engineer.md`, `docs/agent-runs/phase-12/STATE.md`, `carried-constraints.md`, `prompt.md` sections 3.1, 7 and 8, spec lines 1748-1871 (`../scholar_chain_spec.md`).

## Deliverable (a1 only)
Under `infra/terraform`: spec modules 1 to 3.
1. **Foundation**: pinned Terraform (`>= 1.17` is installed: v1.17.2) and pinned AWS provider versions, required tags, budget resource with alert thresholds USD 10, 15 and 20 against a USD 25 total ceiling (the ceiling is not AWS-enforced; say so), remote state design documented only (no backend created).
2. **Network**: one Region variable, value `us-east-2`. VPC in two AZs, private application and data subnets, public subnets. Decided shape: NO NAT. Gateway endpoints for S3 and DynamoDB. One public-subnet Fargate task with a public IP for Anthropic and Voyage HTTPS calls: its security group has no inbound rules and outbound 443 only. Data stores stay private. Security groups chained by role. State the exposure trade-off of the public-IP task in your report.
3. **Identity and encryption**: least-privilege roles for ECS task, EMR, Step Functions, loaders and runtime readers, separate runtime and deployment permissions; KMS; Secrets Manager records for the Anthropic and Voyage API keys created WITHOUT values (ARN only); optional Bedrock permissions behind a variable defaulting to false.

Environment `course` (ephemeral) with a documented persistent variant (not created). Offline authoring: no AWS account or profile.

## Rules
- Never run `terraform apply`, `destroy`, or any cloud call. `terraform init` may need provider download; if `init` or `validate` is blocked or fails, report it verbatim as evidence; do not route around it. `terraform plan` is NOT approved.
- No `*` in IAM actions or resources without a written reason. Every output that could carry a secret is sensitive or absent. No 12-digit token or `amazonaws` in any resource name; account IDs via data sources.
- Every default has a number and a reason in a comment. Every stateful resource has an explicit lifecycle decision.
- Edit with Write/Edit only; no sed/python rewrites; no `rm`; literal absolute paths; no `$VAR` write targets; avoid words such as `.env`, `credentials`, `tfstate` in command text. Never read `.terraform/` caches or state.
- Do not touch `scripts/`, `modules/**`, constitutional files, or `docs/agent-runs/**`.
- Run `terraform fmt -check -recursive` and `terraform validate` in `infra/terraform` environment directory; paste the real output. Do not run two Terraform processes at once. No sbt.
- Send ONE final structured report at the very end (STATUS, files, commands run with real outcomes, trade-offs, open items, BLOCKED-ON). Separate observed output from assumptions. Do not claim any command you did not run.
