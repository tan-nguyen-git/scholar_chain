# Report 05: rag-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step d (S10 rag follow-up for core step b: L3/N1 and the evidence index). Read C

Timestamp (UTC): 2026-11-11T21:05:42.949Z

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 10 step d (S10 rag follow-up for core step b: L3/N1 persistence and the evidence index). docs/agent-runs/phase-10/prompt.md sections 5-8, STATE.md steps b and c, human decisions 4, 6 and 13.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ShownActionPersistenceSpec.scala (12 feature tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-rag-compile.sh, run-rag-test.sh (launch scripts)
- Logs: target/phase10-logs/rag-compile.log, rag-run1.log (first test run), rag.log (final run)

FILES MODIFIED (all under modules/rag):
- src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- src/main/scala/scholarchain/rag/runtime/AuditStage.scala
- src/main/scala/scholarchain/rag/runtime/AnswerComposer.scala
- src/main/scala/scholarchain/rag/runtime/CollaborationWorkflow.scala
- src/main/scala/scholarchain/rag/runtime/RuntimeConfig.scala
- src/test/scala/scholarchain/rag/runtime/ClaimTextLimitSpec.scala
- src/test/scala/scholarchain/rag/runtime/CollaborationWorkflowSpec.scala
- src/test/scala/scholarchain/rag/runtime/RuntimeFixtures.scala
I made no change to prompts/**, and the prompt registry, versions and pinned hashes are unchanged. I edited nothing in core, storage, services, tests, build.sbt or the ledger. All source edits used the Edit and Write tools only.

COMMANDS RUN (I checked `ps -axo pid,command | grep "[j]ava.*sbt"` before each run, and it printed nothing each time. Each run was nohup plus an until-poll on the EXIT= line.)
1. `sbt --batch "rag/Test/compile"` → rag-compile.log: `[success] Total time: 9 s`, `EXIT=0`. rag main and test compiled after the ClaimVerifier, AuditStage and workflow fixes. Before that I had not compiled the original break, so the break at ClaimVerifier ~l.545 and AuditStage ~l.221 is agent-reported only. My new call sites match the core signatures I read.
2. `sbt --batch "rag/test" "rag/scalafmtCheck" "rag/Test/scalafmtCheck"` (first run, before the new spec) → rag-run1.log: `Tests: succeeded 237, failed 0, canceled 0, ignored 0, pending 0`, scalafmt "Checking 5 Scala sources" (main) success, "Checking 2" (test) success, `EXIT=0`.
3. Same command, final run → rag.log: `Total number of tests run: 249`, `Suites: completed 17, aborted 0`, `Tests: succeeded 249, failed 0, canceled 0, ignored 0, pending 0`, `All tests passed.`, scalafmt test "Checking 3 Scala sources" success, `EXIT=0`. The main sources had not changed since run 2.
4. `grep -c "isn't formatted properly"` on both logs → 0 and 0.
5. A boundary grep for imports of scholarchain.storage, spark, hadoop, entityresolution or services anywhere in modules/rag/src printed "no forbidden imports". rag uses only the core ports EvidenceIndexStore and EvidenceBundleStore.

TEST RESULTS: rag/test passed 249 of 249, with 0 failed (237 existing + 12 new). Before reporting, no sbt was running.

VALIDATION RESULTS (design, observed through the tests):
1. Compile fixes and the shown action (ClaimVerifier):
   - `ClaimReview` gained the required field `intended` (the action the status allows before the length rule).
   - The private `assess` builds a provisional REMOVED verification. The new public `settle(review, nextShownOrdinal)` re-creates the ClaimVerification with the real shown action (`shownActionOf`: REMOVED when nothing fits, WEAKENED when sentences are held back for length, also for VERIFIED, otherwise the intended action), the hash of the rendered shown text, and the answer ordinal.
   - `verify` assigns dense ordinals: each shown claim gets the count of earlier shown claims.
   - `ClaimReview.shownAction` is now `verification.action`, and `shown` is `verification.action.shown`.
   - `claimTextHash` is still the hash of the model's draft.
   - `review(...)` gained a required `nextShownOrdinal` parameter. It has no callers in rag tests or in tests/.
2. AuditStage: `QueryAudit` is built with `claims = verification.fold(Vector.empty)(ClaimAuditEntry.fromReport)`. `buildWith` also checks `QueryAudit.againstAnswer` when both a verification and an answer exist; a mismatch is returned as Left, a contract defect.
3. CollaborationWorkflow: after composing, the workflow checks `VerificationReport.againstAnswer`. On a mismatch the query is FAILED and no answer is returned.
4. AnswerComposer:
   - The partial-support note now depends on the status. A VERIFIED claim, whether KEPT or WEAKENED, never gets it.
   - A PARTIALLY_SUPPORTED claim that is also over length gets both notes.
   - A shown claim whose recorded shownOrdinal or shownTextHash differs from the AnswerClaim built here is refused.
   - The object doc is updated.
   - L1 wording only: the answer note now reads "Some claims are shown only in part, as those of their whole sentences that fit the claim text limit (a sentence is never cut); see each claim's uncertainty."
5. Evidence index:
   - `RuntimePorts.evidenceIndex: Option[EvidenceIndexStore] = None`.
   - `AuditStage.persistIndex` runs after `persistBundle` and before the audit put. It writes nothing unless the bundle write `persisted`.
   - It writes one `EvidenceIndex.entriesOf` entry per item, IfAbsent, stamped with `indexedAt = audit.completedAt`, with no time-to-live. The provenance is run-level (query source plus config.graphSources, transformation `rag.index-evidence`).
   - On CONFLICT the stored entry is read back and accepted when `EvidenceIndex.againstBundle` passes, so a rerun is idempotent.
   - Failures are summarised in one error line.
   - `AuditWrite` gained `indexEntries: Int = 0` and `indexPersisted: Boolean = false`. `complete` is still `auditPersisted && errors.isEmpty`, and an index failure adds an error, so the audit becomes incomplete.
   - When no index store is configured there is no error, `complete` is unaffected and `indexPersisted` is false. This is documented in the AuditWrite and RuntimePorts scaladoc.
6. Version labels: `RuntimeVersions.Verifier` is now "rag-verify-v3" (it was v2) and `Audit` is now "rag-audit-v2" (it was v1), because persisted semantics changed. These are logic labels, not prompt versions.

New feature tests (ShownActionPersistenceSpec): persisted WEAKENED for a verified over-length claim; dense ordinals (Some(0), None, Some(1), Some(2)); shownTextHash equals textHash(AnswerClaim.text) and differs from claimTextHash; a tampered hash fails againstAnswer; composer notes for VERIFIED+WEAKENED (length note only) and PARTIAL+length (both); the composer refuses a wrong ordinal or an unsettled review; QueryAudit.claims mirror the report, their tally equals the counts and they pass againstAnswer, and the audit JSON holds neither model text nor shown text; the workflow audit matches the answer and abstentions have empty claims; index entries come one per item, are written after the bundle and before the audit object, and pass againstBundle; a failed index write leaves the audit incomplete; no index store is not fatal; an unpersisted bundle gets no index; a rerun with a new stamp is accepted and a foreign stored entry is refused. Expected values come from the answer the user sees (count of "and 3 more." sentences, hash of AnswerClaim.text), not from the renderer's own split.

EXPECTATION CHANGES (each with reason):
- ClaimTextLimitSpec, `withSentences` helper: it now runs `ClaimVerificationAgent.settle(..., 0)` on the hand-built review. Replacing `rendered` without settling leaves the persisted action, hash and ordinal describing the old text, which the composer now refuses.
- ClaimTextLimitSpec ~:172, `review.verification.action` changed from KEPT to WEAKENED. Under VerificationReport v2 the persisted action is the shown one.
- ClaimTextLimitSpec ~:177, `include("leading whole sentences")` is replaced by the new L1 wording.
- ClaimTextLimitSpec ~:233, I added `r.verification.action shouldBe KEPT`. Its `shownAction` stays KEPT, because that claim fits whole.
- CollaborationWorkflowSpec:441, the literal "rag-audit-v1" is replaced by `RuntimeVersions.Audit`. It is only used to measure a provenance size and the length is unchanged.
- RuntimeFixtures: added `FakeEvidenceIndex(failWhen, onWrite)`, and `World` gained `index` (default fresh), which is wired into `ports`. So every workflow test now also writes the index.
- Not changed, though the brief predicted it: ClaimVerifierSpec 117/172/196/345/452/506, ClaimRenderingSpec 181/271/314/605 and CollaborationWorkflowSpec 81/232/264/296/366. These claims are either within the length limit (VERIFIED stays KEPT, PARTIAL stays WEAKENED) or removed by status (still REMOVED), so the shown action equals the old one. All of these tests passed unmodified.

ASSUMPTIONS:
- An index store that is not configured should not make the audit incomplete. I based this on the brief's "never fatal", and on the index being rebuildable per the core EvidenceIndex doc. The alternative would flip `complete` in many tests/ worlds that have no index store. This is a choice for the human or reviewer.
- Entries carry no TTL, because no rag config key exists for one.
- Index provenance is run-level, not per item. The per-item provenance stays in the bundle.

RISKS:
- Expected to break in tests/ (for test-engineer; read from code, not run):
  - tests/adversarial/ClaimLengthAdversarialSpec.scala:239: `rv.verification.action shouldBe ClaimAction.Kept` is now WEAKENED.
  - tests/adversarial/ClaimLengthAdversarialSpec.scala:262: `include("leading whole sentences")`, whose wording changed.
  - tests/adversarial/ClaimLengthAdversarialSpec.scala:367-372: the `removedForLength` count filters on action KEPT or WEAKENED. A claim removed for length is now persisted as REMOVED, so the count becomes 0 and `should be >= 1` fails. The filter should read the status (VERIFIED, or PARTIAL with sentences) instead.
  - tests/adversarial/ClaimLengthAdversarialSpec.scala:23: the doc comment is stale.
  - tests/adversarial/ShownTextSupport.scala:149-152 (fitProblems): the same KEPT-or-WEAKENED filter. It will not fail, but it silently stops covering claims removed for length. It should be widened.
  - Possibly tests/adversarial/ClaimVerificationAdversarialSpec.scala:170 (`verification.action shouldBe Kept`), only if that claim is over length.
  - The core-step-b ripple list in STATE (RuntimeCrossModuleContractSpec, RenderedAnswerAdversarialSpec, RuntimeEndToEndSpec) still applies for core reasons. RuntimeWorlds.scala:191 `RuntimePorts(...)` should still compile, because the new parameter is defaulted.
- Docs are stale (documentation-engineer): docs/runtime-agents.md 7.2 (permitted actions), 7.5 (wording "leading run"), 7.6 (the deviation is now closed), 9 (claims, index, indexPersisted) and 11 items 6, 7 and 17 L1/L3. The verifier and audit versions are now v3 and v2.
- scalafmt checks were incremental: every changed file was checked at least once after its last edit (5 main in run 1; test files in runs 1 and 2).
- SubagentStop: I expect a stale-marker block (rule 16.6) because Scala sources changed and only rag/test was run. I could not capture its exact text before handback, because the hook fires after this report. I did not run a full check and did not write the marker.

MANUAL ACTION REQUIRED: None from me. Two decisions for the human or reviewer: whether an absent index store should count against `complete`, and whether to accept the verifier and audit version-label bumps.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: step e service-engineer (it can use `AuditWrite.indexPersisted` and `RuntimePorts.evidenceIndex`); step f test-engineer (the tests/ breaks above); code-reviewer review of this diff; then the one full `sbt check`.
