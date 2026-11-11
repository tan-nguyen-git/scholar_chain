# Report 19: code-reviewer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T18:42:22.836Z

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 9 step e, review #4 (S13). A narrow read-only re-review of the delta since review #3: B1 and N3, N4, N5, N7, N9.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)
TEST RESULTS: Read from the logs:
- target/phase9-logs/rag-round5.log:266-273: "[info] Tests: succeeded 237, failed 0, canceled 0, ignored 0, pending 0", "[info] All tests passed.", "EXIT=0". Lines 145-150 list the six ClaimTextLimitSpec B1 tests as passed.
- target/phase9-logs/cross-module-round6.log:821-824: "[info] Tests: succeeded 598, failed 0, canceled 0, ignored 0, pending 0", "[info] All tests passed.", "EXIT=0". Lines 173-175 list the two ClaimLengthAdversarialSpec tests as passed. Line 750 reads: "planner refusals per case: (extra cypher field,Set(SCHEMA_VIOLATION)), (extra reasoning field,Set(SCHEMA_VIOLATION)), (invented researcher name,Set(CONTENT_VIOLATION)), (unknown operation,Set(SCHEMA_VIOLATION))".
VALIDATION RESULTS: target/phase9-logs/cross-module-round6-fmt.log:9 "EXIT=0". This check was incremental. No full `sbt check` has run yet.
ASSUMPTIONS:
- No diff was pasted. I reviewed the current files and took the delta boundaries from STATE.md lines 37-39. I cannot prove that the `ClaimVerifier.review` body outside the parts I read is unchanged since review #3 (UNVERIFIED).
- Every finding below comes from reading code. I executed nothing.
RISKS:
- The over-length tests run only on the storage fakes, not on real AWS.
- The test oracle reuses the production `render`, `distinct` and `passed` (see L4).
FINDINGS:

Blocking: none.

(1) Is B1 closed? Yes, by reading.
- The literal cut is gone. In `modules/rag/src/main/scala/scholarchain/rag/runtime`, the only `.take(` calls are on lists and plans, plus `ClaimVerifier.scala:408` and `:514`. Those two cut `ClaimCheck` details. Details stay in the report and are never put into an answer: `AnswerComposer.scala:105-156` uses no check detail.
- `AnswerComposer.scala:128` and `:143-153` pass `r.shownText` to `AnswerClaim.create` unchanged. That text is built at `ClaimVerifier.scala:65` from `ClaimRenderer.join(fitted.shown)`, which joins whole `RenderedStatement`s.
- A work list and its "and N more" count are part of the same `RenderedStatement` (`ClaimRenderer.scala:268-276`, `:563`, `:566`), so they are shown or held back as one unit.
- Core cannot cut or reject the text: the validator only requires a non-blank text (`modules/core/.../model/Runtime.scala:533-564`). The claim's uncertainty is only `optNonBlank`. There is no `maxLength` on `AnswerClaim` or `AnswerResponse`; core's `maxLength` is used only in `RuntimeAgents.scala:624` and `:771`.
- The audit holds only the answer hash and the status counts (`AuditStage.scala:206-208`, `:236-237`). The session holds no claim text. So no persisted object can hold a cut claim. In memory, `ClaimRecord` keeps `shownText`, a whole `fullRendering` and the model text (`ClaimVerifier.scala:92-126`).

(2) The fit rule (`ClaimRenderer.scala:186-192`) is correct.
- It can drop a sentence in the middle and still show later sentences. ClaimTextLimitSpec:137-140 shows this: 'b' is dropped and 'cccc' is shown.
- This cannot hide a negation or an exception, or change the meaning of what is shown. Every template is self-contained, and each negation or caveat sits inside its own sentence: NO_DIRECT_TIE (:437), NoPath (:461), "is not the largest" (:334), the bounded member list (:403-405), and the uncalibrated-confidence wording (:472, :516). No template refers to another sentence. The cost is selective omission only, and the length note discloses it.
- The count is right when statements are merged. `distinct` adds up statement counts (:164-178), and each `good` entry yields exactly one rendering (ClaimVerifier.scala:533-535). So the sum over `rendered` equals `passed.size`, and "k of n" is consistent. Unit test :143-144 covers this.
- `shownEvidenceIds` (:78-79) is exactly the IDs of the shown sentences: each statement's item plus the identity items of the names it writes. `BundleNames.name` and `evidenceOf` use the same `displayable` filter (:18-23).
- A claim with every sentence dropped cannot slip through. `shown` requires `fitted.shown.nonEmpty` (:36). `removedForLength` counts it (:48). The composer counts it separately and keeps the three removal counts apart (AnswerComposer.scala:97-100). The workflow's ANSWERED check uses `_.shown` (CollaborationWorkflow.scala:333).

(3) The deviation (VERIFIED and KEPT in the report, WEAKENED in memory) does not block.
- Every sentence that is shown verified, so nothing unsupported is shown. "Every numerical and path claim has evidence ids" holds for the shown sentences.
- The only persisted part of the report is `statusCounts` (AuditStage.scala:237). Those counts describe how the statements verified, which stays true.
- The shown claim carries VERIFIED plus the "WEAKENED: k of n ... not shown" uncertainty (AnswerComposer.scala:121-125). Core permits this: the uncertainty is optional for VERIFIED.
- Residual risk: a consumer that reads only `verificationStatus` will not see that part was held back. Keep the core change (recording WEAKENED in the persisted report, together with N1) as a scheduled domain-engineer item. Not a blocker.

(4) N3, N4 and N5 are correct, with small gaps (L2, I1).
- N3: `displayable` (ClaimRenderer.scala:36-45) rejects Cc, Cf (which covers bidi, zero-width and tag characters), Zl, Zp, Cs, Co and Cn (which covers the noncharacters).
- N4: `fmt` (:143-152) prints integers and values with |v| >= 5e-5 as before. Smaller non-zero values get 4 significant digits, plain down to 1e-12 and scientific below that. Tests are at ClaimTextLimitSpec:320-337.
- N5: a value of 0 renders "has no coauthor on any paper" (:536-538).

(5) The tests are non-vacuous and wired for real, with one limit (L4).
- `ShownTextSupport.wholeSentenceFit` (:57-74) is an independent loop that is equivalent to the production `fit`.
- `contractProblems` checks five things: exact text, at most `Max` characters, sentence boundaries, the evidence-ID set, and the length note present exactly when something is held back (:112-147). It also checks "shown == a sentence fits" for KEPT or WEAKENED reviews (:149-159).
- ClaimLengthAdversarialSpec runs through RuntimeWorlds and the Neptune fake. Its preconditions make the attack real: `passed >= 8`, full rendering longer than `Max`, `in` and `out` both non-empty (:233-236), and a held-back set that is not empty (:286). The second test asserts that the overlong sentence is longer than `Max` (:332). `tokenProblems` checks that IDs, work IDs and "and N more" counts are whole.
- RuntimeInjectionSpec N7 (:137-187) is stronger than before. Each case now reaches the planner, and the extra-field and invented-name codes are pinned. The unknown-operation code is only checked against the allowed set, and the log shows SCHEMA_VIOLATION.

Regression of earlier closures: I found none by reading. The `ClaimVerifier` delta I read is in `ClaimReview` and `ClaimRecord` (:12-127). The `review` tail (:495-549) still fails any statement that does not render and derives the action from the status as before. I did not re-read `compare` or `windowCheck` in full, so whether HIGH-1, HIGH-2 and MEDIUM-3 still hold is UNVERIFIED for any code outside what I read. LOW-4 is not in this delta.

Ownership and floor invariants: the delta files are under `modules/rag/**` (rag-engineer) and `tests/**` (test-engineer), which matches section 3. No constitutional file and no floor invariant is touched.

Non-blocking findings, by severity:
- L1 LOW, owner rag-engineer. AnswerComposer.scala:193-197 says "shown only as their leading whole sentences". When an overlong sentence in the middle is dropped and later sentences are shown (ClaimRenderer.scala:187-189; ClaimTextLimitSpec:137-140), the shown sentences are not a leading prefix, so the wording is inaccurate. Fix: reword, for example "shown only as some of their whole sentences". Update the assertions at ClaimTextLimitSpec:176 and ClaimLengthAdversarialSpec:262 (test-engineer).
- L2 LOW, owner rag-engineer, may be scheduled. `displayable` (ClaimRenderer.scala:37-44) accepts some characters that are invisible or misleading:
  - Zs separators other than the ASCII space. A name made only of U+00A0 passes, because `trim` does not remove NBSP. It would render as an almost invisible "  (id)".
  - Invisible letters such as U+3164.
  - Unbounded stacks of combining marks.
  - Fix: also require at least one letter, and reject Zs other than U+0020 and runs of combining marks.
- L3 LOW, owners domain-engineer (core change) and rag-engineer. This is the deviation from (3). Record WEAKENED for length in the persisted report together with N1. Scheduled, not blocking.
- L4 LOW, owner test-engineer. `ShownTextSupport.expectedSentences` (:28-44) rebuilds the expected text from the production `rv.passed`, `ClaimRenderer.render` and `ClaimRenderer.distinct`. It therefore cannot detect a wrong `passed` list, a wrong template, or a wrong merge. Its fit re-implements the same decided rule, so it cannot judge whether the rule itself is right. Separately, `oddCharacters` (:211-219) checks only Cf and non-ASCII digits. It does not check Cc, Zl, Zp, Co or Cs, which production now filters. Fix: widen `oddCharacters` to the N3 set, and pin a few exact over-length sentences.
- L5 INFO, owner test-engineer. derive/README.md:4-5 says "the labels are re-derivable by running them", but lines 6-8 then say no recorded run replays them. The disclosure is honest. Fix: write "intended to be re-derivable; not replayed".
- I1 INFO, owner rag-engineer. `fmt` prints NaN and Infinity as "NaN" and "Infinity" (ClaimRenderer.scala:145), which are ASCII words in a shown sentence. Whether a stored fact can hold a non-finite value is UNVERIFIED; it is probably unreachable through JSON.

Accepted for later, unchanged: N1, N2, N6, N8, F8, F9, storage/test not rerun after D6 (the full check will run it), real-Neptune statement text, benchmark approval (PENDING_HUMAN_APPROVAL), prompt 1.2.0 with an evaluation.

VERDICT: APPROVE WITH FINDINGS
MANUAL ACTION REQUIRED: The human judges whether L3 (VERIFIED and KEPT persisted for a claim shown in part) is acceptable until the scheduled core change. The benchmark suites still need approval.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Optional L1 wording fix (rag-engineer) and L4 test widening (test-engineer). Then docs (S19), then the one full `sbt check` by test-engineer.

Relevant files:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimRenderer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AnswerComposer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimTextLimitSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ShownTextSupport.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ClaimLengthAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/RuntimeInjectionSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/resources/benchmark/derive/README.md
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/model/Runtime.scala

Verdict: APPROVE WITH FINDINGS. B1 is closed by reading, with no blocking item; L1-L5 and I1 are non-blocking.
