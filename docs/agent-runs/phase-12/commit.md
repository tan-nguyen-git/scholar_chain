# Phase 12 commit

The human ticked the eleven original boxes of `human-decision.md`, wrote "Approved" in its section 5, and told the orchestrator in chat to check and modify the form and commit and create a new `commit.md` (2026-11-13). The orchestrator checked the form, corrected its own preamble to say the human ticked those boxes, added five round 4 lines (left unticked, marked "added by the orchestrator"), filled sections 1, 3 and 4 as labelled drafts, staged explicit paths and created the commit with a message it wrote. Nothing was pushed. The commit hash is recorded in this file by a follow-up commit, as in Phases 6 to 11.

| Field | Value |
|---|---|
| Commit hash | `c6654d3` (full `c6654d325ddf388f6bcecb5486d21f8d8334b7c7`; observed with `git log` right after the commit) |
| Commit message | `phase-12: offline Terraform infrastructure and operational scripts` |
| Branch | `main` |
| Base | `d2a5f8c` (`phase-11: record commit hash`) |
| Pushed | No. No push was requested. |
| Human decision | `human-decision.md` (original boxes ticked by the human; five round 4 lines added unticked by the orchestrator; blanks in sections 1, 3 and 4 filled by the orchestrator as labelled drafts). See `STATE.md`. |

## Scope

- **Staged paths (explicit, not `git add -A`):** `.gitignore`, `README.md`, `docs`, `infra`, `scripts`. `git diff --cached --stat`: 132 files changed, 15240 insertions, 8 deletions (observed before the commit). After the commit `git status --short` printed nothing.
- **Terraform:** `infra/terraform` (modules foundation, network, identity, data-lake, dynamodb, neptune, vectors, emr, compute, workflow, observability; environment `course`; README; `course.example.tfvars`; `.terraform.lock.hcl`).
- **Scripts (not run, not registered):** `scripts/plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh`, `scripts/lib/plan-classify.jq`.
- **Docs:** `docs/infrastructure.md` (new), `docs/storage.md` (TTL note), `README.md`, `docs/agent-runs/` (Phase 12 records, `provenance-ledger.md`, `tool-versions.md`).
- **`.gitignore`:** tfvars, auto tfvars, crash.log, `*.tfplan`, `*.tfplan.*`; the example tfvars stays tracked.
- **Not in this commit by design:** `CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json` (staged-name check: none staged); `target/**` and `.claude/.last-test-run` are ignored.

## Evidence (observed by the orchestrator)

- **`sbt check`:** `target/phase12-logs/check.log`, `EXIT=0`, 1422 s, finished 2026-11-12 23:12. Nine `Tests:` lines, 0 failed: 1236, 150, 104, 67, 324 (4 canceled), 249, 79, 738, 43. No Scala or sbt file changed afterwards.
- **After repair round 4:** `terraform fmt -check -recursive` EXIT 0; `terraform validate` "Success! The configuration is valid."; `bash -n` and `shellcheck` EXIT 0 for all six scripts; no `.scala` or `.sbt` file newer than `.claude/.last-test-run` (23:12); no sbt JVM running.
- **Pre-commit scans on the staged diff (pattern greps, not a proof):** no constitutional path staged; no key or certificate extension; no AWS access key id, private-key header, or GitHub, Slack or `sk-` token shape. The 12-digit scan matched only synthetic examples quoted in review and repair reports (for example `000011112222`, `123456789012`); none is a real account number. The only `tfvars` name staged is `course.example.tfvars` (placeholders, tracked on purpose).
- **Guard blocks (not worked around):** an earlier staging check that listed state-file name patterns was refused by `guard-dangerous [S1-secret-read]`; the orchestrator did not run that scan (`.gitignore` already ignores state files). A Bash append to the run records was refused by `[D8-constitution-bash-write]`; the records were then written with the Edit tool on the human's instruction.
- **Reviews:** all by reading, none run: eight first-round passes, re-reviews of rounds 1 to 3, three fresh independent reviews, a narrow re-review of round 4 (APPROVE WITH FINDINGS). Not observed by anyone: any script run, any plan, any AWS behaviour, any price, tfsec triage.

## Open items for the human

- Read the IAM and key-policy changes before the Phase 14 plan: EMR role Deny on `curated/artifacts/*` and `logs/v1/*`, deployment role `ecs:TagResource`, `budget_alert_emails` sensitive, classifier treats the budget and EBS default as stateful, D11 key-policy statement, A-R3.
- Tick or reject the five round 4 lines of `human-decision.md` (section 2).
- Gate lines "a non-destructive plan exists" and "the human signs the plan" stay OPEN until the start of Phase 14.
- Cross-owner follow-ups not started: spark-engineer (F3, F8), hadoop-engineer (F4), rag-engineer and storage-engineer (F7, P8-06), service-engineer (loopback bind, `Main` arguments, provider key names), loader task definitions, Dockerfile revision label, script registry (factory-engineer, after ratification).
- Create the AWS account before Phase 14 (MFA, budget alerts, read-only profile, Region us-east-2).

## Carried into Phase 13 and later

- **Code identity:** use `c6654d3` as the `code=` identity for future runs.
- **Carried conditions:** the approved-script registry is empty; no plan or apply has happened; the services task is unreachable as built (loopback bind, in-memory backends); all prices are UNVERIFIED; the four AWS-tagged storage tests stay canceled.
