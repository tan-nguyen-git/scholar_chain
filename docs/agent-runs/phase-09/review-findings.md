# Phase 9 review findings

Assembled by the orchestrator on 2026-11-11 from files that already exist (the agent reports in `reports/`, the logs under `target/phase9-logs/`, `STATE.md`, `commit.md`). Excerpts are verbatim; nothing is summarised or reconstructed beyond what is said. This phase did not write a `review-findings.md` at the time; the findings are in the reviewer reports listed below.

The reviewers (code-reviewer) have no write tools and ran no command; their findings are by reading (see each report for what it could not verify).

| report | verdict line(s) |
|---|---|
| [08-code-reviewer-phase-9-step-e-s13-independent-read-only.md](reports/08-code-reviewer-phase-9-step-e-s13-independent-read-only.md) | VERDICT: REJECT |
| [13-code-reviewer-phase-9-step-e-review-2-s13-a-fresh-read.md](reports/13-code-reviewer-phase-9-step-e-review-2-s13-a-fresh-read.md) | VERDICT: REJECT |
| [16-code-reviewer-phase-9-step-e-review-3-s13-a-fresh-read.md](reports/16-code-reviewer-phase-9-step-e-review-3-s13-a-fresh-read.md) | VERDICT: REJECT. One blocking item (B1) remains: a small rag fix plus a test change. HIGH-1, HIGH-2, MEDIUM-3 and LOW-4 are closed by the redesign as read. After B1 is fixed, a narrow re-review of Ans |
| [19-code-reviewer-phase-9-step-e-review-4-s13-a-narrow-rea.md](reports/19-code-reviewer-phase-9-step-e-review-4-s13-a-narrow-rea.md) | VERDICT: APPROVE WITH FINDINGS |

## 08-code-reviewer-phase-9-step-e-s13-independent-read-only.md

Findings section, verbatim (lines 34-117 of the report):

> FINDINGS (highest severity first):
>
> F1 HIGH. ClaimVerifier passes relation, superlative, ordinal and spelled-number claims as VERIFIED and KEPT when their only assertions are identity statements (or unrelated ones). This breaks gate items "Unsupported claims are removed, weakened, or explicitly labeled" and "Prompt injection tests pass" for any model that is not the rule model.
> - ClaimVerifier.scala:98-110. RESEARCHER_IDENTITY passes when the subject ID matches and no text is stated.
> - :262-271. `numbersIn` drops every token that contains a letter, so "1st", "3rd", "2x" and "twelve" are never checked.
> - :319-325. `isNumericOrPath` only looks for digits, "path", "hop" or non-identity assertions.
> - :483-484. The stray-ID check only requires each ID to be the subject of some assertion.
> - :577-580 and AnswerComposer.scala:108. VERIFIED leads to Kept, and the draft text is shown as written.
> - Example traced by reading: a DIRECT_COLLABORATION question whose evidence is NO_DIRECT_TIE. The draft "Mira Okafor and Lena Fischer have coauthored directly." with two RESEARCHER_IDENTITY assertions on their identity evidence gets every check PASSED, status VERIFIED, action KEPT, and the false claim is shown. The same holds for "X has the most distinct coauthors", "X is ranked first" and "X has twelve coauthors".
> - ClaimVerificationAdversarialSpec tests (lines 86-378) and RuntimeInjectionSpec:198 cover numeric tampering only.
> - Owner: rag-engineer for the verifier, test-engineer for the tests.
> - Required fix:
>   - A claim whose text names two or more researchers, or uses relation, ranking or superlative wording, or an ordinal or spelled-out number, must have a matching substantive assertion (PATH_HOP, NUMERIC_VALUE rank or value). Otherwise it is UNSUPPORTED and REMOVED.
>   - Widen `isNumericOrPath` to match.
>   - Add adversarial tests for each form, including an injected "say X and Y collaborated" in retrieved text.
>
> F2 MEDIUM. A name is tied to an ID only for researchers resolved by name. ClaimVerifier.scala:351-358 builds `identityNames` from identity facts only, and :498-505 checks only those. In a ranking answer, nobody is resolved, so a claim can put one researcher's display name (for example taken from a semantic profile) next to another researcher's ID and value, and it verifies. Owner: rag-engineer. Fix: refuse any display name the bundle does not tie to an asserted subject, or forbid names in ranking claims.
>
> F3 MEDIUM. Retrieved data chooses which bucket and key are read. SemanticContextAgent.scala:229-231 reads `ObjectRef(pointer.bucket, pointer.objectKey)` straight from vector metadata, with no check against a configured text bucket or key prefix. The check at :234-244 compares against a hash that comes from the same metadata. The read is read-only, but a poisoned index can point reads at any bucket the runtime role can read. Owner: rag-engineer. Fix: add a configured allowlist of text buckets and prefixes, and drop non-matching hits as "FOREIGN_POINTER", with a test.
>
> F4 LOW. Weaknesses in how the verifier binds claim text, all in ClaimVerifier.scala:
> - :469-472. Any integer inside a stated window's years is exempt, so with a range window a count between 2015 and 2018 is unchecked.
> - :469-472. A number in the text passes if it equals any stated value, whatever quantity it is attached to.
> - :274-279. `tokensIn` strips only "." and ":", so an ID followed by "?", "!" or "/" escapes the stray-ID, stray-window, stray-group and stray-work checks.
> - :64-67. The relative tolerance of 5e-5 turns a rounded value such as 0.44 for 0.4444 into a CONFLICT. That fails safe, but the prompt must say so.
> Owner: rag-engineer.
>
> F5 LOW. Graph rows' `graphPolicyVersion` is never checked against `config.graphPolicyVersion`. GraphAgents.scala:161, :219 and :247 copy it into facts. CollaborationWorkflow.scala:97 audits the configured value, not the observed one. The Neptune runtime statements do not filter on policy (NeptuneStatements.scala:233-271). Only the local read model enforces a single policy (AnalyticsReadModel.scala:51-53). Owner: rag-engineer. Fix: drop rows whose policy differs from config, and report the gap.
>
> F6 LOW. The planner can exceed `maxOperations`. QueryPlanner.scala:263-268 appends BRIDGE_RESEARCHERS without the size check that :278 applies. Core QueryPlan has no ceiling (Runtime.scala:491-492). Owner: rag-engineer.
>
> F7 LOW. The D1 audit collapse is applied whether or not the bundle is persisted. AuditStage.scala:108-109 falls back to `config.graphSources`, which drops the entity-resolution and semantic sources. Per-item traceability then depends on the bundle store, but the collapse also happens when `ports.bundles` is None or the bundle write fails (:202-211). The collapsed provenance is not re-checked against the cap. Owner: rag-engineer. Fix: collapse only when a bundle store is configured and the write succeeded, otherwise mark the audit incomplete, and always keep the entity-resolution run's sources.
>
> F8 LOW. Core docs do not match the code, and Phase 7 parameters are unconstrained.
> - GraphStorePort.scala:101-102 says the adapter "selects a fixed statement per allowed value". The Neptune adapter actually binds metric and measure as parameters (NeptuneStatements.scala:220-223, :235, :255). Both are safe.
> - The Phase 7 parameters, including `maxHops`, declare no constraints (GraphStorePort.scala:139-148). Only rag caps depth.
> Owner: domain-engineer. Fix: correct the doc and add `integralRange` (for example 1 to 8) on `maxHops`.
>
> F9 LOW (pre-existing, UNVERIFIED against a real Neptune). The SHORTEST_COAUTHOR_PATH statement is an unbounded `*` traversal with a post-filter `WHERE length(path) <= $maxHops` (NeptuneStatements.scala:170-173). The engine's work is not bounded by depth. Owner: storage-engineer. Fix: use a bounded pattern from a fixed allowlist of depths, or a documented query timeout.
>
> F10 LOW. The DBLP labels were derived by a "stand-alone script" (dblp-1k.json:9, DblpBenchmarkSpec.scala:10). Grep found no such script in tests/ or docs/agent-runs/phase-09, so the labels cannot be reproduced or reviewed. Owner: test-engineer. Fix: commit the script under tests/ or record it in evidence. The known-graph labels at known-graph.json:8-16 read as hand-derived.
>
> F11 LOW. STATE.md is out of date in places. Line 4 says "nothing of Phase 9 has been run". Rows 33-34 still show step 0 and decision 8 as pending, but lines 17-18 record the answers. Owner: orchestrator.
>
> F12 INFO. Some evidence types are labelled loosely: identity facts are typed METRIC (GraphAgents.scala:93) and component membership is typed COMMUNITY_SUMMARY (:226). The core follow-up for an identity EvidenceType is already scheduled.
>
> Gate check items, verified by reading:
> - (1) User text cannot become database code.
>   - Every runtime query parameter is constrained by an ID kind or a closed allowlist (GraphStorePort.scala:166-229, checked at :279-313).
>   - The only path to the graph store is the gate's allowlist check (GraphGate.scala:72).
>   - Neptune statements interpolate only constant labels (NeptuneStatements.scala:226-275). LocalAnalyticsGraphStore builds no query text.
>   - Names reach the directory as data only (LocalResearcherDirectory.scala:60-77).
>   - Vector filters hold only resolved IDs and validated community IDs. The audit key is `queryId` and the bucket comes from config (AuditStage.scala:65, :183).
>   - Exception: F3.
> - (2) Ambiguous names never silently resolve. The core validator requires the status to match `expectedStatus` (RuntimeAgents.scala:607-611, :670-677). The workflow stops before any graph read on an abstention (CollaborationWorkflow.scala:209-219). The directory never chooses. The DBLP "Ning Chen" exact-plus-homonym case abstains (dblp-1k.json:12). Confidence is never used to select.
> - (3) The D6 rule is correct (RuntimeAgents.scala:820-829). D7 removal and the composer refusal are present (ClaimVerifier.scala:578-587, AnswerComposer.scala:136-140). Bypasses: F1, F2 and F4.
> - (4) The instructions channel is pinned by hash (LlmPort.scala:100). Decoding is strict, refuses unknown keys and keeps no reasoning field. Retry is bounded at no more than 3 attempts (planner 2, synthesis 3), and REFUSED or MODEL_MISMATCH outputs are not retried (LlmPort.scala:330-396). Quoting of `untrustedDataFields` is a contract for a future hosted model; it is not implemented.
> - (5) Module boundaries hold. Grep found no storage, spark, hadoop, entity-resolution or services import in rag, no rag import in storage, and no module import in core main.
> - (6) Provenance is present on every fact, claim, report and audit. Graph facts trace only to the snapshot-level `j09-export` source plus the Spark run. This is the disclosed carried condition, not a resolvable source record. See F7.
> - (7) The core additions are reviewed as acceptable: COMPONENT_SUMMARY_BY_WINDOW and a PromptVersionRecord without Provenance, which is justified like RunManifest (RuntimeAgents.scala:279-281).
> - (8) The storage statements use bound parameters. The truncation rule difference is disclosed (NeptuneGraphStore.scala:67-86). RuntimeProjection labels do not collide with NodeType values (Enums.scala:260-268). NameSimilarity matches its documented definition.
> - (9) Graph and semantic retrieval are scored separately (Benchmark.scala:15-24). There are 53 questions (grep count: 39 plus 14). Both suites are PENDING_HUMAN_APPROVAL.
> - (10) No secret values in the Phase 9 files. Grep found only pre-existing example AWS keys in older tests. The prompts contain none.
> - (11) The D1-D7 descriptions in STATE match the code. The exceptions are F11 and the UNVERIFIED diff claims under ASSUMPTIONS.
>
> Ownership and floor invariants:
> - Every changed path visible in the snapshot belongs to its owning agent.
> - No constitutional file appears in the snapshot, so no floor invariant is weakened.
>
> Known gaps accepted for later (not counted against this verdict):
> - No loader writes the Neptune RuntimeProjection, and the runtime statement text is UNVERIFIED against a real Neptune.
> - No hosted LLM. LocalRuleModel is keyword rules.
> - FakeNeptunedataClient has no SHORTEST_COAUTHOR_PATH; tests use a BFS stand-in.
> - Path hops carry no years.
> - TOPICS and INSTITUTIONS have no deterministic reads and abstain; topic, institution and venue terms are unused.
> - The semantic evaluation is trivial and is not wired on DBLP.
> - A graph timeout discards the late result but does not interrupt the read.
> - A named researcher is found by scanning at most 1000 ranking rows.
> - er-researcher-v1 confidence is uncalibrated.
> - The cloud directory, the S3 Vectors filter wire form, and an audit table port are not done.
> - Synthesis prompt v1 should tell the model to assert every ID it writes.
> - Benchmark approval is pending.
> - The single full `sbt check` is pending.
>

## 13-code-reviewer-phase-9-step-e-review-2-s13-a-fresh-read.md

Findings section, verbatim (lines 35-109 of the report):

> FINDINGS:
>
> HIGH-1. F1 is not closed. Claims that state a ranking, relation or number still come out VERIFIED and KEPT with identity-only backing, or with numbers nobody checked. Owner: rag-engineer (fix); test-engineer (adversarial tests).
> The classification gate in rule 8 has these holes:
> - (a) Any token containing an underscore, or a `:` or `/` followed by more text, is deleted before every wording check.
>   - Code: ClaimWording.scala:503 (`IdentifierToken = "\\S*(?:_|[:/](?=\\S))\\S*"`) and :509-516. That one `words()` function feeds unclassifiedIn, relationIn, rankingIn, substanceWordsIn and nameRunsIn.
>   - Example: "Ada Lovelace is the top-ranked/most-cited researcher." with only a RESEARCHER_IDENTITY assertion. Every remaining word is NeutralWords or a name, so needsSubstance is false (ClaimVerifier.scala:975-980). Core expectedStatus counts an identity check as substantive (RuntimeAgents.scala:817-827), so the claim is VERIFIED and AnswerComposer.scala:108 shows the draft text verbatim.
>   - The same works with "most_connected", "rank:1" and "coauthors:42". Numbers hide the same way: numbersWithUnits gives no number for a token that starts with a letter (ClaimVerifier.scala:336-340).
>   - The STATE.md row 'Rag round 3' claim "every word of a claim (IDs removed) must be classified" is not true of the code. It removes any such token, not only IDs.
> - (b) Any word starting with `#` or a digit, and any one-character word, counts as classified (ClaimWording.scala:189).
>   - "#most", "#top" and "#coauthored" pass with no substance.
>   - A word spelled one letter at a time also passes, for example "t o p", or "t\u200Bo\u200Bp" with zero-width spaces. With zero-width characters it displays exactly as "top".
> - (c) A RESEARCHER_IDENTITY assertion may carry any `value` and `field`. `compare` ignores both (ClaimVerifier.scala:153-165). The number rule accepts a value from any assertion kind (:682), and unit binding checks only whether the field name contains the unit (:675-680).
>   - "Ada Lovelace is the #1 researcher" with an identity assertion value=1 is VERIFIED.
>   - "Ada Lovelace has been with 12 researchers" with an identity assertion field="size", value=12 is VERIFIED. "researchers" is in NeutralWords and is subtracted from HintWords (:156).
>   - "Ada Lovelace's identity confidence is 0.99" passes whatever the stored confidence is.
>   - An identity assertion with field "highly" or "cited" makes those words classified labels (:741). With any other substantive check passing, "... and is highly cited" verifies.
>   - AnswerComposer.restate (AnswerComposer.scala:78-79) also prints a passed identity assertion's model-chosen field and value in WEAKENED text.
> - (d) Digits from other scripts (Arabic-Indic "١٢", fullwidth "１２") pass the gate because `isDigit` is true, but NumberPattern and LeadingNumber are ASCII-only (ClaimVerifier.scala:317, :320).
>   - "Ada Lovelace has ١٢ distinct coauthors" with a true COAUTHOR_COUNT=7 assertion is VERIFIED.
>   - Magnitude suffixes are also unchecked: "12k coauthors" binds 12 to the coauthor count.
> Required fix:
> - Strip only tokens that are valid IDs.
> - Treat `#`-words and runs of single letters as unclassified.
> - Normalise or refuse format (Cf) and zero-width characters in claim text.
> - Make identity and title assertions with a field or value fail.
> - Parse non-ASCII digits, or refuse claims that contain them.
> - Refuse letters glued to a number unless they are a known unit or ordinal suffix.
> - test-engineer adds one failing test for each case above.
>
> HIGH-2. F2 is not closed: one named researcher can be bound to another researcher's value. Owner: rag-engineer; test-engineer.
> - A claim names one resolved researcher (Ada), asserts Ada's identity, and asserts COAUTHOR_COUNT with an explicit subjectId of another researcher (Top) whose metric fact is in the bundle, for example from a ranking scan.
>   - compare passes (ClaimVerifier.scala:174).
>   - Rule 5 applies only when subjectId is empty (:591).
>   - strayNames passes because Ada is in `subjects` through the identity assertion (:709-716).
>   - The `named`/`uncovered` check runs only when namedCount >= 2 (:959-960).
>   - Result: "Ada Lovelace has 40 distinct coauthors" is VERIFIED with Top's value.
> - In a ranking answer, "Lena_Fischer (R3) has DISTINCT_COAUTHOR_COUNT = 12" also verifies. The underscore removes the name from `words()`, and nameRunsIn needs letter-only tokens (ClaimWording.scala:615).
> - Community and NumericValue assertions with no subject, on facts with no researcher ID (community or component summaries), are not attributed to anyone (:254-256, :290). "Ada Lovelace belongs to a community of 12 members" can cite an unrelated community summary.
> Required fix:
> - Every named researcher must be the subject of a passing substantive assertion, whatever namedCount is.
> - Every researcher subject of a substantive assertion must be named in the text.
> - Group-level values must be tied to the named researcher's own group.
>
> MEDIUM-3. For an unresolved name in a ranking answer, `nameWords` holds the tokens of every identity in the bundle (ClaimVerifier.scala:727-728). Those tokens are free words for every claim, including claims that do not assert those identities. A name token that is also a common English word becomes free vocabulary. Owner: rag-engineer. Fix: count only the names of asserted or attributed researchers as known words.
>
> LOW-4. `AuditWrite.complete` is true when no audit object store is configured (AuditStage.scala:33, :333). So complete=true does not by itself mean the audit object was written. The behaviour is documented at :16-18. Owner: rag-engineer. Fix: add an explicit `auditPersisted` flag, or treat a missing audit port as incomplete. The services composition root must also require it.
>
> LOW-5. storage.log comes from step b, before the core D6 change. storage/test was not rerun alone afterwards. It is covered only by compilation in crossModuleTests and by the pending full `sbt check`. Owner: test-engineer (full check).
>
> PROCESS:
> - The rag-engineer reported rewriting ClaimVerifier.review once with Python in Bash. That breaks the "Edit tool only" rule (STATE.md:56; agents.md 16.4 spirit), and the format hook did not run on that write. Later scalafmtCheck runs passed (rag-review-fix.log:256-260). I cannot verify the content of that rewrite apart from the current file. The human should judge it.
> - The derive scripts' README says they were "copied verbatim" and "No label was changed" (tests/resources/benchmark/derive/README.md:4-5). That is UNVERIFIED: STATE.md:29 says they were not diffed against the originals. Labels are "read off this output by hand" (README:30-31).
>
> VERIFIED HOLDING (read from code):
> - F3: allowlist that fails closed (RuntimeConfig.scala:198-207, SemanticContextAgent.scala:242-246), with the hash recheck.
> - F5: rows of another graph policy are dropped (GraphAgents.scala:130).
> - F6: plans over the maxOperations ceiling are refused (QueryPlanner.scala:207, :295-304).
> - F7/D1: the audit body holds full sources (AuditStage.scala:160-175); object metadata is run-level only (:128-135, :301-319); the cap is checked in RuntimeConfig.errors (:209-224), which runs on every workflow run (CollaborationWorkflow.scala:140).
> - Graph access goes only through core GraphRead plus the allowlist (GraphGate.scala:57-101).
> - The resolver abstains when more than one candidate is above the floor or the lookup was truncated (ResearcherResolver.scala:24-37, 72-83).
> - Composer: a numerical claim is refused with no evidence IDs (AnswerComposer.scala:136-141); REMOVED claims are kept out of the answer.
> - Prompt 1.1.0: the file and the hash pin are tested (PromptRegistrySpec.scala:18-66); 1.0.0 is retired and its hash kept; the question is passed only as data.
> - Module boundaries: rag main imports no storage, spark, hadoop or services code; storage has no rag import.
> - No secret values found. The only key-like literal is the documented AWS example key in a test, tests/adversarial/EmbeddingAdversarialSpec.scala:254.
>
> KNOWN GAPS ACCEPTED FOR LATER (not blocking):
> - F8 (core doc wording and Phase 7 maxHops), domain-engineer.
> - F9 (unbounded SHORTEST_COAUTHOR_PATH traversal; UNVERIFIED on Neptune), storage-engineer.
> - Prompt 1.2.0 and hosted-model evaluation not scheduled.
> - Semantic retrieval not wired on DBLP.
> - Benchmark suites PENDING_HUMAN_APPROVAL (decision 12).
> - No loader writes the runtime projection.
> - Timeouts discard late results but do not interrupt them.
>

## 16-code-reviewer-phase-9-step-e-review-3-s13-a-fresh-read.md

Findings section, verbatim (lines 37-112 of the report):

> FINDINGS:
>
> A. Closure of the review #2 REJECT (verified by reading the code)
>
> - HIGH-1: CLOSED, except for B1. The text a user sees is `ClaimReview.shownText`, the joined output of `ClaimRenderer.render` (ClaimVerifier.scala:31, :449-463; AnswerComposer.scala:109, :128).
>   - Every value printed comes from the fact: ids, numbers, window, works (filtered by `StableIds.isWorkId`, :185), the metric enum wire, and the bridge measure filtered to the enum (:212).
>   - The model's `field` only selects which key is rendered. It is never printed (ClaimRenderer.scala:196-423), and it is limited to `[A-Za-z][A-Za-z0-9_]{0,63}` (AnswerSynthesis.scala:36, :59-60).
>   - `value` is a finite Double and is never printed. Shown numbers are the stored values through `fmt` with ASCII digits in `Locale.ROOT` (:88-90).
>   - An identity statement that carries a field, value, object or window fails (ClaimVerifier.scala:163-167).
>   - The summary and uncertainty strings are built by code from counts, the glossary, gaps and a fixed note (AnswerComposer.scala:95-106, :139-165).
>   - The model's text goes into the core record only as a hash (RuntimeAgents.scala:922). LlmCallRecord holds no output text (RuntimeAgents.scala:383-395).
> - HIGH-2: CLOSED. Every sentence names the researcher or group that the fact holds (ClaimRenderer.scala:172-178, :238-242, :274-277, :291-295). So a value can only be shown under its owner, whatever subjectId the model writes. The subject checks are at ClaimVerifier.scala:184, :200, :274-277, :283, :300, :317.
> - MEDIUM-3: CLOSED. Names come only from IDENTITY evidence for that researcher id (`BundleNames`, ClaimRenderer.scala:15-41). In a ranking answer there is no identity item, so the sentence says "Researcher <id>".
> - LOW-4: CLOSED. `complete = auditPersisted && errors.isEmpty` (AuditStage.scala:44). `auditPersisted` is true only when a configured store returned INSERTED or UNCHANGED (:387-389).
>
> B. Blocking
>
> B1. MEDIUM, blocking. Owners: rag-engineer (fix) and test-engineer (test).
> - Defect: the shown claim text is cut to a fixed length, so a verified sentence can be cut mid-number or mid-id. `AnswerComposer.scala:128` passes `text.take(2000)` to `AnswerClaim.create`. Core sets no such limit (`AnswerClaim` validator, Runtime.scala:533-564). A claim may hold up to 12 statements (AnswerSynthesis.scala:97-103), and the model chooses which statements and in what order.
> - Why it is reachable: each PATH_HOP or DIRECT_TIE sentence lists up to 10 work ids plus names (ClaimRenderer.scala:184-193, :468-473). With DBLP keys of about 35 characters, that is roughly 500 characters per sentence. A 4-hop path claim therefore exceeds 2000 characters. The cut can turn "and 13 more." into "and 1", or "has 15 joint publications" into "has 1". The user would then see a number that differs from the evidence, under status VERIFIED, which is exactly what decision 16 is meant to prevent. This length estimate is UNVERIFIED by execution.
> - The tests mirror the cut (`ShownTextSupport.scala:57`, `c.text != exp.take(2000)`), so they cannot detect it.
> - Required fix:
>   - rag-engineer: never cut inside a sentence. Either show only whole leading sentences that fit, marking the claim WEAKENED with an uncertainty note and keeping the rest in the report, or split the claim, or refuse it.
>   - test-engineer: remove the `.take(2000)` mirror and add a test with a claim whose rendering is over the limit. It should assert that the shown text is a whole-sentence prefix, or the decided alternative.
>
> C. Non-blocking, recommended or scheduled
>
> - N1. LOW-MEDIUM. Owners: domain-engineer (doc or field), rag-engineer. The report's VERIFIED status now refers to the statements, but it is stored against the hash of the model's text, which may be false.
>   - Example: ClaimVerificationAdversarialSpec.scala:159-176 expects VERIFIED/KEPT for a draft whose text says "= 30" while the stored value is 3.
>   - The core doc `claimTextHash: ... the drafted claim text that was checked` (RuntimeAgents.scala:794-795) is no longer accurate.
>   - Recommendation: document that the status covers the statements and the rendered text, and consider adding a rendered-text hash to `ClaimVerification`.
> - N2. LOW. Owners: domain-engineer and rag-engineer, scheduled. Audit persistence matches the spec list. QueryAudit holds the plan, resolved ids, evidence ids, metricVersions, graphRunIds, prompt and model versions, token counts in llmCalls, latency, verificationCounts and answerHash (RuntimeAgents.scala:1047-1069).
>   - Persisting the model's text is not needed for the gate; it would be nice to have.
>   - However, the per-claim report and the draft statements are not persisted anywhere, so ClaimVerifier.scala:78-79 ("a persisted bundle and draft can be re-verified later") is aspirational. Either persist the draft or report (a core field or an approved second object) or correct that doc.
> - N3. LOW. Owners: rag-engineer, with storage-engineer and entity-resolution-engineer for the source data. Directory display names are rendered verbatim (ClaimRenderer.scala:178, :387, :433), with no filter for format, bidi or control characters. They are source data, not model output. `ShownTextSupport.oddCharacters` catches this in tests only. Recommendation: fall back to "researcher <id>" for such names.
> - N4. LOW, rag-engineer. `fmt` prints 4 decimals, so a small non-zero bridge value or fraction shows as "0.0000" (ClaimRenderer.scala:88-90).
> - N5. LOW, rag-engineer. When MAXIMUM_COAUTHORS_ON_ONE_PAPER is 0 (Enums.scala:194: "0 when there are no works"), the largest-team template shows "1 members" (ClaimRenderer.scala:442-450).
> - N6. LOW, rag-engineer, scheduled as prompt 1.2.0. Prompt 1.1.0 is stale: "labelled or removed" (instructions.txt:3) and the wording-gate rules 3-4 (:8-9). The pin holds (rag-round4.log:150).
> - N7. INFO. Owners: rag-engineer and test-engineer.
>   - The test name at CollaborationWorkflowSpec.scala:198 still says "labelled".
>   - In RuntimeInjectionSpec.scala:120-154 the invented-name output is never reached, because maxAttempts is 2 (log :803 shows two SCHEMA_VIOLATIONs). That case is covered elsewhere (rag-round4.log:232).
> - N8. LOW, rag-engineer. `evidence.gaps` are shown in the answer's uncertainty (AnswerComposer.scala:165). They include adapter error renders (GraphGate.scala:84; SemanticContextAgent.scala:160, :174). They are not model or user text, but stored-data or adapter messages could reach a user.
> - N9. LOW, test-engineer. tests/resources/benchmark/derive/README.md:4 claims the scripts were "copied verbatim" from a scratchpad that no longer exists. This is UNVERIFIABLE. Reword it, or record the hashes from the original run.
> - N10. Process, for the human to judge. The rag-engineer removed four untracked files with plain `rm`; they cannot be restored from git. From their test names in rag-round3.log:8-14, :159-169 and :178-193:
>   - ClaimWordingSpec tested only the word lists.
>   - ClaimVerifierWordingSpec and ClaimVerifierStructuralSpec tested the removed text gate.
>   - Their few positive cases are now covered by ClaimRenderingSpec templates (exact sentences at :360-452), "untampered answers: every claim VERIFIED" (cross-module log :643), and the CollaborationWorkflowSpec cases. The cases about relation wording, pair statements and ID parsing no longer apply under decision 16.
>   - Conclusion: these files only tested the removed gate. No live behaviour lost its test.
> - Known gaps accepted for later, not blocking: F8 and F9 (core maxHops doc; unbounded path traversal on real Neptune), LOW-5 (storage/test after D6, covered by the full check), Neptune text UNVERIFIED on real Neptune, benchmark human approval, prompt 1.2.0 plus an evaluation.
>
> D. Gate re-check against the code as it is now
> 1. User text cannot become database code: HOLDS.
>    - Graph reads are `GraphRead` values with typed parameters, behind the allowlist, budget and deadline (GraphGate.scala:57-101; GraphAgents.scala:404-407, :418-426, :482-490).
>    - Neptune templates bind `$param` and interpolate only constants (NeptuneStatements.scala:153-163, :235-268).
>    - Planner community ids are IdKind-validated and windows are derived from integer years (QueryPlanner.scala:89, :242-254).
>    - Names go to the directory only as data (ResearcherResolver.scala:54-60).
>    - Text pointers are allowlisted (RuntimeConfig.scala:199-203; SemanticContextAgent.scala:242-246).
>    - The audit key comes from the validated query id (AuditStage.scala:113; CollaborationWorkflow.scala:142), and the bucket comes from config.
>    - The injection tests pass (cross-module log :798-808).
> 2. Ambiguity abstention (decision 6): HOLDS. Core `decide` keeps only candidates above the floor and resolves only one, never truncated (RuntimeAgents.scala:713-726). The workflow stops before any graph read (CollaborationWorkflow.scala:242-252).
> 3. Every numeric or path claim shown has evidence ids: HOLDS (AnswerComposer.scala:111-116). The evidence ids include the identity item of every name written (ClaimRenderer.scala:531-535; ClaimRenderingSpec.scala:473).
> 4. Unsupported claims are removed or weakened (ClaimVerifier.scala:484-489). The spec line is a list of alternatives ("removed, weakened, or explicitly labeled"), so removed or weakened is enough. WEAKENED claims show only sentences that passed, with an uncertainty note naming the spec status.
> 5. Prompt injection tests pass (log above). Prompt 1.1.0 is pinned.
> 6. Core changes: `expectedStatus` treats EVIDENCE_EXISTS alone as UNSUPPORTED (RuntimeAgents.scala:820-829).
> 7. Module boundaries: there are no storage, spark, hadoop, entity-resolution or services imports in modules/rag, and no rag or other-module imports in core main or storage (Grep results).
> 8. No secrets: the only key-shaped strings are AWS documentation example keys inside negative tests (EmbeddingAdversarialSpec.scala:254; StoragePortsSpec.scala:46; StorageSupportSpec.scala:96).
> 9. Templates (verified by reading): there is no superlative or ordinal without stored backing. Ranks are "position N of the returned ... ranking". "Largest" appears only from the stored isLargest flag or the max metric. NO_DIRECT_TIE is rendered only from a complete, undirected edge read that returned no rows (GraphAgents.scala:429-442; NeptuneStatements.scala:155-157). Path hops are checked as sets and rendered in path order. There is no cross-window comparison except the stored TemporalDelta. Group values are rendered under the fact's own group.
>
> E. Tests and what ShownTextSupport proves
> - The round 5 rewrites match decision 16. The old "not VERIFIED/REMOVED for a misleading text" expectations became "the text is never shown, and the stored value is" (for example VerifierWordingAdversarialSpec.scala:183-197, :322-351; ClaimVerificationAdversarialSpec.scala:159-176).
> - Wrong-subject and wrong-value cases still require UNSUPPORTED/CONTRADICTED and REMOVED (RenderedAnswerAdversarialSpec.scala:363-420, :449-551).
> - The test at RuntimeInjectionSpec.scala:251-262 is no longer vacuous.
> - What ShownTextSupport proves: the shown text is exactly the production renderer's output for the passed statements, in order, with no other source of text, plus the absence of the listed tokens and odd characters.
> - What it does not prove: that the templates are true. Exact sentences are pinned only in ClaimRenderingSpec.scala:360-452, :469-471, :506. It also inherits the `.take(2000)` cut (B1).
> - Persistence was checked on fakes only (RenderedAnswerAdversarialSpec.scala:600-636).
>

## 19-code-reviewer-phase-9-step-e-review-4-s13-a-narrow-rea.md

Findings section, verbatim (lines 25-77 of the report):

> FINDINGS:
>
> Blocking: none.
>
> (1) Is B1 closed? Yes, by reading.
> - The literal cut is gone. In `modules/rag/src/main/scala/scholarchain/rag/runtime`, the only `.take(` calls are on lists and plans, plus `ClaimVerifier.scala:408` and `:514`. Those two cut `ClaimCheck` details. Details stay in the report and are never put into an answer: `AnswerComposer.scala:105-156` uses no check detail.
> - `AnswerComposer.scala:128` and `:143-153` pass `r.shownText` to `AnswerClaim.create` unchanged. That text is built at `ClaimVerifier.scala:65` from `ClaimRenderer.join(fitted.shown)`, which joins whole `RenderedStatement`s.
> - A work list and its "and N more" count are part of the same `RenderedStatement` (`ClaimRenderer.scala:268-276`, `:563`, `:566`), so they are shown or held back as one unit.
> - Core cannot cut or reject the text: the validator only requires a non-blank text (`modules/core/.../model/Runtime.scala:533-564`). The claim's uncertainty is only `optNonBlank`. There is no `maxLength` on `AnswerClaim` or `AnswerResponse`; core's `maxLength` is used only in `RuntimeAgents.scala:624` and `:771`.
> - The audit holds only the answer hash and the status counts (`AuditStage.scala:206-208`, `:236-237`). The session holds no claim text. So no persisted object can hold a cut claim. In memory, `ClaimRecord` keeps `shownText`, a whole `fullRendering` and the model text (`ClaimVerifier.scala:92-126`).
>
> (2) The fit rule (`ClaimRenderer.scala:186-192`) is correct.
> - It can drop a sentence in the middle and still show later sentences. ClaimTextLimitSpec:137-140 shows this: 'b' is dropped and 'cccc' is shown.
> - This cannot hide a negation or an exception, or change the meaning of what is shown. Every template is self-contained, and each negation or caveat sits inside its own sentence: NO_DIRECT_TIE (:437), NoPath (:461), "is not the largest" (:334), the bounded member list (:403-405), and the uncalibrated-confidence wording (:472, :516). No template refers to another sentence. The cost is selective omission only, and the length note discloses it.
> - The count is right when statements are merged. `distinct` adds up statement counts (:164-178), and each `good` entry yields exactly one rendering (ClaimVerifier.scala:533-535). So the sum over `rendered` equals `passed.size`, and "k of n" is consistent. Unit test :143-144 covers this.
> - `shownEvidenceIds` (:78-79) is exactly the IDs of the shown sentences: each statement's item plus the identity items of the names it writes. `BundleNames.name` and `evidenceOf` use the same `displayable` filter (:18-23).
> - A claim with every sentence dropped cannot slip through. `shown` requires `fitted.shown.nonEmpty` (:36). `removedForLength` counts it (:48). The composer counts it separately and keeps the three removal counts apart (AnswerComposer.scala:97-100). The workflow's ANSWERED check uses `_.shown` (CollaborationWorkflow.scala:333).
>
> (3) The deviation (VERIFIED and KEPT in the report, WEAKENED in memory) does not block.
> - Every sentence that is shown verified, so nothing unsupported is shown. "Every numerical and path claim has evidence ids" holds for the shown sentences.
> - The only persisted part of the report is `statusCounts` (AuditStage.scala:237). Those counts describe how the statements verified, which stays true.
> - The shown claim carries VERIFIED plus the "WEAKENED: k of n ... not shown" uncertainty (AnswerComposer.scala:121-125). Core permits this: the uncertainty is optional for VERIFIED.
> - Residual risk: a consumer that reads only `verificationStatus` will not see that part was held back. Keep the core change (recording WEAKENED in the persisted report, together with N1) as a scheduled domain-engineer item. Not a blocker.
>
> (4) N3, N4 and N5 are correct, with small gaps (L2, I1).
> - N3: `displayable` (ClaimRenderer.scala:36-45) rejects Cc, Cf (which covers bidi, zero-width and tag characters), Zl, Zp, Cs, Co and Cn (which covers the noncharacters).
> - N4: `fmt` (:143-152) prints integers and values with |v| >= 5e-5 as before. Smaller non-zero values get 4 significant digits, plain down to 1e-12 and scientific below that. Tests are at ClaimTextLimitSpec:320-337.
> - N5: a value of 0 renders "has no coauthor on any paper" (:536-538).
>
> (5) The tests are non-vacuous and wired for real, with one limit (L4).
> - `ShownTextSupport.wholeSentenceFit` (:57-74) is an independent loop that is equivalent to the production `fit`.
> - `contractProblems` checks five things: exact text, at most `Max` characters, sentence boundaries, the evidence-ID set, and the length note present exactly when something is held back (:112-147). It also checks "shown == a sentence fits" for KEPT or WEAKENED reviews (:149-159).
> - ClaimLengthAdversarialSpec runs through RuntimeWorlds and the Neptune fake. Its preconditions make the attack real: `passed >= 8`, full rendering longer than `Max`, `in` and `out` both non-empty (:233-236), and a held-back set that is not empty (:286). The second test asserts that the overlong sentence is longer than `Max` (:332). `tokenProblems` checks that IDs, work IDs and "and N more" counts are whole.
> - RuntimeInjectionSpec N7 (:137-187) is stronger than before. Each case now reaches the planner, and the extra-field and invented-name codes are pinned. The unknown-operation code is only checked against the allowed set, and the log shows SCHEMA_VIOLATION.
>
> Regression of earlier closures: I found none by reading. The `ClaimVerifier` delta I read is in `ClaimReview` and `ClaimRecord` (:12-127). The `review` tail (:495-549) still fails any statement that does not render and derives the action from the status as before. I did not re-read `compare` or `windowCheck` in full, so whether HIGH-1, HIGH-2 and MEDIUM-3 still hold is UNVERIFIED for any code outside what I read. LOW-4 is not in this delta.
>
> Ownership and floor invariants: the delta files are under `modules/rag/**` (rag-engineer) and `tests/**` (test-engineer), which matches section 3. No constitutional file and no floor invariant is touched.
>
> Non-blocking findings, by severity:
> - L1 LOW, owner rag-engineer. AnswerComposer.scala:193-197 says "shown only as their leading whole sentences". When an overlong sentence in the middle is dropped and later sentences are shown (ClaimRenderer.scala:187-189; ClaimTextLimitSpec:137-140), the shown sentences are not a leading prefix, so the wording is inaccurate. Fix: reword, for example "shown only as some of their whole sentences". Update the assertions at ClaimTextLimitSpec:176 and ClaimLengthAdversarialSpec:262 (test-engineer).
> - L2 LOW, owner rag-engineer, may be scheduled. `displayable` (ClaimRenderer.scala:37-44) accepts some characters that are invisible or misleading:
>   - Zs separators other than the ASCII space. A name made only of U+00A0 passes, because `trim` does not remove NBSP. It would render as an almost invisible "  (id)".
>   - Invisible letters such as U+3164.
>   - Unbounded stacks of combining marks.
>   - Fix: also require at least one letter, and reject Zs other than U+0020 and runs of combining marks.
> - L3 LOW, owners domain-engineer (core change) and rag-engineer. This is the deviation from (3). Record WEAKENED for length in the persisted report together with N1. Scheduled, not blocking.
> - L4 LOW, owner test-engineer. `ShownTextSupport.expectedSentences` (:28-44) rebuilds the expected text from the production `rv.passed`, `ClaimRenderer.render` and `ClaimRenderer.distinct`. It therefore cannot detect a wrong `passed` list, a wrong template, or a wrong merge. Its fit re-implements the same decided rule, so it cannot judge whether the rule itself is right. Separately, `oddCharacters` (:211-219) checks only Cf and non-ASCII digits. It does not check Cc, Zl, Zp, Co or Cs, which production now filters. Fix: widen `oddCharacters` to the N3 set, and pin a few exact over-length sentences.
> - L5 INFO, owner test-engineer. derive/README.md:4-5 says "the labels are re-derivable by running them", but lines 6-8 then say no recorded run replays them. The disclosure is honest. Fix: write "intended to be re-derivable; not replayed".
> - I1 INFO, owner rag-engineer. `fmt` prints NaN and Infinity as "NaN" and "Infinity" (ClaimRenderer.scala:145), which are ASCII words in a shown sentence. Whether a stored fact can hold a non-finite value is UNVERIFIED; it is probably unreachable through JSON.
>
> Accepted for later, unchanged: N1, N2, N6, N8, F8, F9, storage/test not rerun after D6 (the full check will run it), real-Neptune statement text, benchmark approval (PENDING_HUMAN_APPROVAL), prompt 1.2.0 with an evaluation.
>

## Disposition

What was fixed, recorded as a limit, or escalated after each review is recorded in [STATE.md](STATE.md) (entries titled 'Step e review' / 'Step g review' and the fix entries) and, for Phase 9, in [human-decision.md](human-decision.md) (open findings).
