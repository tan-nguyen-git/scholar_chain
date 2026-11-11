# Report 18: test-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T18:38:32.105Z

---

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 9, test-engineer round 6 (S12), `tests/**` only. Items: (1) remove the `take(2000)` mirror from ShownTextSupport; (2) add an over-length adversarial test through RuntimeWorlds; (3) reword the derive README line flagged in N9; (4) N7, the invented-name planner case in RuntimeInjectionSpec; (5) rerun `crossModuleTests/test`.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ClaimLengthAdversarialSpec.scala. Item (2), two tests through the real wiring: the known graph from `Known.world`, the Neptune adapter over its fake, and S3 and DynamoDB over their fakes. The test places more supporting works on the fake's coauthorship edges (15 per edge, or 12 work IDs of about 230 characters on R1-R3), so the real PATH_HOP sentences list 10 works plus "and N more". The question is "What is the shortest path between Mira Okafor and Lena Fischer?".
  - Test 1 builds one claim from 10 hop and path statements. It checks:
    - the full rendering is over 2000 characters;
    - the status is VERIFIED and the action KEPT, while `shownAction` and `ClaimRecord.shownAction` are WEAKENED;
    - the shown text is a whole-sentence prefix of the rendering, at most `MaxClaimTextChars`, with a space at the cut point of the full rendering;
    - every `scr:v1:` ID is whole and on the path, every work ID is a stored one and whole, the listing is the hop's first 10 stored works, and N equals the number of the others;
    - every other number is a stored number;
    - the uncertainty is exactly `lengthUncertainty(notShown, passed)`;
    - the evidence IDs are exactly the shown statements' items plus the identity items of the names written;
    - the records hold the model text and the full rendering;
    - no persisted S3 body or metadata and no DynamoDB item holds the model-text marker, the full rendering, or any held-back sentence. The default path and hop claims are taken out of the draft so this check is not vacuous.
  - Test 2 has two claims:
    - one whose only sentence is over 2000 characters: it is REMOVED, `removedForLength`, and kept in the report and records;
    - one with [overlong, joint, second hop]: the overlong sentence is dropped, the other two are shown whole, the action is WEAKENED, and the note says 1 of 3.
    - The summary must contain ", N removed as too long to show whole" and the matching uncertainty, with N recounted in the test from the rule. Nothing persisted holds "LONGCLAIM-" or the overlong sentence.

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ShownTextSupport.scala. Item (1).
  - `c.text != exp.take(2000)` is gone.
  - New `expectedSentences`, which re-renders the passed statements from the bundle.
  - New `wholeSentenceFit`, written in the test from the decided rule. It does not call `ClaimRenderer.fit` or the composer.
  - New `isWholeSentences`.
  - `contractProblems` now checks five things per shown claim: it equals the whole-sentence fit; it is at most `MaxClaimTextChars`; it starts and ends on rendered sentence boundaries; its evidence IDs are exactly those of the shown sentences; and it has the length note exactly when a sentence is held back.
  - It also checks that each KEPT or WEAKENED review is shown exactly when one whole sentence fits.
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/RuntimeInjectionSpec.scala. Item (4), N7. A comment explains that with `maxAttempts` 2, one mixed sequence only ever reaches the first two outputs.
  - The mixed run now asserts that: exactly `maxAttempts` SCHEMA_VIOLATION codes.
  - Each of the four bad outputs then runs on its own, repeated for every attempt. Each case must give RejectedPlan with no graph reads, no Neptune calls, no resolutions, no answer, and `maxAttempts` rejected calls.
  - The extra-field outputs must give SCHEMA_VIOLATION, and the invented name must give CONTENT_VIOLATION. The property was not weakened.
- /Users/roserobot456/Projects/scholar_chain/tests/resources/benchmark/derive/README.md. Item (3). "copied verbatim from the ... scratchpad" is replaced. The README now says:
  - the committed files are the reference, and the labels can be re-derived by running them on the listed inputs;
  - the scratchpad no longer exists, so the copies cannot be compared with the originals;
  - no recorded run replays the committed copies against the labels.
  - I left out the claim "checked by replaying and reproducing the counts", because I found no record of such a replay in STATE.md and did not run one. No label was changed. No sha256 was recorded.
- Launch scripts in my scratch area, not production: /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-round6-compile.sh, run-cross-module-round6.sh, run-cross-module-round6-fmt.sh.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` before each sbt run: empty every time.
- nohup `sbt --batch "crossModuleTests/scalafmtOnly <abs path>" x3 "crossModuleTests/Test/compile"`, log /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-round6-compile.log: four `[success]` lines, "compiling 5 Scala sources", EXIT=0. The only warnings in the new file are E175 "discarded non-Unit value", the same as in the existing specs.
- nohup `sbt --batch "crossModuleTests/test"`, log /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-round6.log.
- nohup `sbt --batch "crossModuleTests/scalafmtCheck" "crossModuleTests/Test/scalafmtCheck"`, log /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module-round6-fmt.log: two `[success]` lines, EXIT=0, no "isn't formatted properly" line.
- No full `sbt check` was run, and `.claude/.last-test-run` was not written.

TEST RESULTS (observed in cross-module-round6.log):
- `[info] Tests: succeeded 598, failed 0, canceled 0, ignored 0, pending 0`
- `[success] Total time: 585 s (0:09:45.0)` and `EXIT=0`.
- 598 = 596 (round 5) + 2 new. The rewritten N7 test is still one test.
- New and changed tests, by name:
  - ClaimLengthAdversarialSpec "B1: an over-length path claim shows a whole-sentence prefix, WEAKENED, ids and counts whole": PASS (160 ms).
  - ClaimLengthAdversarialSpec "B1: a single overlong sentence is dropped; a claim with no fitting sentence is REMOVED": PASS (25 ms).
  - RuntimeInjectionSpec "a planner output with extra fields, unknown operations or invented names is refused, bounded": PASS. Info line: `planner refusals per case: (extra cypher field,Set(SCHEMA_VIOLATION)), (extra reasoning field,Set(SCHEMA_VIOLATION)), (invented researcher name,Set(CONTENT_VIOLATION)), (unknown operation,Set(SCHEMA_VIOLATION))`.
  - Every other test using the stricter `contractProblems` (RenderedAnswerAdversarialSpec, RuntimeInjectionSpec and the other callers) passed.
- Failing tests: none. Defects found: none. B1 holds through the real wiring.
- Benchmarks (observed; both suites `approval=PENDING_HUMAN_APPROVAL`):
  - Known graph, 39 questions:
    - GRAPH (deterministic): passed 39, failed 0 of 39. By category: ABSTENTION_AMBIGUOUS 3/3, ABSTENTION_NO_EVIDENCE 1/1, ABSTENTION_UNKNOWN 1/1, BRIDGE_RESEARCHERS 4/4, COAUTHOR_BREADTH 6/6, COMMUNITIES 3/3, COMPONENTS 2/2, DIRECT_COLLABORATION 3/3, EVIDENCE_LOOKUP 2/2, INJECTION 4/4, INSTITUTIONS 1/1, MAX_TEAM_SIZE 3/3, SHORTEST_PATH 3/3, TEMPORAL_CHANGE 2/2, TOPICS 1/1.
    - SEMANTIC (hash embedder, not evidence of real quality): 33 questions reached the semantic stage, 24 with labels. Micro recall 100.0% (44 of 44), micro precision 51.2% (44 of 86), 18 summaries retrieved for questions with no relevant label.
  - DBLP 1k, 14 questions:
    - GRAPH: passed 14, failed 0 of 14. By category: ABSTENTION_AMBIGUOUS 2/2, ABSTENTION_UNKNOWN 1/1, COAUTHOR_BREADTH 3/3, COMPONENTS 3/3, DIRECT_COLLABORATION 2/2, MAX_TEAM_SIZE 1/1, SHORTEST_PATH 2/2.
    - SEMANTIC: not wired. 11 questions reached the stage, 0 labels, recall and precision n/a.

VALIDATION RESULTS: `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck` EXIT=0 (log above). The SubagentStop stale-marker block is expected under section 16.6; it is cleared by the phase's one full `sbt check`.

ASSUMPTIONS (not observed):
- The fit rule written in the test ("drop any single sentence over the limit; show the longest leading run of the rest that fits when joined by one space") is my reading of the rag round 5 decision in STATE.md and of the `ClaimRenderer.fit` doc comment. It agrees with production on every result in this run.
- The rendering inside the expectation still uses the production `ClaimRenderer.render` and `distinct`. So the contract proves "shown = whole-sentence fit of the rendering of the passed statements", not that the templates themselves are right. The token check in ClaimLengthAdversarialSpec checks IDs and numbers against the stored facts independently.
- More supporting works are added by changing the fake's edges, not by a new loaded export. The DBLP world was not used for the over-length test.

RISKS:
- Persistence is checked on the storage fakes only.
- The derive scripts are still not replayed against the benchmark labels in any recorded run (README now says so).
- Known open items from review #3 / rag round 5 are unchanged by this round, since they need a core change by domain-engineer: N1 (rendered-text hash), and recording WEAKENED in the persisted report.

MANUAL ACTION REQUIRED: none for this round. Benchmark approval stays with the human (PENDING_HUMAN_APPROVAL).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. No hook refusals were seen during this round.
NEXT GATE: narrow code-reviewer re-review of the B1 delta, including these test changes; then documentation; then the phase's one full `sbt check`.
