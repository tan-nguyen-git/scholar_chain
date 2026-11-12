# Phase 10 commit

The human ticked every box of `human-decision.md` and wrote "Approved", then told the orchestrator in chat to add the date and commit ("add date then commit it", 2026-11-11). The orchestrator changed no tick, added the date, assembled `reports/` (17 files: 16 subagent handbacks verbatim and one plain closing statement) and created the commit. Nothing was pushed. The commit hash is recorded in a follow-up commit, as in Phases 6 to 9.

| Field | Value |
|---|---|
| Commit hash | `52eaa35` *(recorded by the orchestrator in the follow-up commit)* |
| Commit message | `phase-10: RESTful microservices over the runtime` |
| Branch | `main` |
| Base | `c160087` (`phase-09: finalize report; add phase-10 work order and blank decision form`) |
| Pushed | No. No push is requested. |
| Human decision | "Approved" in `human-decision.md`; permission to date and commit given in chat, 2026-11-11. See `STATE.md` decisions 1-18. |

## Scope

- **Build and dependencies:** `project/dependency-ledger.properties` (`pekko.version=1.7.1`, `pekko.http.version=1.3.0`), `build.sbt` (six Pekko lines in `services`, versions from the ledger), `reports/dependencies/phase-10-services-http.md`.
- **core (domain-engineer):** `model/QueryJobs.scala` (`QueryJob`, `IdempotencyRecord`, `EvidenceIndex`), three `OperationalTable` cases and three store ports, `IdKind.Job` and `IdempotencyKey`, config version 3 (six new keys), `VerificationReport` and `QueryAudit` schema version 2 (shown action, `shownTextHash`, `shownOrdinal`, per-claim `claims`), goldens v1 additions and `golden/v2/`, contract tests.
- **storage (storage-engineer):** DynamoDB-shaped adapters for the three tables, read-back verification on all eight operational stores, `LocalDynamoDbClient` and `LocalObjectStore` (memory-only), tests.
- **rag (rag-engineer):** `ClaimVerifier.settle` and the shown action, `AuditStage` (per-claim entries, evidence index written between bundle and audit, `indexPersisted`), `AnswerComposer` notes by status, verifier and audit labels `rag-verify-v3` and `rag-audit-v2`, tests.
- **services (service-engineer), new module tree `modules/services/src`:** routes for query, jobs, evidence, graph nodes and neighbours, explain, `/healthz`, `/readyz`, `/metrics`; typed errors with request and trace ids (including parser-level via `TypedParsingErrorHandler`); bearer-token auth; idempotency; job lifecycle; permit-based circuit breaker and bounded pools; composition root and local `Main`; 79 tests; 15 example JSON files.
- **tests (test-engineer):** repaired six Phase 9 specs for schema v2; new end-to-end, required-cases, example-contract, store-contract, HTTP and socket adversarial and review-fix specs (45 + 10 tests).
- **Documentation:** `docs/services.md` (new), updates to `docs/runtime-agents.md` and `docs/storage.md`, and the Phase 10 run records (`STATE.md`, `human-decision.md`, `commit.md`, `reports/`).
- **Not in this commit by design:** `.claude/**`, `CLAUDE.md`, `docs/agents.md`, `.mcp.json` (all unchanged; checked with `git status`). `.claude/.last-test-run` and `target/**` are ignored. The empty directories under `modules/services` (`datasets`, `tests`) hold no file and git does not track them.

## Evidence (observed by the orchestrator in `target/phase10-logs/check.log`)

- **`sbt check`:** the one full check, `EXIT=0`, 1418 s, finished 2026-11-11 18:38. Nine `Tests:` summaries, 0 failed: 1228, 150, 104, 67, 324 (4 canceled, AWS-tagged), 249, 79, 653, 43 (2897 succeeded in all). The project mapping is inferred from the `build.sbt` run order and earlier per-project counts. No `[error]` lines. `markTestRun` wrote the marker (line 3666).
- **Reviews (read-only, by reading):** #1 and #2 APPROVE WITH FINDINGS, no blocking item. M1-M5 and L1-L3 of review #1 were fixed and re-reviewed; the rest are recorded as limits (decision 18; `docs/services.md` section 17).
- **Gate failure found and fixed:** the real-socket test for parser-level trace ids failed once (`cross-module.log`, 642 succeeded, 1 failed), the fix passed unchanged (`cross-module-socket.log`).
- **Stale-marker check (orchestrator, immediately before staging):** no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/`, `datasets/` or `build.sbt` is newer than `.claude/.last-test-run` (18:38), and no sbt JVM was running.
- **Staging:** paths staged explicitly (`build.sbt`, `project/dependency-ledger.properties`, `modules/core`, `modules/storage`, `modules/rag`, `modules/services`, `tests`, `reports/dependencies`, `docs/services.md`, `docs/runtime-agents.md`, `docs/storage.md`, `docs/agent-runs/phase-10`), not `git add -A`.
- **Staged:** 132 files, 19010 insertions, 293 deletions (`git diff --cached --stat`).
- **Secret scan (orchestrator):** the staged added lines were grepped for AWS access key ids, private-key headers and GitHub, Slack, `sk-` and bearer-token-shaped strings: no hit. A filename-pattern scan of the staged names (env, pem, key, credential, secret) also found none. This is a pattern grep, not a proof.

## Open items and deviations for the human

- **Deviations accepted (decision 13):** the idempotency record stores no status field; schema version 2 for `VerificationReport` and `QueryAudit`; configuration version 3; the idempotency key hash is unsalted SHA-256 (keys must be UUID-like).
- **Limits (decision 18):** Pekko HTTP 1.3.0 parser gaps with the loopback-only bind as the real control; vulnerability review INCOMPLETE (OSV only); review #2 MEDIUM-1 and MEDIUM-2 and LOW-1 to LOW-8; review #1 L4 and L6.
- **Not exercised:** real AWS, Neptune, DynamoDB, S3 Vectors and a language model; the packaged jar and Docker start-up; `Main` against a real export; the four AWS-tagged storage tests stay canceled.
- **Not edited, to keep the marker fresh:** the stale comment in `ServiceSettings.scala` lines 89-92 and the unused `ApiErrorCode.InvalidHeader`.
- **Guard follow-up diff:** deferred again (decision 9).

## Process episodes for the human (rule 16.4)

Recorded, not judged by the orchestrator. The full list is in `human-decision.md` (open findings and carried items). In short: a `$S` redirect block (guard D8) in dependency-updater's session, a refused `rm -f /dev/null` in service-engineer's session, formatter-hook and `sleep` blocks, and the orchestrator's `sed -i` and Python edits of its own run records and `reports/` folder.

## Carried into Phase 11 and later

- **Code identity:** use the Phase 10 commit hash as the `code=` identity for future runs.
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated, so identity confidence is UNCALIBRATED; the approved-script registry is empty; no Terraform exists yet (Phase 12).
