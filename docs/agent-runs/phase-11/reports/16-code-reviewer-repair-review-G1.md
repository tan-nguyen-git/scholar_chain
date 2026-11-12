# Report 16: code-reviewer, repair review PASS G1 (core, storage, rag, services)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are repair review PASS G1." (brief: `../briefs/16-code-reviewer-repair-review.md`). Received 2026-11-11 (UTC timestamp not recorded). The harness prefixed the report with a notice that the text matched an instruction-shaped pattern ("settings-json"); the carried F-1 note in the report refers to the human's own pending action on `.claude/settings.local.json` and was not acted on by the orchestrator. The reviewer ran nothing; every finding is by reading. The orchestrator's spot-check is in `../STATE.md`.

---

PASS G1

STATUS: COMPLETE
OWNER: code-reviewer (S13, read-only)
WORK ORDER: Phase 11 step f, brief docs/agent-runs/phase-11/briefs/16-code-reviewer-repair-review.md, COMMON TEXT plus scope block G1. Modules covered: core, storage, rag and services, plus the 8 named proving specs. Original findings graded: D1, D-1, E1, D2, D3, D4, C1, C2, C3, B1, B2, D-3, D-4. Decisions checked: 1, 3, 4, 5.
FILES CREATED: none. FILES MODIFIED: none. COMMANDS RUN: none (no Bash). Every finding below comes from reading. Nothing was executed.
TEST RESULTS / VALIDATION RESULTS: none were pasted into the work order. I rely on the orchestrator-observed lines in STATE.md row e1: "Total number of tests run: 731", "Tests: succeeded 731, failed 0, canceled 0", "All tests passed.", `EXIT=0`. The module logs are in rows d1 to d4 (core 1236, storage 324 with 4 canceled, rag 249, services 79, all EXIT=0). The phase's full `sbt check` has not run yet.

FILES READ
- CLAUDE.md; docs/agents.md sections 3, 13, 16 (from session context); STATE.md; reports 09, 10, 11, 12, 15.
- modules/core/.../config/ScholarChainConfig.scala (lines 300-715)
- modules/storage: StorageSupport.scala (LogicalResourceName), vectors/S3VectorsStore.scala (60-160, 250-430), s3/S3Layout.scala (195-235), load/Loaders.scala (50-226), the rowCount grep
- modules/rag: GraphGate.scala, SemanticContextAgent.scala (145-195), AnswerSynthesis.scala (120-262), CollaborationWorkflow.scala (100-417), ClaimRenderer.scala (160-200, 620-660), EvidenceBuilder.scala (10-30), ClaimVerifier.scala:58 (grep)
- modules/services: HttpServer.scala, api/QueryRequest.scala, Main.scala (70-169), ServiceComposition.scala (160-210), QueryService.scala (greps)
- tests/adversarial: ConfigOmissionAdversarialSpec (40-240), VectorSpecLoadCountResourceNameAdversarialSpec (all), ClientGapRedactionAdversarialSpec (40-201), AnswerRuleAndBudgetAdversarialSpec (40-253), IdempotencyFingerprintAdversarialSpec (25-98), PekkoHeaderLoggingAdversarialSpec (170-220 plus grep), LoggingRedactionAdversarialSpec (150-360)
- Docs: docs/services.md and docs/runtime-agents.md (greps); .claude/settings.local.json

FINDINGS (all by reading, none executed)

| ID | Sev | Where | Concrete failing input | Impact | Owner |
|---|---|---|---|---|---|
| G1-1 | LOW | StorageSupport.scala:224 (AccountToken) and :223 (AwsHost) against core grammars ScholarChainConfig.scala:325 (bucket) and :332 (table). Throw sites: Main.scala:93, ServiceComposition.scala:187-197, reached from the `yield` at :172 | `SCHOLARCHAIN_DYNAMODB_QUERYJOBTABLE=scholarchain-jobs-123456789012`, or `s3Vectors.vectorBucket=scholarchain-vectors-123456789012`. Core config validation accepts both. The D3 check then throws IllegalArgumentException inside `assemble`/`loadExport`, which are outside any Either. | Main.start's documented contract (Main.scala:98-102, "Left when any check fails") is broken. The process dies with an uncaught exception instead of the typed "not started" line. It still fails closed and the message carries no value, so nothing leaks. Separately, an account-ID suffix is a common way to make S3 bucket names unique, and D3 now forbids it. Future Terraform naming must know this, and no document says so. | domain-engineer: add the same rule to config `validate` so the refusal happens at load. Or service-engineer: catch at composition. The human decides whether account-suffixed bucket names are allowed. |
| G1-2 | LOW | CollaborationWorkflow.scala:133-134, :416 | Any query whose evidence exceeds `maxEvidenceDataChars` | The C2 count is stored under `QueryAudit.metricVersions`, a map of versions. The explain view (ExplainService, per report 11) shows a count as if it were a version. This is a meaning drift in the audit contract, with no core field and no core ratification. | rag-engineer (or domain-engineer if a proper audit field is wanted). Docs must state it either way. |
| G1-3 | LOW | S3VectorsStore.scala:100 then :102, :370-385 | A spec object exists for bucket A / index R with dimension 3. The service index R is deleted out-of-band. `createIndex(spec dim 4)` runs `create` first (index made), then `storeSpec` gets CONFLICT and returns CONDITION_FAILED. | The index exists with no matching spec, and `describeIndex` then fails on the mismatch. Recovery needs the spec object deleted, which is data destruction and needs the human. The failure is visible, not silent. | storage-engineer: check the stored spec before `create`, or record as a limit. |
| G1-4 | LOW | docs/storage.md:61, :135; docs/services.md:255; docs/services.md:86, 87, 108; docs/runtime-agents.md:317, ~448 | n/a | Docs are stale: old spec key; fingerprint "of the body"; QueryRequest.scala line references that have shifted; "ANSWERED = at least one claim is shown"; N8 gap text; no mention of the Pekko parsing keys. The owners already listed most of these. Recorded here as a gate before commit. | documentation-engineer |
| G1-5 | LOW | ConfigOmissionAdversarialSpec.scala:95; no test for S3VectorsStore.scala:404-412; AnswerRuleAndBudgetAdversarialSpec covers single-sentence claims only | (a) The E1 test only asserts that some path starts with `dynamodb.`. It does not check that both shared keys (queryJobTable, idempotencyTable) are named. (b) No test covers the refusal of a stored spec that names another bucket or index. (c) No C3 case has one claim with an identity sentence plus a substantive sentence, or a substantive sentence dropped by the claim text limit (`fitted.shown`). | These are weak spots, not wrong expectations. | test-engineer |

Carried, not new: F-1 is still open. .claude/settings.local.json:4-7 still holds `git add *`, `git apply *`, `python3 -I -` and the `grep -nE` entry. Human decision 10 ("I remove them myself") is not yet done. Observed by reading the file.

PER-ORIGINAL-FINDING STATUS

| Finding | Status | Evidence (file:line) | Proving test, and would it fail on the old code |
|---|---|---|---|
| D1 | FIXED | ScholarChainConfig.scala:572-579 (value-free `matches`/`bucket`/`table`); :569 imports only `check, nonBlank, MaxYear, MinYear, VersionLabel` from Rules | ConfigOmission :58, :73. Yes: they were OBSERVED failing at step a (STATE row a) and pass now. |
| D-1 | FIXED | :442-455 (file load forwards no library text), :463-473 (wrong type), :407, :437 (no path) | ConfigSpec (core, 8 tests, per report 09, not read by me). Fails on the old code by reasoning only. |
| E1 | FIXED | :604-614 (keys only), :630-635 (port without the number); also :580-598 | ConfigOmission :88, :105. Old messages held `k=v` and "got 70493", so both would fail, by reading. |
| D2 | FIXED (as a consequence of D1) | Main.scala:115 unchanged, but `e.message` is now value-free. The optional defence in depth was not done. | ConfigOmission :166. Observed failing at step a, passes now. |
| D3 | FIXED for the listed adapters; PARTLY overall | StorageSupport.scala:220-246; S3VectorsStore.scala:79-80; 5 classes / 13 constructions per the test. S3ObjectStore, the loaders, the registry and manifest paths remain limits (report 10). Main.scala:81, :85 still render LoadManifests errors whose resource is a file path. | VectorSpec... :284 (by reading) plus ConfigOmission :216, which was observed failing at step a. See G1-1. |
| D4 | FIXED | SemanticContextAgent.scala:177-179 | S3VectorsThrottle :294. Observed failing at step a, passes now. |
| C1 | FIXED | GraphGate.scala:84-92, :125; SemanticContextAgent.scala:159-164 | ClientGapRedaction :151 (non-vacuous: needs both TRANSIENT and UNDERLYING_FAILURE gaps shown) and :188. Fails on the old code by reasoning (old gaps held the resource and exception class). |
| C2 | FIXED | AnswerSynthesis.scala:251-255, :198-200; CollaborationWorkflow.scala:328-334, :133-134 | AnswerRuleAndBudget :211. Yes by reading: `omittedEvidence` was previously never read. See G1-2. |
| C3 (decision 11) | FIXED | CollaborationWorkflow.scala:379-398; ClaimRenderer.scala:645, :655-659; ClaimVerifier.scala:58; EvidenceBuilder.scala:26-27 | AnswerRuleAndBudget :174 (non-vacuous: exactly 1 shown claim, audit consistent). The old rule answered, so it would fail. :188 is the positive control. |
| B1 | FIXED, with a deliberate narrowing | S3Layout.scala:216-227 (`bucket=` segment); S3VectorsStore.scala:354-357 (put outcome used), :370-385, :404-412 | VectorSpec :78 (old: describeIndex(B) read A's dim-3 spec, giving Left) and :96 (old: Right). Both by reading. :111 encodes the narrowing and is not proving. |
| B2 | FIXED | Loaders.scala:99-108, :119-125 (every table counted before the accumulator and the first put) | VectorSpec :199 and :222, both table orders, asserting `client.size == 0`. Old code put the rows first, so these would fail, by reading. |
| D-3 | FIXED | HttpServer.scala:62-66 | PekkoHeaderLogging :185. Control :199 EXECUTED the pre-repair keys and logged the marker (report 15, quoted line), so the test is proven against the old behaviour. |
| D-4 | FIXED | QueryRequest.scala:16-28, :129; QueryService.scala:132 | IdempotencyFingerprint :49 (six bodies, each one first, planner calls unchanged, 1 job). Old raw-body fingerprint: absent vs "AUTO" conflicted, so it would fail. :71 is a guard. |

DECISIONS
1. B1 provenance-only CONFLICT accepted as a no-op. My view: safe enough to accept.
   - The comparison at S3VectorsStore.scala:372 (`stored.copy(provenance = spec.provenance) == spec`) covers dimension, metric, model, bucket, index and schema version.
   - Anything else that differs is CONDITION_FAILED and nothing is overwritten.
   - Without the narrowing, every rerun under a new run id would fail at `ensureIndexes` (report 10, observed LocalBoundedIngestionSpec rerun).
   - Cost: `describeIndex` reports the provenance of the run that CREATED the index, not the latest one. Under a new source dataset version with the same model, the spec does not show the newer version. It must be documented as "creation provenance". Per-vector provenance is the record of contents, which I assume but did not verify.
   - The human decides. Test :111 needs the decision recorded.
2. Not in G1 scope (A-3 is G2).
3. Old shapes still in the repo. Found by repository Grep, excluding target/:
   - Spec key: docs/storage.md:61, :135; docs/agent-runs/phase-07/reports/01-storage-adapters.md:123, :201. Historical evidence, which should not be edited.
   - No `.conf` in the repo holds a 12-digit token, `amazonaws` or `.aws` (Grep). Test logical names pass the D3 control.
   - `QueryRequest(` is constructed only at QueryRequest.scala:129, and no `.parsed` reader remains in any `.scala` file. docs/services.md:255 (body fingerprint) and the line references at :86, :87, :108 are stale.
   - README.md has no hit for the changed shapes.
   - Normalize `dataset=`/`version=` is G2.
   - No `scripts/` or `infra/` exists (pass F).
4. LoggingRedaction `shouldBe 503` (LoggingRedactionAdversarialSpec.scala:263, :319): derived from decided behaviour, not fitted to output. docs/services.md:286 and docs/runtime-agents.md:358 (review finding M5) say an ANSWERED result with an incomplete audit is FAILED/DOWNSTREAM_UNAVAILABLE, which is 503 at services.md:113. The precondition (the Priya question is ANSWERED under the new C3 rule) is not asserted. If it changed to an abstention, the status would be 200 and the test would fail loudly, not pass silently. Acceptable.
5. Floor and constitutional files: no repair report claims an edit to `.claude/**`, CLAUDE.md, docs/agents.md or .mcp.json. The session git snapshot lists only modules/ files in its visible part, but it is truncated. docs/agents.md section 13 as loaded in this session is intact. settings.local.json is gitignored, so git cannot show changes to it. See the F-1 carry above.

VERIFIED-NO-FINDING (by reading)
- Ownership: every changed file named in reports 09-12 and 15 is in its owner's tree. S3ObjectStoreSpec.scala:230 (storage) and ConfigSpec (core) were edited by their owners. tests/** edits are new or test-engineer's own specs.
- The new gap texts carry only kind wire codes or RETRYABLE/FINAL.
- The C3 abstention path keeps the audit and answer consistent (the test asserts the persisted audit equals the in-memory one).
- QueryService stores an answer only for ANSWERED (QueryService.scala:372), so a C3 abstention returns no claims.
- The B2 post-load count check is kept (Loaders.scala:210).
- The D-4 fingerprint does not trim the question, so "q " and "q" conflict, as decided.
- The D-3 parser error handler is unchanged (HttpServer.scala:61).
- ScholarChainConfig.scala:146 renders values only into a digest hash.

NOT VERIFIABLE BY READING
- Whether the "fails on old code" claims hold. Only D1, D2, D3 (:216), D4 (step-a observed failures) and D-3 (executed control) have execution evidence. The rest is reasoning.
- The ConfigSpec contents (not read).
- Whether git shows changes outside modules/ and tests/ (the snapshot is truncated).
- Pekko behaviour for header types other than Authorization.
- Typesafe Config exception text (no longer forwarded, so moot).
- Anything against real AWS.

CARRIED CONDITIONS
- `er-researcher-v1` is untuned and unvalidated.
- Identity confidence is UNCALIBRATED.
- Everything runs on fakes and local clients and on the local rule model; nothing ran against real AWS.
- The LOW findings of passes A-F and the Phase 10 limits in docs/services.md section 17 are known and already recorded.
- F-1 is still open (human decision 10).
- No hook block was encountered in this pass.

VERDICT: APPROVE (role contract: APPROVE WITH FINDINGS). No CRITICAL, MAJOR or MEDIUM was introduced, and all 13 G1 findings are FIXED. D3 is partial by design, as disclosed. G1-1 to G1-5 are LOW and can be routed or recorded as limits. The B1 narrowing needs the human's recorded decision.

MANUAL ACTION REQUIRED
- Human: decide B1 (provenance-only no-op) and whether account-suffixed resource names are allowed (G1-1).
- Human: complete decision 10 (settings.local.json).

BLOCKED-ON OWNER: none. BLOCKED-ON EVIDENCE: none.

NEXT GATE: pass G2 result → documentation-engineer (G1-4 and the owners' doc lists) → optional LOW routing (G1-1 domain-engineer or service-engineer, G1-2 rag-engineer, G1-3 storage-engineer, G1-5 test-engineer) → the phase's one full `sbt check` (rule 16.1).
