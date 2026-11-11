# Report 14: rag-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T17:31:08.048Z

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 9 redesign under human decision 16. The text a user sees is now rendered deterministically from verified statements, and the model's text is kept only in the audit and report. The order covered HIGH-1, HIGH-2, MEDIUM-3 and LOW-4 from STATE.md "Step e review #2", working in `modules/rag/**` only.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimRenderer.scala (`BundleNames`, `RenderedStatement`, `ClaimRenderer`, version label `rag-claim-render-v1`)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimRenderingSpec.scala (21 tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-rag-round4.sh (launch script, not source)

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala (rewritten with the Write tool)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AnswerComposer.scala (rewritten with the Write tool)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala (`auditPersisted`, `complete`)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/CollaborationWorkflow.scala (a query counts as answered when a claim is shown; doc comment)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeConfig.scala (`RuntimeVersions.Verifier` is now "rag-verify-v2"; a grep found no literal "rag-verify-v1" anywhere else)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimVerifierSpec.scala (rewritten; changed tests are marked "decision 16")
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/CollaborationWorkflowSpec.scala (3 tests updated and commented)

FILES DELETED (with plain `rm` of four named paths; output "removed"):
- modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimWording.scala (the closed word-list gate)
- modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimWordingSpec.scala, ClaimVerifierWordingSpec.scala, ClaimVerifierStructuralSpec.scala (they tested only the removed gate)
- These four files were untracked, so git cannot restore them.

No file under `prompts/` changed. The answer-synthesis prompt stays 1.1.0 because the output schema is unchanged and the untrusted-data rules are untouched.

NEW DESIGN (short):
- **What is shown.** Each shown claim's text is the sentences `ClaimRenderer.render` produces, one per statement that passed its checks, joined by a space, with repeated sentences merged.
  - There is one fixed template per statement kind and fact key: identity, coauthor count, team size (largest team = max + 1, or average), path hop (consecutive path nodes in path order), direct-tie edge with its work IDs (up to 10, then "and N more"), no direct tie ("No coauthorship edge links A and B"), community or component membership and group numbers, bridge measure and direct degree, time window and temporal deltas, and numeric values.
  - Every name, ID, number, rank, window and work ID is read from the evidence fact. Numbers are ASCII digits in `Locale.ROOT`.
  - A researcher's name comes only from that researcher's own identity evidence in the bundle; otherwise the sentence says "Researcher <id>". The identity item used is added to the shown claim's evidence IDs.
  - The statement's kind and field only select which verified value of the cited fact is shown. Neither string, nor the model's value, subject, object, window or text, is ever displayed.
  - A key with no template is refused; the verifier then marks that statement FAILED, so it is never support for a shown claim.
- **Verification.** Statements are still compared with the bundle as before, with these tightenings:
  - HIGH-1: an identity statement with a field, value, object or window fails. COAUTHOR_COUNT accepts only DISTINCT_COAUTHOR_COUNT or `value`. PATH_HOP and TIME_WINDOW statements may not carry a field or value, and a membership statement may not carry a value.
  - HIGH-2: the rendered sentence always names the researcher or group the fact itself names. A subject that is a different researcher or group fails.
- **Actions.** Core statuses are unchanged (decisions 10 and 11 hold).
  - VERIFIED is KEPT and shows all its statements.
  - PARTIALLY_SUPPORTED is WEAKENED and shows only the statements that passed, or is REMOVED if none rendered.
  - CONTRADICTED, UNSUPPORTED and NOT_CHECKED are REMOVED. LABELLED is no longer used, since there is nothing left to show under a label.
  - The uncertainty notes are fixed text plus counts; no check detail and no model string reaches the answer.
- **What is audited.** The model's text is in `ClaimReview.draft` and `modelText`, in `VerificationOutcome.records` (`ClaimRecord`: model text and its hash beside the shown text, status and action), and in `WorkflowResult.draft`. The core report keeps its hash (`claimTextHash`).
- **MEDIUM-3.** No word of the model's text is shown at all, so name tokens can no longer act as free vocabulary in an unresolved-name ranking answer. A test pins this.
- **LOW-4.** `AuditWrite.auditPersisted` is true only when a configured store returned INSERTED or UNCHANGED, and `complete` is now `auditPersisted && errors.isEmpty`. The D1 split and the F7 bundle-first order are unchanged.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"`: no output, so no sbt was running.
- `nohup bash .../target/phase9-logs/run-rag-round4.sh`, which runs `sbt --batch "rag/test" "rag/scalafmtCheck" "rag/Test/scalafmtCheck"` and logs to /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-round4.log.
- Waited for the log with an until-grep loop. My first attempt used `sleep 100; tail`, and the tool refused it with "Blocked: sleep 100 followed by: tail ... To wait for a condition, use Monitor with an until-loop". I switched to the until-loop.
- A grep of `modules/rag/src` for imports of storage, spark, hadoop, entity-resolution or services found nothing.
- No full `sbt check` was run, and `.claude/.last-test-run` was not written.

TEST RESULTS (observed in rag-round4.log, single run):
```
[info] Total number of tests run: 226
[info] Tests: succeeded 226, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[info] scalafmt: Checking 6 Scala sources (.../modules/rag)...
[success] Total time: 1 s
[info] scalafmt: Checking 3 Scala sources (.../modules/rag)...
[success] Total time: 0 s
EXIT=0
```
- A grep found no "isn't formatted properly" line. The scalafmt check was incremental (6 and 3 sources); the full check will recheck everything.
- The count fell from 236 in round 3 because the three deleted gate specs went and the 21-test ClaimRenderingSpec was added.
- All 21 ClaimRenderingSpec tests are listed as passed in the log. They cover:
  - every review #2 bypass: 'top-ranked/most-cited', 'most_connected', 'top:ranked', '#most', '#1', 't o p', zero-width-split words, an identity statement with value 1 or field 'size', Arabic and full-width digits, '12k' (including a contradicted 12000), another researcher's value through an explicit subjectId, a group value of an unrelated community, and name words such as 'lena fischer' and 'Dr. Fischer' in a ranking answer;
  - one template test per kind;
  - byte-identical answer JSON across two renders and across reworded model texts;
  - the model's text present in records and draft but absent from the answer and the stored audit;
  - LOW-4: no store, conflict, and written.

VALIDATION RESULTS:
- No retrieval or groundedness scores were produced in this run. The benchmark suites are under `tests/` (test-engineer) and are still PENDING_HUMAN_APPROVAL.
- Observed: the local rule model's claims are VERIFIED, KEPT and rendered for all 11 question types (ClaimVerifierSpec first test). Abstention, allowlist, separation and RuntimeConfig tests also pass, within the 226.

ASSUMPTIONS (not observed):
- That the uncertainty wording "LABEL: shown only for the k of n statement(s)…" and the summary's new rendering note are acceptable wording for users.
- That bumping the verifier label to rag-verify-v2 is wanted. It is a version string inside reports and audits.

RISKS:
1. The model's text is not in the persisted audit object. Core `QueryAudit` has no field for it, and writing a second object would break the `tests/` expectations that the store holds only the audit key. It is held in memory (the draft and `VerificationOutcome.records`), and its hash is in the report. Persisting it needs a core field (domain-engineer) or an approved extra object. This needs a decision.
2. The prompt (1.1.0) still says claims "are labelled or removed" and asks the model to phrase text that is no longer shown. This is harmless but stale; a 1.2.0 with an evaluation could simplify it. Not done.
3. Identity-only claims are now shown as their identity sentences. For example, "X and Y have coauthored" over NO_DIRECT_TIE with only identity statements is VERIFIED and shows "X is resolved to researcher …" with no relation wording. That is true, but it differs from what round 3 expected.
4. The rendered text is longer and more formal than model prose. A claim can exceed 2000 characters only with many statements; it is cut at 2000 characters, as before.

MANUAL ACTION REQUIRED:
- The human decides whether the model's text must be persisted in the audit object (risk 1).
- test-engineer reruns `crossModuleTests/test`. Expected changes (inferred from reading `tests/`, not run):
  - `tests/adversarial/VerifierWordingAdversarialSpec.scala`: most of its 11 tests expect not-VERIFIED or REMOVED for claims whose statements are true but whose text is misleading (:144, :157, :180, :193, :218, :237, :271, :351, :401, :426). These now verify and show the rendered text, so they should instead assert that the shown text excludes the smuggled words.
  - `tests/adversarial/ClaimVerificationAdversarialSpec.scala`: tests about the text only (:139 "number changed only in the claim text … weakened", :210 window in text, :229 value by name, :263 community in text) now verify and render. The "[UNSUPPORTED]" and "Supported by the evidence:" branches at :74-:76 are gone. :111 and :318 ("1 removed as unsupported") still match. :165-:171 (hop count tampered in the text) no longer changes status; the shown text holds the stored hop count.
  - `tests/adversarial/RuntimeInjectionSpec.scala:251-253`: any shown claim containing "99" was expected to start with "["; it most likely passes vacuously now.
  - Any check of the strings "numerical or path claim(s) were removed", "see each claim's label", or the old rule-model sentences in shown text.
  - Benchmark checks should hold: a verified claim still cites the label fact, and the `tests/` worlds have an audit store, so `complete` behaves as before.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. The SubagentStop stale-marker block is expected under rule 16.6: I ran only `rag/test` and did not write the marker.
NEXT GATE: test-engineer round 5 (`crossModuleTests/test` with the expectation updates above), then a fresh code review (S13), docs, and the one full `sbt check`.

