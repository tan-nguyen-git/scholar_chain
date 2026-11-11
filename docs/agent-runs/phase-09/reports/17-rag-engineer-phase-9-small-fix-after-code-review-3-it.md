# Report 17: rag-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T18:19:28.216Z

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 9 small fix after code review #3, items B1 (blocking), N3, N4, N5 and N7 (rag side). S10. Only `modules/rag/**` was edited.

Summary: the blocking cut (B1) is gone. A claim is now shown only as whole sentences. N3, N4 and N5 are fixed, and the N7 test name is corrected. `rag/test` passed (237 succeeded, 0 failed) and both format checks passed. One part of B1 differs from the work order, because core does not allow it. It is explained under B1 and needs your decision.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimTextLimitSpec.scala (11 tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-rag-round5.sh (launch script)

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimRenderer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AnswerComposer.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/CollaborationWorkflowSpec.scala (N7: test name and comment only)

Per-item fix:

- **B1, the claim text limit.**
  - **The limit has no core constant.** Core's `AnswerClaim` validator (`modules/core/.../model/Runtime.scala` lines 533-564) checks only that `text` is not blank. It defines no length limit, and no core claim-text constant exists. So the limit is one named rag constant, `ClaimRenderer.MaxClaimTextChars = 2000`, documented as the runtime's own bound. The literal `take(2000)` is removed from `AnswerComposer`. If you want the limit to be a core rule, that is a domain-engineer change.
  - **`ClaimRenderer.fit(statements, limit)`:**
    - A sentence is never cut.
    - Any single sentence longer than the limit is dropped.
    - Of the rest, the longest leading run whose joined text fits is shown, in order. Every later sentence is not shown.
    - `RenderedStatement` gets `statements: Int = 1`, and `distinct` adds the counts, so the not-shown count is a count of statements.
  - **`ClaimReview` changes:**
    - `fitted` holds the split sentences.
    - `shown` is true only when at least one whole sentence fits.
    - `shownText` and `shownEvidenceIds` cover the shown sentences only, so dropped sentences add no evidence IDs. The identity items of shown names are still included.
    - New members: `notShownForLength`, `removedForLength`, `shownAction` and `fullRendering`.
  - **`ClaimRecord` (in memory, not persisted)** gains three fields with defaults, added at the end: `fullRendering`, `shownAction` and `notShownForLength`. The model text and its hash are kept there exactly as before.
  - **Answer composition (`AnswerComposer`):**
    - The text is passed whole.
    - A claim shown in part gets a fixed note, `AnswerComposer.lengthUncertainty(notShown, passed)`: "WEAKENED: k of the n supported statement(s) are not shown, because a claim text holds at most 2000 characters and a sentence is never cut; every statement is kept in the verification report."
    - A claim with no sentence that fits is removed. The summary then adds ", N removed as too long to show whole" (only when N > 0, so existing summary strings do not change). The answer uncertainty adds a matching sentence, plus one line for claims shown in part.
  - **Deviation for your decision: a fully verified claim cannot be marked WEAKENED.** Core allows only KEPT for a VERIFIED claim (`ClaimVerification.permittedActions`, `RuntimeAgents.scala` ~line 832). So for an over-length claim whose statements all verified:
    - the verification record stays VERIFIED and KEPT;
    - the answer claim keeps status VERIFIED and carries the WEAKENED note;
    - `ClaimReview.shownAction` and `ClaimRecord.shownAction` are WEAKENED.

    I did not invent a failed check to force the status down, because that would misstate the evidence. Recording WEAKENED in the report would need a core change (domain-engineer).
  - **Tests:**
    - the over-limit claim shows a whole-sentence prefix of at most 2000 characters;
    - every shown sentence is complete and ends with "and 3 more.", and the next character is a sentence break;
    - the not-shown count is right, and the evidence IDs are exactly those of the shown sentences;
    - `records` holds the full rendering;
    - a single overlong sentence is dropped, and a claim with no fitting sentence is removed and counted;
    - a claim within the limit is unchanged;
    - two renders are byte-identical JSON.
- **N3, unsafe display names.** `BundleNames.displayable` rejects a name that is empty after trimming, or that holds a control, format (Cf, which covers bidi and zero-width marks), line or paragraph separator, surrogate, private-use or unassigned code point.
  - `BundleNames.of` skips such names, and `name` and `evidenceOf` filter again and trim.
  - An unsafe name falls back to "Researcher <id>" and adds no identity item.
  - The identity templates that read the name directly also use the filter. They render "The question's name is resolved to researcher <id> ...", "Researcher <id> has identity confidence ..." and "The question's name matched researcher <id> ...".
  - Tests: 3.
- **N4, small numbers.** `fmt` keeps the "%.4f" format (Locale.ROOT) when |v| >= 5e-5 or the value is not finite.
  - Smaller non-zero values use 4 significant digits: plain down to 1e-12 (`0.00001234`), scientific below that (`4.941E-324`). Output is ASCII only.
  - Whole numbers and "0.9000" are unchanged. Test: 1.
- **N5, largest team of 0.** A largest-team statement with a stored value of 0 now renders "<who> has no coauthor on any paper in window W (MAXIMUM_COAUTHORS_ON_ONE_PAPER 0: no works, or only single-author works)." The sentence is correct either way, because core defines 0 as "0 when there are no works". Values above 0 render as before ("8 members" for 7). Test: 1.
- **N7.** `CollaborationWorkflowSpec` ~line 198 is renamed to "... is REMOVED as UNSUPPORTED, and the answer says so". The ~line 243 comment now says the LABELLED action is no longer used.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"`: no output, so no sbt was running.
- `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-rag-round5.sh`, which runs `sbt --batch "rag/test" "rag/scalafmtCheck" "rag/Test/scalafmtCheck"` and logs to /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-round5.log. I waited with an until-loop in the background.
- The format hook (`rag/scalafmtOnly`) ran after each edit, with no block.
- No full `sbt check` was run, no marker was written, and no python, sed or perl was used on sources.

TEST RESULTS (from rag-round5.log):
```
[info] Total number of tests run: 237
[info] Suites: completed 16, aborted 0
[info] Tests: succeeded 237, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[info] scalafmt: Checking 3 Scala sources (.../modules/rag)...
[success] Total time: 1 s, completed Nov 11, 2026, 12:18:34 PM
[info] scalafmt: Checking 2 Scala sources (.../modules/rag)...
[success] ...
EXIT=0
```
- 237 = the earlier 226 + 11 new tests in ClaimTextLimitSpec. All 11 are listed as passed in the log, lines 144-155.
- There is no "isn't formatted properly" line. The format check was incremental: 3 main and 2 test sources.

VALIDATION RESULTS: No retrieval or groundedness evaluation was run, because no prompt or retrieval logic changed. The prompt is still 1.1.0 and is unchanged. There are no new evaluation scores.

ASSUMPTIONS (not observed):
- Reading "drop that sentence" as dropping every overlong sentence, then showing the leading run of the rest that fits. A strict leading-prefix reading would remove a whole claim whose first sentence is overlong.
- The tests/ impact below was worked out by reading the code. I did not run `crossModuleTests`.
- I did not open services code to check whether it relies on the claim text being at most 2000 characters. The grep found no `modules/services/src/main/scala` path, so no services code was checked. The new code never shows more than 2000 characters.

RISKS:
- The report and the answer status still say VERIFIED for a claim shown in part. Only the uncertainty note, `shownAction` and the in-memory record say WEAKENED (see the B1 deviation).
- The display filter now changes any rendering that included an unsafe directory name, and `fmt` changes the rendering of values below 5e-5. Neither occurs in the current fixtures, which is consistent with 0 regressions.
- The not-shown count says "k of the n supported statement(s)". When statements merge into one sentence, k counts every merged statement.

Expected tests/ impact (for test-engineer):
- `tests/adversarial/ShownTextSupport.scala:57` compares `c.text != exp.take(2000)`. It should drop the mirror and compare with `ClaimRenderer.join(ClaimRenderer.fit(distinct(...)).shown)`, or with `review.shownText`. Claims within the limit are unaffected.
- An over-length adversarial test is still to add.
- Any tests/ assertion that a VERIFIED shown claim has `uncertainty == None` holds only for claims within the limit.
- Assertions that pin an identity sentence built from an unsafe name, or a "0.0000" number, would change. None is known.
- `ClaimRecord` and `RenderedStatement` only gained fields with defaults, so existing construction still compiles.

MANUAL ACTION REQUIRED: Decide whether VERIFIED claims shown in part should be recorded as WEAKENED in the verification report. That needs a core `permittedActions` change by domain-engineer. Also decide whether the claim text limit should be a core constant.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. Expected SubagentStop stale-marker block (section 16.6): the marker is written only by the full `sbt check`, and I did not write it.
NEXT GATE: test-engineer round 6 (ShownTextSupport mirror and an over-length test), then a narrow code-reviewer re-review of the B1 delta, then docs, then the one full `sbt check`.
