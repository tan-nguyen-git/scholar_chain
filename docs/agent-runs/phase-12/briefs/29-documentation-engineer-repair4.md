# Phase 12 repair round 4 brief (documentation-engineer)

Authorised by the human ("Yes, targeted repair", 2026-11-13). Findings: reports 24-26 (C-1, C-7, C-8, C-9, C-10) plus the changes made by infra-engineer in report 27. Write only README.md and docs/** that you own (docs/infrastructure.md, docs/storage.md; NOT docs/agents.md, docs/agent-runs/**, infra/terraform/README.md). Do not invent results; mark every AWS behaviour UNVERIFIED. Never write `rm`. Avoid the apply/destroy command words in Bash or Grep patterns; use Edit/Write for prose. A hook block is evidence: report it verbatim, do not rephrase or switch tools to reach the same result.

Tasks:
1. docs/infrastructure.md:127 and C-1: the 512 CPU row is no longer "smallest pairing"; match the corrected wording in infra/terraform/README.md and compute/variables.tf (512 is a JVM headroom assumption, not measured).
2. docs/infrastructure.md: reflect report 27 changes that it mentions: worst-case table Neptune/Fargate hours are ASSUMED (C-3); CPU/memory pair validation (C-2); raw 7-day noncurrent window (C-6); EMR instance role deny on `artifacts/*` and `logs/v1/*` (A3-1); deployment role `ecs:TagResource` (A3-3); `budget_alert_emails` sensitive (A3-4); scripts now pin the Terraform root and refuse plan dirs inside the repo outside target/ (B-03, A3-2); classifier additions (B-04, B-05, PROTECTION-REMOVED notice); services Main wires only in-memory backends (C-11); example placeholders now fail validation (C-5). Read infra/terraform/README.md and the scripts to state them exactly.
3. C-8: fix the identity module line range (docs/infrastructure.md:60, `environments/course/main.tf:44-83`; re-check against the file).
4. C-9: refresh the git-status line in docs/infrastructure.md:3 (current `git status --short`); root README.md: Phase 11 is committed (7e07e10, d2a5f8c), tool-versions.md is tracked and modified.
5. C-7: README.md:126 says cleanup is Phase 13; cleanup.sh was authored in Phase 12 (not run, not registered). Fix.
6. C-10: docs/storage.md:126 TTL statement: `expiresAt` is permitted on five tables per Operational.scala (QUERY_JOB, IDEMPOTENCY, EVIDENCE_INDEX added). Read the code, fix the sentence, and say in the report that storage-engineer should confirm.
7. Link check on the files you changed and replay any command you cite that needs no AWS.

Report contract: STATUS, OWNER, FILES MODIFIED, COMMANDS RUN with observed output, per-item table (fixed or disputed with file:line), ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED, BLOCKED-ON.
