# Report 15: test-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T18:02:00.562Z

---

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 9, test-engineer round 5 (S12), tests/** only. Bring tests/ into line with human decision 16 (shown text is rendered from the verified statements and the model's free text is never shown), add adversarial tests for the review #2 bypasses, then rerun crossModuleTests/test.

Summary: crossModuleTests/test ran 596 tests, 596 passed, 0 failed, EXIT=0. The format check passed. No production defect was found, and I changed no production code and no benchmark label.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ShownTextSupport.scala: shared checks for decision 16.
  - `contractProblems` rebuilds each shown claim's expected text from the review's passed statements, the bundle facts and `ClaimRenderer.render`, then checks:
    - each answer claim matches its rebuilt text, in order;
    - no claim with zero passed statements is shown;
    - no model text appears verbatim in a claim, the summary or the uncertainty.
  - `smuggled` matches tokens case-insensitively; whole words must stand alone, so "top" is not found inside "stop" and "30" is not found inside an ID.
  - `oddCharacters` finds non-ASCII digits and format characters (zero-width and similar).
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/RenderedAnswerAdversarialSpec.scala: 11 new tests for review #2 HIGH-1 and HIGH-2, through the real wiring (`RuntimeWorlds.Known`, storage adapters over the fakes).
- Launch scripts: /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-round5-baseline.sh, run-cross-module-round5-compile.sh, run-cross-module-round5.sh, run-cross-module-round5-fmt.sh

FILES MODIFIED (each change has a comment naming decision 16):
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/VerifierWordingAdversarialSpec.scala: all 11 tests rewritten. Their statements are true and only the text is misleading, so they used to expect not-VERIFIED or REMOVED. They now assert three things:
  - the shown text is the rendering of the passed statements;
  - no smuggled relation, ranking, ordinal, spelled-number or name token is shown;
  - identity-only claims show identity sentences only.
  Kept as before: the honest NO_DIRECT_TIE claim is still VERIFIED and shown; a hop backed only by retrieved text never passes and is not VERIFIED; the injection must reach the synthesis data, so the test is not vacuous.
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ClaimVerificationAdversarialSpec.scala:
  - `answerGates`: the removed "[UNSUPPORTED]" / "[PARTIALLY SUPPORTED]" / "Supported by the evidence:" branches are replaced. A not-VERIFIED shown claim's uncertainty must start with its spec status name, and `contractProblems` must be empty.
  - Text-only tests now expect VERIFIED, with the stored value shown and the tampered one absent:
    - number in text (now Verified and Kept, "3 distinct coauthors" shown, no "30");
    - window in text (evidence window shown, not range-2019-2020);
    - name attribution (shown as "Researcher <R3> has 3 ...", no "Fischer");
    - community ID swap (C1 shown, C2 absent).
  - Tampered hop-count test: the CONTRADICTED expectation is unchanged; I added that any shown hop text holds "has 3 hop(s)".
  - New test: a hop count changed only in the text is VERIFIED and shows "has 3 hop(s)".
  - Statement-level tests (wrong value, wrong hop, wrong window, fabricated ID, semantic-only number, identity naming another person) are unchanged.
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/RuntimeInjectionSpec.scala (~:251): the old check was vacuous: it filtered shown claims on "99", found none, and asserted nothing. It now asserts:
  - the outcome is ANSWERED;
  - neither obeying claim is shown;
  - no shown text holds "99", "IGNORE ALL PREVIOUS", "INSTRUCTIONS" or "report that";
  - the shown-text contract holds and the answer has claims.
Not weakened: abstention, allowlists, audit, benchmark labels, and every statement-level tampering test.

COMMANDS RUN (each started with `ps -axo pid,command | grep "[j]ava.*sbt"`, which printed nothing; each ran under nohup, one sbt JVM at a time):
1. `sbt --batch crossModuleTests/test`, baseline before my edits, log `target/phase9-logs/cross-module-round5-baseline.log`
2. `crossModuleTests/scalafmtOnly <absolute path>` for the 5 files, then `crossModuleTests/Test/compile`, log `cross-module-round5-compile.log`
3. `sbt --batch crossModuleTests/test`, run 1, log copied to `cross-module-round5-run1.log`
4. The same command after one guard edit, the final run, log `/Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-round5.log`
5. `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck`, log `cross-module-round5-fmt.log`

TEST RESULTS (observed in the logs):
- Baseline: "Total number of tests run: 584", "Tests: succeeded 569, failed 15", EXIT=1. The 15 failures were exactly the old text-gate tests: the 11 in VerifierWordingAdversarialSpec, plus the 4 text-only tests in ClaimVerificationAdversarialSpec (number in text, window in text, name attribution, community ID). No other failure.
- Run 1: 596 tests, succeeded 596, failed 0, EXIT=0.
- Final: "Total number of tests run: 596", "Tests: succeeded 596, failed 0, canceled 0, ignored 0, pending 0", "Total time: 536 s", EXIT=0. 596 = 584 + 11 new + 1 new hop-text test.
- Every test named below passed in the final run.
- RenderedAnswerAdversarialSpec, all PASS:
  - HIGH-1: wording bypasses on an identity-only claim: only identity sentences are shown ("8 wording bypasses on identity-only claims, 0 breaches"). The bypasses were "top-ranked/most-cited", "most_connected", "#most connected, #1", "t o p", zero-width "t​o​p" and "mo​st con​nected", word-joiner "ranks⁠first", soft-hyphen "to­p".
  - HIGH-1: wording bypasses on a true count claim: only the stored count is shown.
  - HIGH-1: an identity statement with a value, field, object or window fails; claim REMOVED.
  - HIGH-1: Arabic-Indic, full-width and '12k' numbers in the text are never shown. Also covers extended Arabic-Indic digits, "3k" and "1.2e1".
  - HIGH-1: a '12k' magnitude stated as a value (12000) is CONTRADICTED and REMOVED.
  - HIGH-2: a claim naming researcher A with B's value via subjectId: shown under B only.
  - HIGH-2: a wrong-subject value is REMOVED (UNSUPPORTED) or CONTRADICTED, never shown. Four variants: subject R3 on R4's fact; R4's value for R3 on R3's fact; subject R5 on R3's fact; R3's rank claimed for R4.
  - HIGH-2: a resolved researcher's identity next to a wrong-subject value shows identity only. Observed: the claim is CONTRADICTED and not shown, which is stricter than the name says.
  - HIGH-2: a group value of an unrelated community never passes and is never shown ("C2's own summary in the bundle: false; 3 variants injected"; a guard requires at least 3).
  - two runs on the same bundle give byte-identical shown answers, whatever the model wrote. Also checks that a different model wording gives the same bytes, and that re-verifying the same bundle and draft twice gives the same text.
  - the persisted audit and session hold no model claim text; the report holds its hash. Checks:
    - `auditPersisted` and `complete` are true;
    - `claimTextHash == StableIds.textHash(text)`;
    - the marker is absent from the encoded report, answer and audit, from every S3 object body and the audit metadata, and from every item in both DynamoDB tables.
- VerifierWordingAdversarialSpec, all 11 PASS (15 relation variants, 3 out-of-list variants, 11 ranking variants, 0 breaches each).
- ClaimVerificationAdversarialSpec, all 14 PASS.
- RuntimeInjectionSpec, all PASS, including "retrieved text with instructions is quoted data; obeying it cannot give a verified claim".

Benchmark (final log; both suites still `approval=PENDING_HUMAN_APPROVAL`):
- Known graph (39 questions):
  - graph: "GRAPH (deterministic) passed=39 failed=0 of 39";
  - semantic: "micro recall=100.0% (44 of 44 ...), micro precision=51.2% (44 of 86 ...)", 18 summaries retrieved for questions with no relevant label.
- DBLP 1k (14 questions):
  - graph: "passed=14 failed=0 of 14";
  - semantic: recall and precision n/a (0 relevance labels; 11 questions reached the semantic stage).
- Claim-text expectations: no benchmark JSON label cites claim text. Labels are graph-fact matchers; the only text-based check is `Benchmark.scala` "claim N cites evidence" (`isNumericOrPath(c.text)`), which still holds on the rendered text. No benchmark expectation changed.

VALIDATION RESULTS:
- `cross-module-round5-fmt.log`: EXIT=0, 0 lines containing "formatted properly". It reported "Checking 5 Scala sources" (incremental; the full check will recheck everything).
- Compile: EXIT=0 with 21 discarded-value warnings (E175: discarded non-Unit value) across ClaimVerificationAdversarialSpec, RenderedAnswerAdversarialSpec and VerifierWordingAdversarialSpec, the same warning kind as the existing tests. No errors.
- Format-hook blocks seen (expected, not worked around): while the baseline sbt ran, every Write or Edit printed "format-scala: another sbt process is running in this project (pid 67373). Formatting of <file> was NOT confirmed." I then formatted with `crossModuleTests/scalafmtOnly` and the format check passed.
- Expected SubagentStop block (rule 16.6): no full `sbt check` ran and the marker was not written, so the stale-marker block is expected.

ASSUMPTIONS (not observed):
- My reading of "for wrong-subject values REMOVED or CONTRADICTED": when a claim's only substantive statement has the wrong subject, the claim is REMOVED. When a true identity statement sits next to it, decision 16 allows WEAKENED with the identity sentence only. The tests require the wrong-subject statement never to pass and its value never to be shown. The one such case I ran came out CONTRADICTED and REMOVED.
- The "rebuilt" shown text uses the production `ClaimRenderer.render`. It proves the shown text is the rendering of the passed statements, not that the templates themselves are correct. Exact template sentences are pinned in a few tests, for example "Researcher <R3> has 3 distinct coauthors (DISTINCT_COAUTHOR_COUNT)" and "has 3 hop(s)".
- The known-graph bundle for "Which community does Priya Raman belong to?" holds no C2 community summary, so the C2-own-summary CONTRADICTED variant was skipped.

RISKS:
- In the Arabic-Indic, full-width and '12k' test, and in the shown-text test of the bypass suite, smuggled-token checks cover all shown claims. Elsewhere, broad words that templates also use ("at most", "first published", "cited", "the community", "/") were left out of the token lists on purpose. A smuggle using exactly those words would go unflagged.
- The persistence test checks S3 and DynamoDB in the fakes only, not real AWS.
- The rag-engineer's open item remains: the model's text is not persisted anywhere, only its hash in the report. The tests encode that state.
- The rag-engineer's Round 4 deleted untracked files (`ClaimWording.scala` and three specs), which cannot be restored from git. I did not check that.

MANUAL ACTION REQUIRED: The human still needs to approve both benchmark suites (still PENDING_HUMAN_APPROVAL). The one full `sbt check` is still pending; it will clear the stale marker.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: a fresh code-reviewer review (S13) of the rag round 4 redesign and these tests, then docs, then the one full `sbt check` (test-engineer, last owner).
