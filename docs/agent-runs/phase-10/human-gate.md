# Phase 10 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Gates (spec lines 1654-1659, plus CLAUDE.md)

Evidence below is what the orchestrator observed or what an agent reported, labelled as such. The human ticked these boxes.
- [x] Routes do not embed retrieval algorithms. Evidence: code review #1 read `ApiRoutes.scala` and found routes only authenticate, validate and call services, and graph reads use only named `GraphRead.of` templates (reviewer's reading, nothing executed). Orchestrator grep: no Hadoop, Spark or entity-resolution import in `modules/services/src`; `services` depends on core, storage and rag only (`build.sbt`).
- [x] Error responses include trace IDs. Evidence: every error path carries `X-Request-Id`, `X-Trace-Id` and a typed body (review #1 and #2 read the code). The one real gap (parser-level 414, 431 and NUL-in-path rejections) was found by a real-socket gate test, failed in `cross-module.log` (642 succeeded, 1 failed), was fixed by `TypedParsingErrorHandler` (decision 16), and passes unchanged: `cross-module-socket.log` 5 succeeded, 0 failed, EXIT=0, and in the full check.
- [x] Health checks do not expose secrets. Evidence: `/healthz` calls no dependency; `/readyz` shows check names and states only; `/metrics` needs the read scope and uses fixed labels (review #1 by reading). Tests `ServiceHttpAdversarialSpec` ("/healthz calls nothing during a full outage; /readyz and /metrics hold no secret or user text") passed in `cross-module-rerun.log` and `check.log`. Orchestrator grep of `docs/services.md` found no token value.
- [x] Request and response examples match contract tests. Evidence: 15 example JSON files under `modules/services/src/test/resources/examples/`; `ContractExamplesSpec` (services) and `ServiceExamplesContractSpec` (4 tests, `tests/contracts`) decode each file with the production codecs, compare the structure with live bodies, and fail on an example without a contract (agent-reported and reviewer-read; the specs passed in `check.log`).
- [x] At least one end-to-end API test reaches an evidence-backed answer using bouxded fixtures. Evidence: `ServiceApiEndToEndSpec` (3 tests) runs `POST /v1/query` to job, result, every `GET /v1/evidence/{id}` link and `GET /v1/explain/{queryId}` on the known graph, with expected values derived from the hand-drawn graph (review #1 by reading); `ServiceRequiredCasesSpec` (14 tests) covers the ten spec-required cases. All passed in `check.log`. They run on fakes and the local rule model, with test stand-ins for `COAUTHORS_OF_RESEARCHER` and `SHORTEST_COAUTHOR_PATH`.
- [x] `sbt check` passes. Evidence (observed by the orchestrator in `target/phase10-logs/check.log`): nine `Tests:` summaries, 0 failed (1228, 150, 104, 67, 324 with 4 canceled AWS-tagged, 249, 79, 653, 43; project mapping from the `build.sbt` run order), 2897 succeeded in all, no `[error]` lines, `markTestRun: wrote .claude/.last-test-run` (line 3666), `EXIT=0`, 1418 s, finished 2026-11-11 18:38. No source, build or test file is newer than the marker (orchestrator `find`, after the docs and reports were written).
- [x] Code review returns APPROVE. Evidence: review #1 and review #2 both returned APPROVE WITH FINDINGS with no blocking item (`reports/12-*`, `reports/14-*`). Both were by reading; the reviewers ran nothing. The findings of review #1 (M1-M5, L1-L3) were fixed (`reports/13-*`, `services-review-fix.log` 79 succeeded) and re-reviewed by review #2; the rest are recorded as limits (decision 18).

### From `commit.md`: Scope

- **Build and dependencies:** `project/dependency-ledger.properties` (`pekko.version=1.7.1`, `pekko.http.version=1.3.0`), `build.sbt` (six Pekko lines in `services`, versions from the ledger), `reports/dependencies/phase-10-services-http.md`.
- **core (domain-engineer):** `model/QueryJobs.scala` (`QueryJob`, `IdempotencyRecord`, `EvidenceIndex`), three `OperationalTable` cases and three store ports, `IdKind.Job` and `IdempotencyKey`, config version 3 (six new keys), `VerificationReport` and `QueryAudit` schema version 2 (shown action, `shownTextHash`, `shownOrdinal`, per-claim `claims`), goldens v1 additions and `golden/v2/`, contract tests.
- **storage (storage-engineer):** DynamoDB-shaped adapters for the three tables, read-back verification on all eight operational stores, `LocalDynamoDbClient` and `LocalObjectStore` (memory-only), tests.
- **rag (rag-engineer):** `ClaimVerifier.settle` and the shown action, `AuditStage` (per-claim entries, evidence index written between bundle and audit, `indexPersisted`), `AnswerComposer` notes by status, verifier and audit labels `rag-verify-v3` and `rag-audit-v2`, tests.
- **services (service-engineer), new module tree `modules/services/src`:** routes for query, jobs, evidence, graph nodes and neighbours, explain, `/healthz`, `/readyz`, `/metrics`; typed errors with request and trace ids (including parser-level via `TypedParsingErrorHandler`); bearer-token auth; idempotency; job lifecycle; permit-based circuit breaker and bounded pools; composition root and local `Main`; 79 tests; 15 example JSON files.
- **tests (test-engineer):** repaired six Phase 9 specs for schema v2; new end-to-end, required-cases, example-contract, store-contract, HTTP and socket adversarial and review-fix specs (45 + 10 tests).
- **Documentation:** `docs/services.md` (new), updates to `docs/runtime-agents.md` and `docs/storage.md`, and the Phase 10 run records (`STATE.md`, `human-decision.md`, `commit.md`, `reports/`).
- **Not in this commit by design:** `.claude/**`, `CLAUDE.md`, `docs/agents.md`, `.mcp.json` (all unchanged; checked with `git status`). `.claude/.last-test-run` and `target/**` are ignored. The empty directories under `modules/services` (`datasets`, `tests`) hold no file and git does not track them.

### From `commit.md`: Evidence (observed by the orchestrator in `target/phase10-logs/check.log`)

- **`sbt check`:** the one full check, `EXIT=0`, 1418 s, finished 2026-11-11 18:38. Nine `Tests:` summaries, 0 failed: 1228, 150, 104, 67, 324 (4 canceled, AWS-tagged), 249, 79, 653, 43 (2897 succeeded in all). The project mapping is inferred from the `build.sbt` run order and earlier per-project counts. No `[error]` lines. `markTestRun` wrote the marker (line 3666).
- **Reviews (read-only, by reading):** #1 and #2 APPROVE WITH FINDINGS, no blocking item. M1-M5 and L1-L3 of review #1 were fixed and re-reviewed; the rest are recorded as limits (decision 18; `docs/services.md` section 17).
- **Gate failure found and fixed:** the real-socket test for parser-level trace ids failed once (`cross-module.log`, 642 succeeded, 1 failed), the fix passed unchanged (`cross-module-socket.log`).
- **Stale-marker check (orchestrator, immediately before staging):** no `.scala` or `.sbt` file under `modules/`, `tests/`, `project/`, `datasets/` or `build.sbt` is newer than `.claude/.last-test-run` (18:38), and no sbt JVM was running.
- **Staging:** paths staged explicitly (`build.sbt`, `project/dependency-ledger.properties`, `modules/core`, `modules/storage`, `modules/rag`, `modules/services`, `tests`, `reports/dependencies`, `docs/services.md`, `docs/runtime-agents.md`, `docs/storage.md`, `docs/agent-runs/phase-10`), not `git add -A`.
- **Staged:** 132 files, 19010 insertions, 293 deletions (`git diff --cached --stat`).
- **Secret scan (orchestrator):** the staged added lines were grepped for AWS access key ids, private-key headers and GitHub, Slack, `sk-` and bearer-token-shaped strings: no hit. A filename-pattern scan of the staged names (env, pem, key, credential, secret) also found none. This is a pattern grep, not a proof.

## 2. What was accepted or rejected

### From `human-decision.md`: Section 5 decisions (the human's answers are recorded verbatim in `STATE.md`)

- [x] 1 HTTP stack: "Mainstream library (Recommended)". Apache Pekko 1.7.1 with Pekko HTTP 1.3.0, chosen and vetted by dependency-updater (`reports/01-*`), wired by build-engineer (`reports/02-*`). Decision 11 (Pekko HTTP 1.3.0 rather than 1.4.2) and decision 12 (vulnerability review accepted as incomplete: OSV lookup only, no scanner) followed from that report.
- [x] 2 Authentication and authorization: "Static bearer token (Recommended)". Two scopes, query (implies read) and read. The token VALUES come only from environment variables; the NAMES `SC_API_QUERY_TOKEN` and `SC_API_READ_TOKEN` stay services constants (decision 14, "Keep constants (Recommended)", no config v4).
- [x] 3 Job and idempotency state: "New core records + ports (Recommended)". `QueryJob`, `IdempotencyRecord`, `EvidenceIndex` and three stores in core, DynamoDB-shaped adapters in storage (decision 13 accepted the deviations: no stored status on the idempotency record, schema v2 and config v3 bumps, unsalted key hash).
- [x] 4 Evidence lookup: "Via persisted bundle (Recommended)". A separate `EvidenceIndex` table maps an evidence id to its bundle.
- [x] 5 Synchronous vs asynchronous query: "Sync under budget (Recommended)". `operations.synchronousDeadlineMs`, otherwise 202 with a job reference.
- [x] 6 Close L3/N1 now: "Do it first (Recommended)". `VerificationReport` and `QueryAudit` moved to schema version 2; the persisted action is the shown action; a hash of the rendered text and per-claim entries are persisted.
- [x] 7 Circuit breaker and retry policy: "Small in-module breaker (Recommended)". Reworked after review #1 (decision 17, "Fix M1-M5 + L1-L3 (Recommended)").
- [x] 8 S3 Vectors limits and filter wire form (human confirms before any cloud write): "Accept all (Recommended)". Phase 10 is local only and contacted no cloud service; it stays a human-manual check before any cloud write.
- [x] 9 Guard follow-up diff now or later: "Accept all (Recommended)", i.e. deferred again.
- [x] 10 Parallel Phase 12: "Accept all (Recommended)", i.e. no parallel session.

Further human decisions made during the phase (all in `STATE.md`): 13 accept the core deviations and start step c; 14 token names stay constants; 15 add a main-scope local object store so `Main` can start; 16 parser-level HTTP errors fixed in services; 17 fix review findings M1-M5 and L1-L3; 18 record the review #2 findings as limits and document the retry-signal wording (LOW-3) only.

### From `human-decision.md`: Decision and ratification

- Approved (the human, 2026-11-11). The human wrote "Approved" and, in chat, told the orchestrator to add the date and commit ("add date then commit it"); the date is the local date of that instruction, 2026-11-11. The commit is described in `commit.md`.

## 3. Manual changes

### From `commit.md / human-decision.md`: Process episodes for the human (rule 16.4)

Recorded, not judged by the orchestrator. The full list is in `human-decision.md` (open findings and carried items). In short: a `$S` redirect block (guard D8) in dependency-updater's session, a refused `rm -f /dev/null` in service-engineer's session, formatter-hook and `sleep` blocks, and the orchestrator's `sed -i` and Python edits of its own run records and `reports/` folder.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Carried from Phase 9 (human to judge)

- [x] Process episodes recorded in `phase-09/commit.md` (Python-in-Bash rewrite, `rm` of four untracked files, failed `docs/agents.md` edit): ticked by the human; no separate text given.
- [x] Deviation L3 accepted in Phase 9 (decision 17): still acceptable for the API? Ticked by the human; no separate text given. Evidence: decision 6 closed it in Phase 10. Core now permits KEPT, WEAKENED or REMOVED for a VERIFIED claim, the persisted action is the shown action, and rag test `ShownActionPersistenceSpec` (12 tests, passed in `rag.log`, 249 succeeded) and the cross-module repairs cover it. Phase 9 data in the older schema v1 is refused by the new validators; no v1 data was ever persisted outside local runs (agent-reported).

### From `human-decision.md / commit.md`: Open findings and carried items

Recorded as limits and deployment preconditions in `docs/services.md` section 17 (decision 18). All are by the reviewers' reading; none was executed.
- Pekko HTTP 1.3.0 lacks the 1.4.x parser fixes (chunk trailers, chunk-size whitespace, Transfer-Encoding); chunked refusal is route-level only; the real control today is the loopback-only bind (M6). The vulnerability review is INCOMPLETE (OSV only, decision 12).
- Review #2: MEDIUM-1 job-deadline handler does blocking store I/O on the single timer thread; MEDIUM-2 abandoned calls count as breaker failures, and five sequential unauthenticated `/readyz` calls against a slow downstream can open its breaker; LOW-1 timing window that can flake some tests; LOW-2 metric `scholarchain_workflow_refusals_total` is never updated; LOW-3 retry signals when an Idempotency-Key is already spent (documented only); LOW-4 breaker counter edge cases; LOW-5 shutdown-only edge; LOW-6 test strength (a cross-module L1 test is caught by an older check, the explain assertion accepts 200 or 404, the M5 audit-object variant fails all puts); LOW-7 M5 fails closed only for ANSWERED; LOW-8 `textPointer` is an `s3://` URI by design.
- Review #1 items not fixed: L4 audit and result objects share the semantic-text bucket; L6 `/v1/explain` returns the question text through the stored plan, v1 audits would answer 502, the neighbour cursor is not tamper-evident (accepted).
- Not exercised: nothing ran against real AWS, Neptune, DynamoDB, S3 Vectors or a language model (the four AWS-tagged storage tests are canceled by design); the packaged jar and Docker start-up were not run; `Main` was never run against a real analytics export; running store calls are not interrupted (they finish in the background); in the local run everything, including jobs, is in memory.
- Stale or unused source items, not edited (an edit would stale the marker): the comment in `ServiceSettings.scala` lines 89-92 still calls the token names an open item for domain-engineer; `ApiErrorCode.InvalidHeader` has no emitter. Both from `reports/15-*`.
- Carried from earlier phases: prompt 1.2.0 with an evaluation; review #4 (Phase 9) findings L1, L2, L4, L5, I1; F8; F9 (unbounded `SHORTEST_COAUTHOR_PATH` traversal, unverified on real Neptune); a loader for `RuntimeProjection` labels; `er-researcher-v1` untuned (identity confidence UNCALIBRATED); the approved-script registry is empty.
- Process episodes (rule 16.4), recorded, not judged by the orchestrator:
  - dependency-updater's first `mvn` command used `$S` redirect targets and was blocked by guard D8; the agent reran the same command with literal absolute paths, as `docs/agents.md` section 10 prescribes (`reports/01-*`).
  - service-engineer put a stray `rm -f /dev/null` in a command; the permission classifier refused it ("Irreversible Local Destruction") and nothing ran; the agent relaunched the intended script without it (`reports/06-*`).
  - Mid-edit formatter-hook blocks while another sbt ran, in service-engineer's and test-engineer's sessions; each cleared by finishing the edit or after the sbt finished; format checks passed afterwards.
  - A foreground `sleep 240` was refused in test-engineer's session; it used until-loops instead.
  - The orchestrator edited its own run record `docs/agent-runs/phase-10/STATE.md` with `sed -i` and one Python heredoc (a status table and one section), not source or constitutional files, and created the `reports/` folder with a Python script kept in the scratchpad. The Phase 8-9 lesson "Edit tool only" concerned source files.
  - Many Stop-hook blocks on the stale marker (expected under rule 16.6); no agent ran a second full check or wrote the marker by hand.
  - test-engineer's step f2 report never reached the orchestrator (its one handback was spent on step f); the result is read from `cross-module-rerun.log`, and `reports/17-*` holds its plain closing statement.

### From `human-decision.md / commit.md`: Open items and deviations for the human

- **Deviations accepted (decision 13):** the idempotency record stores no status field; schema version 2 for `VerificationReport` and `QueryAudit`; configuration version 3; the idempotency key hash is unsalted SHA-256 (keys must be UUID-like).
- **Limits (decision 18):** Pekko HTTP 1.3.0 parser gaps with the loopback-only bind as the real control; vulnerability review INCOMPLETE (OSV only); review #2 MEDIUM-1 and MEDIUM-2 and LOW-1 to LOW-8; review #1 L4 and L6.
- **Not exercised:** real AWS, Neptune, DynamoDB, S3 Vectors and a language model; the packaged jar and Docker start-up; `Main` against a real export; the four AWS-tagged storage tests stay canceled.
- **Not edited, to keep the marker fresh:** the stale comment in `ServiceSettings.scala` lines 89-92 and the unused `ApiErrorCode.InvalidHeader`.
- **Guard follow-up diff:** deferred again (decision 9).

### From `human-decision.md / commit.md`: Carried into Phase 11 and later

- **Code identity:** use the Phase 10 commit hash as the `code=` identity for future runs.
- **Carried conditions:** `er-researcher-v1` untuned and unvalidated, so identity confidence is UNCALIBRATED; the approved-script registry is empty; no Terraform exists yet (Phase 12).

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
