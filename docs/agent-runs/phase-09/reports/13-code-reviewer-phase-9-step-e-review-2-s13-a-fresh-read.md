# Report 13: code-reviewer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T17:11:05.076Z

---

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 9 step e, review #2 (S13). A fresh read-only re-review of the whole uncommitted Phase 9 tree: modules/core, modules/storage, modules/rag, prompts/, tests/. It checks whether review #1's findings F1-F7 are closed and against the spec gate (scholar_chain_spec.md:1566-1574).
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (reviewer has no Bash)
TEST RESULTS: none were pasted in the work order. I read these log lines myself:
- target/phase9-logs/core-fix.log:1178 "[info] Tests: succeeded 1151, failed 0, canceled 0, ignored 0, pending 0"; :1185 "EXIT=0"
- target/phase9-logs/storage.log:390 "[info] Tests: succeeded 278, failed 0, canceled 4, ignored 0, pending 0"; :397 "EXIT=0"
- target/phase9-logs/rag-round3.log:264 "[info] Tests: succeeded 236, failed 0, canceled 0, ignored 0, pending 0"; :270 "EXIT=0"
- target/phase9-logs/cross-module-round4.log:818 "[info] Tests: succeeded 584, failed 0, canceled 0, ignored 0, pending 0"; :821 "EXIT=0"
- No full `sbt check` log exists.
VALIDATION RESULTS:
- rag-round3.log:268 "[info] scalafmt: Checking 1 Scala sources (.../modules/rag)..." then EXIT=0. This check was incremental.
- rag-review-fix.log:256/258: checked 12 and 9 sources, EXIT=0.
- cross-module-round4-fmt.log:9: EXIT=0.

ASSUMPTIONS:
- Scala `Char.isControl` is `Character.isISOControl`, so it rejects only U+0000-001F and U+007F-009F. Zero-width and format characters (U+200B, U+00AD) therefore pass the DraftClaim validator (AnswerSynthesis.scala:82). I did not execute this.
- I worked out every bypass below by tracing the code by hand. None was executed. Each needs a failing test before the fix.
- These items rest on review #1 plus the passing logs, and I did not re-derive them line by line: the core goldens and GraphQueryName additions, and the storage runtime templates beyond NeptuneStatements.scala:222-273. The templates I did read use `$param` bindings and constant labels only.

RISKS:
- The threat model is the same as review #1's F1: a hosted model, or an instruction injected through retrieved text, writes the draft. The local rule model does not produce the drafts below.
- The spec gate needs APPROVE. Two blocking items remain open.

FINDINGS:

HIGH-1. F1 is not closed. Claims that state a ranking, relation or number still come out VERIFIED and KEPT with identity-only backing, or with numbers nobody checked. Owner: rag-engineer (fix); test-engineer (adversarial tests).
The classification gate in rule 8 has these holes:
- (a) Any token containing an underscore, or a `:` or `/` followed by more text, is deleted before every wording check.
  - Code: ClaimWording.scala:503 (`IdentifierToken = "\\S*(?:_|[:/](?=\\S))\\S*"`) and :509-516. That one `words()` function feeds unclassifiedIn, relationIn, rankingIn, substanceWordsIn and nameRunsIn.
  - Example: "Ada Lovelace is the top-ranked/most-cited researcher." with only a RESEARCHER_IDENTITY assertion. Every remaining word is NeutralWords or a name, so needsSubstance is false (ClaimVerifier.scala:975-980). Core expectedStatus counts an identity check as substantive (RuntimeAgents.scala:817-827), so the claim is VERIFIED and AnswerComposer.scala:108 shows the draft text verbatim.
  - The same works with "most_connected", "rank:1" and "coauthors:42". Numbers hide the same way: numbersWithUnits gives no number for a token that starts with a letter (ClaimVerifier.scala:336-340).
  - The STATE.md row 'Rag round 3' claim "every word of a claim (IDs removed) must be classified" is not true of the code. It removes any such token, not only IDs.
- (b) Any word starting with `#` or a digit, and any one-character word, counts as classified (ClaimWording.scala:189).
  - "#most", "#top" and "#coauthored" pass with no substance.
  - A word spelled one letter at a time also passes, for example "t o p", or "t\u200Bo\u200Bp" with zero-width spaces. With zero-width characters it displays exactly as "top".
- (c) A RESEARCHER_IDENTITY assertion may carry any `value` and `field`. `compare` ignores both (ClaimVerifier.scala:153-165). The number rule accepts a value from any assertion kind (:682), and unit binding checks only whether the field name contains the unit (:675-680).
  - "Ada Lovelace is the #1 researcher" with an identity assertion value=1 is VERIFIED.
  - "Ada Lovelace has been with 12 researchers" with an identity assertion field="size", value=12 is VERIFIED. "researchers" is in NeutralWords and is subtracted from HintWords (:156).
  - "Ada Lovelace's identity confidence is 0.99" passes whatever the stored confidence is.
  - An identity assertion with field "highly" or "cited" makes those words classified labels (:741). With any other substantive check passing, "... and is highly cited" verifies.
  - AnswerComposer.restate (AnswerComposer.scala:78-79) also prints a passed identity assertion's model-chosen field and value in WEAKENED text.
- (d) Digits from other scripts (Arabic-Indic "١٢", fullwidth "１２") pass the gate because `isDigit` is true, but NumberPattern and LeadingNumber are ASCII-only (ClaimVerifier.scala:317, :320).
  - "Ada Lovelace has ١٢ distinct coauthors" with a true COAUTHOR_COUNT=7 assertion is VERIFIED.
  - Magnitude suffixes are also unchecked: "12k coauthors" binds 12 to the coauthor count.
Required fix:
- Strip only tokens that are valid IDs.
- Treat `#`-words and runs of single letters as unclassified.
- Normalise or refuse format (Cf) and zero-width characters in claim text.
- Make identity and title assertions with a field or value fail.
- Parse non-ASCII digits, or refuse claims that contain them.
- Refuse letters glued to a number unless they are a known unit or ordinal suffix.
- test-engineer adds one failing test for each case above.

HIGH-2. F2 is not closed: one named researcher can be bound to another researcher's value. Owner: rag-engineer; test-engineer.
- A claim names one resolved researcher (Ada), asserts Ada's identity, and asserts COAUTHOR_COUNT with an explicit subjectId of another researcher (Top) whose metric fact is in the bundle, for example from a ranking scan.
  - compare passes (ClaimVerifier.scala:174).
  - Rule 5 applies only when subjectId is empty (:591).
  - strayNames passes because Ada is in `subjects` through the identity assertion (:709-716).
  - The `named`/`uncovered` check runs only when namedCount >= 2 (:959-960).
  - Result: "Ada Lovelace has 40 distinct coauthors" is VERIFIED with Top's value.
- In a ranking answer, "Lena_Fischer (R3) has DISTINCT_COAUTHOR_COUNT = 12" also verifies. The underscore removes the name from `words()`, and nameRunsIn needs letter-only tokens (ClaimWording.scala:615).
- Community and NumericValue assertions with no subject, on facts with no researcher ID (community or component summaries), are not attributed to anyone (:254-256, :290). "Ada Lovelace belongs to a community of 12 members" can cite an unrelated community summary.
Required fix:
- Every named researcher must be the subject of a passing substantive assertion, whatever namedCount is.
- Every researcher subject of a substantive assertion must be named in the text.
- Group-level values must be tied to the named researcher's own group.

MEDIUM-3. For an unresolved name in a ranking answer, `nameWords` holds the tokens of every identity in the bundle (ClaimVerifier.scala:727-728). Those tokens are free words for every claim, including claims that do not assert those identities. A name token that is also a common English word becomes free vocabulary. Owner: rag-engineer. Fix: count only the names of asserted or attributed researchers as known words.

LOW-4. `AuditWrite.complete` is true when no audit object store is configured (AuditStage.scala:33, :333). So complete=true does not by itself mean the audit object was written. The behaviour is documented at :16-18. Owner: rag-engineer. Fix: add an explicit `auditPersisted` flag, or treat a missing audit port as incomplete. The services composition root must also require it.

LOW-5. storage.log comes from step b, before the core D6 change. storage/test was not rerun alone afterwards. It is covered only by compilation in crossModuleTests and by the pending full `sbt check`. Owner: test-engineer (full check).

PROCESS:
- The rag-engineer reported rewriting ClaimVerifier.review once with Python in Bash. That breaks the "Edit tool only" rule (STATE.md:56; agents.md 16.4 spirit), and the format hook did not run on that write. Later scalafmtCheck runs passed (rag-review-fix.log:256-260). I cannot verify the content of that rewrite apart from the current file. The human should judge it.
- The derive scripts' README says they were "copied verbatim" and "No label was changed" (tests/resources/benchmark/derive/README.md:4-5). That is UNVERIFIED: STATE.md:29 says they were not diffed against the originals. Labels are "read off this output by hand" (README:30-31).

VERIFIED HOLDING (read from code):
- F3: allowlist that fails closed (RuntimeConfig.scala:198-207, SemanticContextAgent.scala:242-246), with the hash recheck.
- F5: rows of another graph policy are dropped (GraphAgents.scala:130).
- F6: plans over the maxOperations ceiling are refused (QueryPlanner.scala:207, :295-304).
- F7/D1: the audit body holds full sources (AuditStage.scala:160-175); object metadata is run-level only (:128-135, :301-319); the cap is checked in RuntimeConfig.errors (:209-224), which runs on every workflow run (CollaborationWorkflow.scala:140).
- Graph access goes only through core GraphRead plus the allowlist (GraphGate.scala:57-101).
- The resolver abstains when more than one candidate is above the floor or the lookup was truncated (ResearcherResolver.scala:24-37, 72-83).
- Composer: a numerical claim is refused with no evidence IDs (AnswerComposer.scala:136-141); REMOVED claims are kept out of the answer.
- Prompt 1.1.0: the file and the hash pin are tested (PromptRegistrySpec.scala:18-66); 1.0.0 is retired and its hash kept; the question is passed only as data.
- Module boundaries: rag main imports no storage, spark, hadoop or services code; storage has no rag import.
- No secret values found. The only key-like literal is the documented AWS example key in a test, tests/adversarial/EmbeddingAdversarialSpec.scala:254.

KNOWN GAPS ACCEPTED FOR LATER (not blocking):
- F8 (core doc wording and Phase 7 maxHops), domain-engineer.
- F9 (unbounded SHORTEST_COAUTHOR_PATH traversal; UNVERIFIED on Neptune), storage-engineer.
- Prompt 1.2.0 and hosted-model evaluation not scheduled.
- Semantic retrieval not wired on DBLP.
- Benchmark suites PENDING_HUMAN_APPROVAL (decision 12).
- No loader writes the runtime projection.
- Timeouts discard late results but do not interrupt them.

VERDICT: REJECT
MANUAL ACTION REQUIRED: The human judges the Python-in-Bash rewrite, approves the benchmark suites, and decides on the stricter-vocabulary rule for hosted models.
BLOCKED-ON OWNER: rag-engineer (HIGH-1, HIGH-2, MEDIUM-3, LOW-4); test-engineer (adversarial tests for HIGH-1 and HIGH-2, then the full check).
BLOCKED-ON EVIDENCE: ClaimWording.scala:189, :503, :509-516; ClaimVerifier.scala:153-165, :317, :320, :336-340, :591, :675-682, :709-716, :727-728, :959-980; AnswerComposer.scala:78-79, :108; RuntimeAgents.scala:817-827.
NEXT GATE: rag-engineer fixes, then rag/test, then test-engineer adds adversarial tests and runs crossModuleTests/test, then a fresh code-reviewer re-review, then docs, then one full `sbt check`.

Single verdict line: REJECT. HIGH-1 (F1 not closed: identifier stripping, `#`-words and single letters, value/field on identity assertions, non-ASCII digits) and HIGH-2 (F2 not closed: a single-name claim can carry another researcher's value) are open; owner rag-engineer.
