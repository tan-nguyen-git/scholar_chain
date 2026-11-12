# Phase 11 commit

The human ticked every box of `human-decision.md` and told the orchestrator in chat to fill the remaining gaps and commit ("check the human decision fill all the gap and then commit fill commit -m", 2026-11-11). The orchestrator filled the remaining blanks of `human-decision.md` (it changed no tick), staged explicit paths and created the commit with a message it wrote. Nothing was pushed. The commit hash is recorded in this file by a follow-up commit, as in Phases 6 to 10.

| Field | Value |
|---|---|
| Commit hash | `7e07e10` (full `7e07e103b304b9d27ca279f95a025f15c2aa2c9b`; observed with `git log` and `git show` right after the commit) |
| Commit message | `phase-11: adversarial tests, repairs and full repository review` |
| Branch | `main` |
| Base | `5a6f4cc` (`docs: root README, spec-named agent-run evidence, Phase 11 prompt`) |
| Pushed | No. No push was requested. |
| Human decision | `human-decision.md` (all boxes ticked by the human; blanks filled by the orchestrator at the human's instruction). See `STATE.md` decisions 1 to 17. |

## Scope

- **Staged paths (explicit, not `git add -A`):** `modules`, `tests`, `docs`, `README.md`. `git diff --cached --stat`: 109 files changed, 9482 insertions, 224 deletions (observed before the commit). After the commit `git status --short` printed nothing.
- **Production code (30 files under `modules/`):** core (config messages), storage (index spec key, load count check, name check), rag (gap texts, budget omission, answer rule), services (Pekko logging keys, request fingerprint), hadoop (record reader, dataset and version arguments), entity-resolution (disputed ORCID, chained members). Details: `repairs.md`.
- **Tests:** 15 new specs under `tests/adversarial` (85 new tests across steps a, e and e2 as recorded in the reports) and the module tests the owners edited (`ConfigSpec`, `S3ObjectStoreSpec`, `RepairR3Spec`, `RepairR5Spec`).
- **Docs:** `docs/adversarial-testing.md` (new), `docs/storage.md`, `docs/services.md`, `docs/runtime-agents.md`, `docs/hadoop-jobs.md`, `docs/entity-resolution.md`, `docs/spark-jobs.md`, `README.md`, and `docs/agent-runs/` (Phase 11 records, `phase-NN/evidence-index.md` for phases 0 to 11, `provenance-ledger.md`, `tool-versions.md`, `evidence-audit.md`).
- **Not in this commit by design:** `CLAUDE.md`, `docs/agents.md`, `.claude/**` (including the gitignored `.claude/settings.local.json`), `.mcp.json` (staged-name check: none staged); `target/**` and `.claude/.last-test-run` are ignored.

## Evidence (observed by the orchestrator)

- **`sbt check`:** `target/phase11-logs/check.log`, `EXIT=0`, 1611 s, finished 2026-11-11 22:45. Nine `Tests:` lines, 0 failed: 1236, 150, 104, 67, 324 (4 canceled, AWS-tagged), 249, 79, 738, 43 (2990 succeeded). The project mapping is inferred from the `build.sbt` run order. 0 `[error]`, 0 `[warn]`, 0 `*** FAILED ***`. Excerpts: `command-output.md`.
- **Stale-marker check before staging:** no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/`, `datasets/` or `build.sbt` was newer than `.claude/.last-test-run` (22:45), and no sbt JVM was running.
- **Secret scan (pattern grep, not a proof):** the staged added lines were grepped for AWS access key ids (the two published example ids excluded), private-key headers and GitHub, Slack and `sk-` token shapes: no hit. A scan of the staged names for `.pem`, `.p12`, `.pfx`, `.jks`: none. **A guard block:** the orchestrator's first staging command also contained a filename scan written with the words the secret-read guard matches; the guard refused it (`guard-dangerous [S1-secret-read]`, "the request references a .env file, key, credential store, Terraform state, or secret directory"), and the orchestrator did not run that scan; it ran the extension and token-shape scans above instead.
- **Reviews:** first round A to F REQUEST_CHANGES; repair review G1 and G2 APPROVE WITH FINDINGS, all by reading. Not reviewed by a code-reviewer: the e2 test changes and the docs diff.

## Open items and deviations for the human

- **F-1:** `.claude/settings.local.json` still allowed `git apply *`, `python3 -I -` and a `grep -nE` entry when last read (before this commit). Decision 10: the human removes them.
- **Deviations accepted:** B1 provenance-only spec conflict is a no-op (decision 15); A-3 chained members flagged, not prevented; G2-1 limit (decision 14); G1-1 naming rule (decision 16).
- **Open question:** whether `version=` should also be required for `dblp-extract` and the downstream jobs.
- **Not exercised:** real AWS, Neptune, DynamoDB, S3 Vectors, a hosted language model, a full DBLP release; the four AWS-tagged storage tests stay canceled; the effect of the A-2 and A-3 changes on the 1k, 10k and 50k cohorts.
- **Draft:** `provenance-ledger.md` (phases 0 to 8 UNKNOWN).

## Carried into Phase 12 and later

- **Code identity:** use `7e07e10` as the `code=` identity for future runs.
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated (identity confidence UNCALIBRATED); the approved-script registry is empty; no Terraform exists yet (Phase 12); Terraform naming must avoid 12-digit tokens and `amazonaws` in resource names (decision 16); AWS CLI and Terraform are not installed on this machine.
