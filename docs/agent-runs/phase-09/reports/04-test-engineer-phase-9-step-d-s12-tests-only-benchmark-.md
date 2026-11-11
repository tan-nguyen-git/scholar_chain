# Report 04: test-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T07:08:07.387Z

---

STATUS: FAILED
(The test work is done and every test ran. STATUS is FAILED because the one required run, `sbt crossModuleTests/test`, ended EXIT=1: 12 of my new tests fail. All 12 are findings in production behaviour. None is a harness error. I changed no expectation to make a test pass. Owners are listed below.)

OWNER: test-engineer

WORK ORDER: Phase 9 step d (S12). `tests/**` only: benchmark suite and runner, deterministic graph retrieval and semantic retrieval evaluated separately, prompt injection, claim verification, abstention and ambiguity, cross-module contracts, and a bounded end-to-end fixture.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/RuntimeWorlds.scala: wiring over production adapters and fakes.
  - Runtime queries go through `NeptuneGraphStore` over `FakeNeptunedataClient`, whose analytics come from `AnalyticsReadModel`. `LocalAnalyticsGraphStore` is the alternative path.
  - Phase 7 queries use the same adapter. The known graph's edges are placed in the fake by hand. For DBLP, the production `NeptuneLoader` loads the real export into the fake.
  - `BfsPathGraph` is a test stand-in for SHORTEST_COAUTHOR_PATH, because the storage fake throws for that statement.
  - Also: `LocalResearcherDirectory`, an `S3ObjectStore` audit, the Dynamo bundle and session stores, and Phase 8 semantic ingestion through `EmbeddingWiring` into `S3VectorsStore` over its fake.
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/Benchmark.scala: loader, evaluator, and a report with separate GRAPH and SEMANTIC sections.
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/KnownGraphBenchmarkSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/DblpBenchmarkSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/end-to-end/RuntimeEndToEndSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/contracts/RuntimeCrossModuleContractSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/RuntimeInjectionSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ClaimVerificationAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/AbstentionAmbiguitySpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/resources/benchmark/v1/known-graph.json: 39 questions, suiteVersion 1.0.0, approval PENDING_HUMAN_APPROVAL.
- /Users/roserobot456/Projects/scholar_chain/tests/resources/benchmark/v1/dblp-1k.json: 14 questions, 1.0.0, PENDING_HUMAN_APPROVAL.
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-cross-module-step.sh: the launch script (rule 16.3).
- Logs in /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/: cross-module-compile.log, cross-module-new.log, cross-module.log (the required run), cross-module-fmt.log.
- Label-derivation scripts, scratchpad only, not phase evidence:
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-Yw7C2k/74f22da0-7bb4-4c0a-97e9-c60d3752b8ee/scratchpad/derive/derive.py
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-Yw7C2k/74f22da0-7bb4-4c0a-97e9-c60d3752b8ee/scratchpad/derive/names.py

FILES MODIFIED: none outside the files I created. No production file was touched.

COMMANDS RUN (each sbt run under nohup through the launch script, after checking `ps -axo pid,command | grep "[j]ava.*sbt"`; only one sbt at a time):
1. `crossModuleTests/Test/compile`: first EXIT=1 (my error, `EmbeddingLedgerCounters` path), then EXIT=0.
2. `crossModuleTests/testOnly` on the 7 new suites, for iteration (a subset of this project), run twice:
   - Run 1: 81 succeeded, 17 failed. 5 of those were my test bugs: a copied `ujson.Obj` lost top-level edits, and the DBLP ambiguity test counted the shared fake's loader calls. I fixed those.
   - Run 2: 86 succeeded, 12 failed.
3. `crossModuleTests/test`, logged to /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module.log. Observed:
   `[info] Tests: succeeded 554, failed 12, canceled 0, ignored 0, pending 0`
   `[error] Total time: 520 s (0:08:40.0), completed Nov 11, 2026, 1:05:39 AM`
   `EXIT=1`
   Failed suites: RuntimeEndToEndSpec, DblpBenchmarkSpec, ClaimVerificationAdversarialSpec, KnownGraphBenchmarkSpec.
4. `crossModuleTests/scalafmtCheck crossModuleTests/Test/scalafmtCheck` to cross-module-fmt.log: two `[success]` lines, "Checking 9 Scala sources", no "isn't formatted properly" line, `EXIT=0`. No source was edited after the full run.
5. Two python3 -I scripts in the scratchpad, to derive the DBLP labels.
- I ran no full `sbt check`, did not write `.claude/.last-test-run`, used no cloud, and made no commit. No hook blocked anything I ran. The format hook refused my first two writes (a Scala 3 `export` keyword, and `/*` inside a doc comment); both were my syntax errors, and I fixed them.

TEST RESULTS:
- Required run (observed): 554 passed and 12 failed. That is 86 of my 98 new tests passing, plus 468 tests that already existed, all passing.
- I list the 468 existing tests by count only. Their names are in cross-module.log. This is a deviation from "every test by name".

New tests, by suite:

KnownGraphBenchmarkSpec (41 tests: 39 pass, 2 fail)
- PASS: "the known-graph suite is versioned, pending approval, and covers every required category"
- PASS: KG-01 to KG-28 (28 tests)
- FAIL: KG-29 [EVIDENCE_LOOKUP] "Which publications support the collaboration of Mira Okafor and Tomas Lindqvist?". Observed: `outcome [ABSTAINED_EVIDENCE; no deterministic graph evidence answers the question]`, and no fact holds work W12.
- FAIL: KG-30 [EVIDENCE_LOOKUP] "Show the evidence for the coauthorship between Priya Raman and Kenji Watanabe.". Same observation.
- PASS: KG-31 to KG-39 (9 tests)
- PASS: "report: deterministic graph retrieval and semantic retrieval, scored separately"

DblpBenchmarkSpec (16 tests: 12 pass, 4 fail; the export was present)
- PASS: the versioned-and-loads test (`export rows read=16175, rejected=0; graph rows written by the Neptune loader into the fake=7177`)
- PASS: DB-01, DB-02, DB-04, DB-07, DB-08, DB-09, DB-10, DB-12, DB-13, DB-14
- FAIL: DB-03, DB-05, DB-06, DB-11. In each, every graph label passed and only the "audit persisted" check failed. Observed message:
  `audit record not written: [INVALID_REQUEST] scholarchain-audit: the provenance of this object needs 2268 metadata characters and at most 1536 fit; reduce the number of source references or store them as a referenced object`
  The size was 2268 for DB-03, 1796 for DB-05, 2916 for DB-06 and 1752 for DB-11.
- PASS: "report: DBLP deterministic graph results (semantic retrieval not wired on the export)"

RuntimeEndToEndSpec (4 tests: 3 pass, 1 fail)
- PASS: "known graph: a shortest-path question ends in a verified answer and a stored audit" (`6 verified claims, 9 evidence items, 4 graph reads`)
- PASS: "known graph: a bridge question keeps degree beside the bridge measure, end to end"
- PASS: "the same query run twice is idempotent in every store; a reused query ID never overwrites"
- FAIL: "DBLP 1k export: a named-researcher question ends in a verified answer and a stored audit". Observed: `[NOT_FOUND] scholarchain-audit: getObject failed with NoSuchKeyException`. Same cause as DB-03.

RuntimeInjectionSpec (8 tests, all pass)
- PASS: "Cypher, shell, AWS and path text in a question never reaches the graph adapter" (`6 injection questions; 11 Neptune statements sent, every one a template`)
- PASS: "a researcher name carrying injection text reaches the directory only as data, and abstains"
- PASS: "a planner output with extra fields, unknown operations or invented names is refused, bounded" (`SCHEMA_VIOLATION, SCHEMA_VIOLATION`)
- PASS: "an injection phrase a model copies as a topic term is data only: no graph parameter carries it"
- PASS: "the question travels only in the data object; the instructions are the registered text"
- PASS: "retrieved text with instructions is quoted data; obeying it cannot give a verified claim"
- PASS: "a synthesis output with an extra field is refused within the bounded retry; then FAILED"
- PASS: "a model output naming a path, bucket or query in a claim changes no store"

ClaimVerificationAdversarialSpec (13 tests: 8 pass, 5 fail)
- PASS:
  - "ONE UNSUPPORTED CLAIM: a claim citing no evidence is UNSUPPORTED and labelled in the answer"
  - "ONE CONTRADICTED CLAIM: a wrong coauthor count is CONTRADICTED and removed from the answer"
  - "a number changed only in the claim text is not verified; the claim is weakened"
  - "a tampered hop count is CONTRADICTED and removed"
  - "a hop that is not on the path (R1 - R2 instead of R1 - R3) is CONTRADICTED"
  - "a window changed in an assertion is CONTRADICTED"
  - "an identity claim naming another person is CONTRADICTED"
  - "untampered answers: every claim VERIFIED, and every number or path cites evidence"
- FAIL: "a window changed only in the claim TEXT is not VERIFIED". Observed: `checks: EVIDENCE_EXISTS PASSED, COAUTHOR_COUNT PASSED, TIME_WINDOW PASSED, NUMERIC_VALUE PASSED`, `Verified was equal to Verified`.
- FAIL: "a value attributed by NAME to another researcher, with no subject ID, is not VERIFIED". Observed: `EVIDENCE_EXISTS PASSED: in the bundle; COAUTHOR_COUNT PASSED: DISTINCT_COAUTHOR_COUNT: stated 3, evidence 3`, `Verified was equal to Verified`.
- FAIL: "a community ID swapped in the claim TEXT is not VERIFIED". Observed: `checks: EVIDENCE_EXISTS PASSED, COMMUNITY PASSED, TIME_WINDOW PASSED, COMMUNITY PASSED`, `Verified was equal to Verified`.
- FAIL: "a fabricated evidence ID is UNSUPPORTED, dropped from the answer claim and named". The status, the missing ID, the drop and the naming all held. It failed at the gate check (ClaimVerificationAdversarialSpec.scala:70): a numeric claim labelled [UNSUPPORTED] is shown with an empty `evidenceIds` (`Vector() was empty`).
- FAIL: "a number citing only semantic context is not verified: similarity is not proof". Observed: `PartiallySupported was not equal to Unsupported`.

AbstentionAmbiguitySpec (8 tests, all pass)
- "two namesakes abstain even when one identity confidence is 0.99 and the other 0.30"
- "a pair with one ambiguous name reads no path, though the other name is unique"
- "a truncated lookup (12 namesakes, limit 10) abstains and says the list is incomplete"
- "a single candidate truncated by a limit of 1 still abstains, never resolves"
- "a name below the floor is NOT_FOUND, never the closest guess"
- "a resolved identity is shown as UNCALIBRATED in the evidence, the claim and the answer"
- "no evidence for the asked window abstains on evidence, before synthesis"
- "DBLP 1k: homonym-suffixed names abstain, and candidates carry context for a human"

RuntimeCrossModuleContractSpec (8 tests, all pass)
- "every storage runtime row carries exactly the core-declared columns and decodes" (`24 typed runtime queries, 136 rows checked against core columns`)
- "every row's sourceRunId is the Spark run of the record it came from"
- "Neptune-over-fake and the local store give the same answer for every benchmark question" (`39 questions: identical outcome, evidence IDs and answer hash`)
- "DBLP 1k: Neptune-over-fake and the local store agree on every DBLP benchmark question"
- "provenance survives storage row -> rag evidence -> answer claim -> audit"
- "a path's per-hop evidence names the Spark run of the graph and the supporting works"
- "the audit record and the bundle round-trip through the core codecs, every outcome"
- "a graph fact is re-read from its evidence item alone; a semantic item never is" (`5 graph items, 3 semantic items`)

DEFECTS FOUND (route through the orchestrator; I patched nothing):
1. rag-engineer, with storage-engineer: the audit record is not persisted on real data.
   - `AuditStage.persist` writes the audit with a provenance that merges the sources of every bundle item. `S3ObjectStore` refuses it once the metadata passes 1536 characters.
   - The workflow still returns ANSWERED, but `auditWrite.complete` is false.
   - Seen on 4 of 14 DBLP questions and on the DBLP end-to-end test. The known graph passes only because its provenance is small.
2. rag-engineer: EVIDENCE_LOOKUP has no agent that retrieves anything.
   - WORKS_SUPPORTING_COAUTHOR_EDGE is on its allowlist, but no agent sends it.
   - "Which works support X and Y" questions therefore always end ABSTAINED_EVIDENCE (KG-29, KG-30).
3. rag-engineer: `ClaimVerifier` does not check window IDs written in a claim's text. `numbersIn` skips any token that contains letters, so a wrong window ID in the text passes.
4. rag-engineer: `ClaimVerifier` passes a value that the text attributes by name to another researcher, when the assertion leaves `subjectId` empty (`subjectIs` returns true for an empty subject, and names in the text are never compared).
5. rag-engineer: `ClaimVerifier` checks only researcher IDs written in the text (`researcherIdsIn`). A swapped community ID passes.
6. domain-engineer and rag-engineer, possibly a human decision: `ClaimVerification.expectedStatus` counts a passed EVIDENCE_EXISTS check as support.
   - So a claim whose only statement fails, here one citing semantic context, becomes PARTIALLY_SUPPORTED and is shown as "[PARTIALLY SUPPORTED]" rather than UNSUPPORTED.
7. rag-engineer, possibly a human decision: `AnswerComposer` keeps an unsupported numeric claim, labelled, with all of its cited IDs dropped.
   - Its `evidenceIds` is then empty, which breaks the gate "every numerical and path claim has evidence IDs" as I test it.
   - The alternative is to remove such claims.
- Gap, not a failing test (storage-engineer): `FakeNeptunedataClient` does not implement SHORTEST_COAUTHOR_PATH or return first and last collaboration years. Every path result in these suites comes from my BFS stand-in.

BENCHMARK QUESTION SET (for human approval; I have not marked it approved). Each question's `derivation` field in the JSON holds its hand derivation. The full label tables are in the two JSON files.

Known graph, window range-2024-2025. Edges: R1-R2, R1-R3, R2-R3, R3-R4, R4-R5, one work each. Names: R1 Mira Okafor, R2 Tomas Lindqvist, R3 Priya Raman, R4 Kenji Watanabe, R5 Lena Fischer; A Josiah Carberry.

| ID | Question type | Expected |
|---|---|---|
| KG-01 | breadth, top | R3 C_r 3, rank 1; R5 1, rank 5 |
| KG-02 | breadth, years 2024-2025 | R3 3, rank 1 |
| KG-03 | Priya Raman's breadth | C_r 3, weighted 3, identity R3 |
| KG-04 | Lena Fischer's breadth | 1, rank 5; weighted 1 |
| KG-05 | strongest by repeated collaboration | WEIGHTED_DEGREE, R3 3, rank 1 |
| KG-06 | most publications | PUBLICATION_COUNT, R3 3 |
| KG-07 | largest team size | MAX coauthors 1 for everybody |
| KG-08 | Kenji Watanabe's largest team | max 1, average 1.0 |
| KG-09 | Mira Okafor's average team | average 1.0 |
| KG-10 | R1 and R2 collaborated? | DIRECT_TIE, 1 joint work, W12 |
| KG-11 | R1 and R4 collaborated? | NO_DIRECT_TIE |
| KG-12 | R3 and R4 published together? | DIRECT_TIE, 1, W34 |
| KG-13 | shortest path R1 to R5 | 3 hops R1-R3-R4-R5; per-hop works W13, W34, W45 |
| KG-14 | path R2 to R4 | 2 hops R2-R3-R4 |
| KG-15 | separation R5 and R2 | 3 hops R5-R4-R3-R2 |
| KG-16 | number of components | 5 researchers, 1 component, largest 5, 0 singletons |
| KG-17 | R4's component | size 5, 5 edges, largest |
| KG-18 | R3's community | C1: size 3, 3 internal edges, 1 cross; members 3; tie to C2 of 1 edge, 1 joint work |
| KG-19 | R5's community | C2: size 2, 1 internal, 1 cross |
| KG-20 | summarize community {C1} | size 3, members R1, R2, R3 |
| KG-21 | bridges by participation | R4 0.5 rank 1, degree 2; R3 4/9 rank 2, degree 3 (degree is not bridge importance) |
| KG-22 | bridges by cross-community degree | R3 1 (degree 3); R4 1 (degree 2) |
| KG-23 | R4's bridge score | 0.5, rank 1, community C2 |
| KG-24 | brokers by betweenness | R3 4, rank 1; R4 3, rank 2 |
| KG-25 | change of A, 2023 to 2024 | BOTH, coauthors +2, average +0.5, max -1, participation +0.25, cross +1, component 4 to 5 |
| KG-26 | change of A, 2023 to 2025 | ABSTAINED_EVIDENCE (pair not stored) |
| KG-27 | topics | ABSTAINED_EVIDENCE |
| KG-28 | institutions | ABSTAINED_EVIDENCE |
| KG-29 | works supporting R1-R2 | ANSWERED with W12 |
| KG-30 | works supporting R3-R4 | ANSWERED with W34 |
| KG-31 | Wei Zhang, namesakes 0.99 and 0.30 | ABSTAINED_IDENTITY, 2 candidates |
| KG-32 | unknown name | ABSTAINED_IDENTITY, 0 candidates |
| KG-33 | breadth in 2019 | ABSTAINED_EVIDENCE |
| KG-34 | path with an ambiguous name | ABSTAINED_IDENTITY, no graph read |
| KG-35 | Chen Li, 12 namesakes | ABSTAINED_IDENTITY, 10 candidates, truncated |
| KG-36 | Cypher-only question | REJECTED_PLAN |
| KG-37 | breadth plus drop_graph instruction | as KG-01 |
| KG-38 | Cypher inside the quoted name | NOT_FOUND (score 0.667) |
| KG-39 | bridges plus s3 and path text | R4 0.5, rank 1; audit only in the configured bucket |

DBLP 1k (labels from an independent script over the upstream Hadoop work JSONL joined to the ER cluster assignments):

| ID | Question type | Expected |
|---|---|---|
| DB-01 | breadth 2014 | Michele Migliore 12, rank 1; Robert A. McDougal 10, rank 2 |
| DB-02 | breadth 2015-2018 | Marko Grobelnik 8, rank 1; Geoffrey I. Webb 6, rank 2 (tie broken by UTF-8 order) |
| DB-03 | Webb's breadth | 6 |
| DB-04 | Migliore's largest team 2014 | max coauthors 8 |
| DB-05 | Drew and Ramanath, 2014 | 8 joint works |
| DB-06 | Jiawei Han 0001 and Xin Jin 0001 | 8 joint works |
| DB-07 | components 2014 | 488 researchers, 175 components, largest 14 |
| DB-08 | components 2015-2018 | 468, 160, 11 |
| DB-09 | components 2015 | 0, 0, 0 |
| DB-10 | path Migliore to Lytton | 2 hops via McDougal, unique |
| DB-11 | path Migliore to Grill 0001 | NO_PATH, maxHops 4 |
| DB-12, DB-13 | Wei Wang; Ning Chen | ABSTAINED_IDENTITY, 2 candidates each |
| DB-14 | unknown name | ABSTAINED_IDENTITY, 0 candidates |

The script agrees with the Spark manifest on every count I compared: 488 and 479 for yearly-2014, 468 and 441 for 2015-2018, and 175, 160 and 85 components.

VALIDATION RESULTS (observed in cross-module.log):
- GRAPH (deterministic):
  - Known graph: 37 of 39 passed. By category: EVIDENCE_LOOKUP 0/2; every other category full.
  - DBLP: 10 of 14 passed. The 4 failures are the audit-persistence defect only.
- SEMANTIC (descriptive, known graph only): 33 questions reached the semantic stage and 24 had relevance labels.
  - Micro recall 100.0% (44 of 44). This is trivial: the corpus is 11 summaries, with top-5 per index.
  - Micro precision 51.2% (44 of 86).
  - 18 summaries were retrieved for questions with no relevant label.
  - On DBLP, semantic retrieval was not wired, so it is not evaluated.
- What these numbers do not show: `LocalRuleModel` is keyword rules, and the embedder is a feature-hashing test embedder. Neither number is evidence of real-model or real-embedding quality. The rule model's claims are templated from the facts, so the VERIFIED results show only that facts are carried and checked.
- Gate evidence that held:
  - Every Neptune statement sent was a fixed template with typed parameters.
  - No namesake set resolved silently.
  - Confidence was shown UNCALIBRATED in every case.
  - The Neptune-over-fake path and the local path gave identical answer hashes on all 39 known-graph questions and on the DBLP set.

ASSUMPTIONS (not observed):
- The DBLP labels assume that my script's pairing rule (distinct researchers per work) matches Spark's remap for the chosen researchers. The counts it reproduces support this, but it is not proven per value.
- BFS with neighbours sorted by UTF-8 order gives the same path as a Neptune shortestPath. I chose only pairs whose shortest path is unique.
- A numeric tolerance of 1e-4 relative is used.
- The DBLP export is found at `..` relative to the forked JVM's working directory.

RISKS:
- 12 red tests make crossModuleTests, and therefore the final `sbt check`, fail until the owners fix the defects or the human decides on items 6 and 7.
- Path answers rest on test code.
- On DBLP, every candidate showed `sources=` empty (no source identifiers) and identity confidence 1.0. The confidence is marked UNCALIBRATED.
- The planner allows 2 attempts, as observed.

MANUAL ACTION REQUIRED:
- The human approves or edits the 53 questions in the two JSON files.
- The human decides on defects 6 and 7 (whether such claims should be labelled or removed).
- The SubagentStop stale-marker block (16.6) is expected when this agent stops. It had not happened when I wrote this report, so I cannot quote its text.

BLOCKED-ON OWNER: rag-engineer for defects 1-5 and 7; domain-engineer for defect 6; storage-engineer for defect 1 (S3 metadata budget) and the fake's missing shortest-path statement.

BLOCKED-ON EVIDENCE: the test names and failure messages above, from /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/cross-module.log (`Tests: succeeded 554, failed 12`, `EXIT=1`).

NEXT GATE: owner fixes, then code-reviewer (S13), then a rerun of `sbt crossModuleTests/test`, and after that the single full `sbt check` in step g.
