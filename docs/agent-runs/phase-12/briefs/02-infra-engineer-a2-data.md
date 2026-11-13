# Phase 12 step a2 brief (infra-engineer)

Stage S14, owner infra-engineer. Base commit `d2a5f8c`. Written by the orchestrator 2026-11-12. Step a1 is done: read `reports/01-infra-engineer-a1-foundation.md` and reuse `infra/terraform/environments/course/naming.tf` and the identity module.

## Read first
`CLAUDE.md`, `docs/agents.md`, `.claude/agents/infra-engineer.md`, `docs/agent-runs/phase-12/STATE.md` (section "0.3 Application contract" has the names, keys, TTL attributes), `carried-constraints.md`, `prompt.md` sections 3.1, 7 and 8, spec lines 1784-1816 and 1863-1871, `docs/storage.md` sections 3 to 5, 7.4 and 9, `docs/embeddings.md`, and `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala` (names and grammars).

## Deliverable (a2 only): spec modules 4, 6, 7, 8 (OpenSearch is NOT deployed)
1. **Data lake**: raw, curated, graph and RAG buckets named by the config keys (plus artifact, log and report as prefixes of those buckets or separate buckets: state which and why). Versioning decision per bucket, SSE-KMS with the a1 key, public-access block, TLS-only policy, lifecycle rules (including cleanup of Spark checkpoint prefixes, finding B7, and abort of incomplete multipart uploads), explicit deletion safeguard: `force_destroy` only in the ephemeral `course` environment through a variable, documented persistent variant with protection. Glue only if used (it is not: say so).
2. **DynamoDB**: the eight operational tables with `pk` (S) and `sk` (S) only where the contract has a sort key, on-demand billing (justify), PITR decision per table, KMS, TTL on `expiresAt` only where permitted (REQUIRED on idempotency; never on run ledger, evidence bundle, artifact registry), deletion protection variable. The analytics serving table: resolve the name question (`scholarchain-course-analytics` vs the literal in docs/storage.md section 4) by reading the docs and config, state the decision and flag it for storage-engineer.
3. **Neptune**: Serverless, minimum capacity, behind `enable_neptune` default false (use `count`), subnet group on the private-data subnets, parameter groups, KMS, backup retention number with reason, deletion protection off only in ephemeral, wire `neptune_cluster_resource_id` into the identity module so the runtime read-only and loader grants become real when enabled. Numbers (min/max NCU) with a cost reason inside USD 25 total.
4. **S3 Vectors**: vector bucket and the five indexes (`researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`), dimension and distance metric as VARIABLES (Voyage `voyage-4-lite` is 256 dimensions, the Phase 7 manifest and `local-hash` use 1024; default must be stated and reasoned: carried-constraints section 3), COSINE, encryption, tags. Check that the pinned provider (`= 6.73.0`) has the resources via `terraform validate`; if it does not, report that verbatim and do not invent resources.
5. Wire the new modules into `environments/course/main.tf` and outputs (no secret-carrying outputs). Update `infra/terraform/README.md` for the new modules.

## Rules
- Never run `terraform plan`, `apply`, `destroy`, or any cloud call. `terraform init -backend=false` and `validate`, `fmt` are allowed. A blocked command is evidence: report it verbatim.
- No `*` in IAM actions/resources without a written reason. Names: no 12-digit token, no `amazonaws`; use data sources for account IDs.
- Every default capacity and retention has a number and a reason in a comment. Every stateful resource has an explicit lifecycle decision.
- Edit with Write/Edit only; no sed/python rewrites; no `rm`; literal absolute paths; avoid the words `.env`, `credentials`, `tfstate` in command text; quote globs in zsh. Never read `.terraform/` caches or state.
- Do not touch `scripts/`, `modules/**`, constitutional files, or `docs/agent-runs/**`. Do not run two Terraform processes at once. No sbt.
- Log fmt and validate to `/Users/roserobot456/Projects/scholar_chain/target/phase12-logs/a2-verify.log` with `EXIT=` lines (literal path).
- ONE final structured report at the very end (STATUS, files, commands run with real outcomes, decisions, assumptions vs observed, open items, BLOCKED-ON). Do not claim any command you did not run.
