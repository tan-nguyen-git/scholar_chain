# Report 18: test-engineer, tightened tests for the LOW review items (step e2)

Source: verbatim model output of the test-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the test-engineer agent. You own `tests/**` only. No production edits." (brief: `../briefs/17-test-engineer-low-test-items.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 11, stage S12, step e2. Brief: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/17-test-engineer-low-test-items.md. Items G2-2 and G2-3 (from report 17) and G1-5 a, b, c (from report 16). Changes are in tests/** only.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-step-e2.sh (the launch script, written with the Write tool)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/crossmodule-step-e2.log (log of the final run)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/crossmodule-step-e2-run1.log (a copy of the first run's log, made with `cp` before the rerun)

FILES MODIFIED (all were already untracked phase-11 test files; I edited them with the Edit tool only):
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/DatasetArgumentAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/DisputedOrcidAndChainedClusterAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/DblpUnclosedRecordAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ConfigOmissionAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/VectorSpecLoadCountResourceNameAdversarialSpec.scala
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/AnswerRuleAndBudgetAdversarialSpec.scala
I made no production edits. No file under modules/** was touched.

COMMANDS RUN (only sbt-related and state commands; the rest were reads and greps):
1. `ps -axo pid,command | grep "[j]ava.*sbt" || echo none` printed `none`.
2. `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-step-e2.sh`. This is one sbt invocation: `sbt --batch crossModuleTests/scalafmtCheck crossModuleTests/Test/scalafmtCheck "crossModuleTests/testOnly scholarchain.adversarial.DatasetArgumentAdversarialSpec scholarchain.adversarial.DisputedOrcidAndChainedClusterAdversarialSpec scholarchain.adversarial.DblpUnclosedRecordAdversarialSpec scholarchain.adversarial.ConfigOmissionAdversarialSpec scholarchain.adversarial.VectorSpecLoadCountResourceNameAdversarialSpec scholarchain.adversarial.AnswerRuleAndBudgetAdversarialSpec"`. It logs to the literal path .../target/phase11-logs/crossmodule-step-e2.log and ends with an `EXIT=` line. I polled with an until-loop.
   - Run 1 result: `Tests: succeeded 46, failed 1` and `EXIT=1`. The failure was a premise assert in my own new DBLP test: `premise: split size 882 has a boundary in [181, 881]` (DblpUnclosedRecordAdversarialSpec.scala:223). The split size posN+1 = 882 puts no boundary inside the over-cap record, so that input did not test the claim. I replaced that size with posO+300. This fixed an invalid input. No production expectation changed.
3. `ps ... grep "[j]ava.*sbt"` printed `none`. I copied the run 1 log to crossmodule-step-e2-run1.log and ran the same script again.
   - Run 2: `EXIT=0`.
I did not run the whole `crossModuleTests/test` or the root `sbt check`, and I did not write `.claude/.last-test-run`.

TEST RESULTS (run 2, observed in crossmodule-step-e2.log):
```
[info] Total number of tests run: 47
[info] Suites: completed 6, aborted 0
[info] Tests: succeeded 47, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.   (summary line; see log line 115)
[success] Total time: 43 s, completed Nov 11, 2026, 10:12:48 PM
EXIT=0
```
Every test in the six suites PASSED:
- DatasetArgumentAdversarialSpec (8):
  - A-4 premise: the bounded OpenAlex and Crossref samples exist, so no input check can fire
  - A-4: JobMain normalize without dataset= or without version= is refused, naming it
  - A-4 (G2-2): JobMain normalize with root= and no dataset= or version= is refused [NEW]
  - A-4: normalize with a dataset id of another source is refused before anything runs
  - A-4: normalize with an unknown or a misspelled dataset id is refused, not read as DBLP
  - A-4: dblp-extract with dataset=openalex, an unknown or a misspelled id is refused
  - A-4: export with an unknown exportDataset id is refused, naming the argument
  - A-4 control: the matching ids are accepted (the jobs are built, not refused)
- DisputedOrcidAndChainedClusterAdversarialSpec (9):
  - A-2 premise: A~C and B~D are accepted by the DBLP label rule, A~B is a CONFLICT
  - A-2: two clusters asserting one ORCID: no throw, two distinct scr:v1 ids, both flagged
  - A-2: a cluster versus a singleton asserting the same ORCID: the cluster is disputed
  - A-2 control: an undisputed ORCID cluster keeps the orcid: id and gets no dispute flag
  - A-3 premise: the primary block is oversize, M1~M2 and M1~M3 are accepted, M2/M3 never met
  - A-3: the chained cluster is still merged; M2 and M3 are flagged; counters as the rule says
  - A-3 (G2-3) premise: X~Y and X~Z accepted by exact rules, Y~Z UNRESOLVED by the score [NEW]
  - A-3 (G2-3): a merged cluster with an UNRESOLVED member pair is flagged and counted [NEW]
  - A-3 control: a fully compared cluster gets no chain flag and no extra feature
- DblpUnclosedRecordAdversarialSpec (6):
  - A-1: unclosed A before valid B and C: 1 MALFORMED_RECORD, B and C kept, INPUT_RECORDS 3
  - A-1: the reader hands out A alone: B and C are separate values and A holds neither
  - A-1: same accepted set, reject set and counters for every split size, incl. inside A
  - A-1: an over-cap record is exactly one reject, OVERSIZE_INPUT_RECORDS 1, the next is kept
  - A-1 (G2-3): an over-cap record across a split boundary: same result for every split size [NEW]
  - A-1: an unclosed record at end of input is one reject, and its buffer stays within the cap
- ConfigOmissionAdversarialSpec (10):
  - every malformed value is refused, and the refusal names the key but never the value
  - an endpoint with user information is refused without repeating the user information
  - E1: two tables with the same name are refused by key, and no table name is repeated [STRENGTHENED]
  - E1: an out-of-range port is refused by key, and the number is not repeated
  - Main.start with no configuration file fails closed, naming keys and no value
  - Main.start with one core key missing from the file fails closed and names only that key
  - Main.start with a malformed core key fails closed, and the message repeats no value
  - an invalid runtime configuration is refused with a message that repeats no value
  - an invalid storage retry policy is refused at construction with a value-free message
  - a storage adapter misconfigured with an ARN or endpoint as its name never reports it
- VectorSpecLoadCountResourceNameAdversarialSpec (9):
  - B1: two models with their own vector buckets each describe their own spec and provenance
  - B1: a spec conflicting in a non-provenance field is CONDITION_FAILED and stores nothing
  - B1: an identical rewrite and a provenance-only difference are accepted; provenance kept
  - B1 (G1-5 b): a stored spec naming another vector bucket or index is refused by describe [NEW]
  - B2: recordCount 100 against 99 rows and against 101 rows is refused with ZERO items
  - B2 control: the correct count (100 rows declared as 100) loads all 100 items
  - B2: two tables where one count is wrong: nothing is written for the other table either
  - D3: every adapter refuses an ARN, an endpoint, an AWS host and an account name, value-free
  - D3 control: valid logical names still construct every adapter
- AnswerRuleAndBudgetAdversarialSpec (5):
  - C3: a shown identity, time-window or identity-key claim alone gives ABSTAINED_EVIDENCE
  - C3: one collaboration claim plus an identity claim stays ANSWERED
  - C3 (G1-5 c): ONE claim with an identity sentence and a substantive sentence is ANSWERED [NEW]
  - C3 (G1-5 c): a substantive sentence dropped by the claim text limit leaves only identity: ABSTAINED_EVIDENCE [NEW]
  - C2: evidence cut for the context budget is in the uncertainty and the audit, as a count
No test was skipped.

ITEM TABLE (item -> test -> result -> why it fails on the old behaviour):
| Item | Test (file:line, name) | Result | Would it fail on the old behaviour? Why |
|---|---|---|---|
| G2-2 | DatasetArgumentAdversarialSpec.scala:57 "A-4: JobMain normalize without dataset= or without version= is refused, naming it" (now asserts "missing argument dataset=" plus "required by job=normalize", and the same for version=) | PASS | Yes. Read from the HEAD diff of JobMain.scala: the old code defaulted the dataset to dblp, so it reached `OutputLocation.resolve` (JobMain.scala:83-86). That threw "out must contain dataset=dblp/snapshot=.../run=... segments". The message has "dataset=" but neither "missing argument dataset=" nor "required by job=normalize". |
| G2-2 | DatasetArgumentAdversarialSpec.scala:83 "A-4 (G2-2): JobMain normalize with root= and no dataset= or version= is refused" [NEW] | PASS | Yes, by reasoning. root= skips the out= segment check, and the old Jobs.sourceNormalize had no dataset check (A-4). So the old code would have run the normalize, `intercept` would get no exception, and the test fails. |
| G2-3 (ER) | DisputedOrcidAndChainedClusterAdversarialSpec.scala:290 premise, and :310 "A-3 (G2-3): a merged cluster with an UNRESOLVED member pair is flagged and counted" [NEW] | PASS | Yes. Before the A-3 repair, CLUSTER_CHAINED_PAIR_UNRESOLVED, the feature `cluster_pairs_unresolved` and the counter `cluster_member_pairs_unresolved` did not exist. |
| G2-3 (DBLP) | DblpUnclosedRecordAdversarialSpec.scala:202 "A-1 (G2-3): an over-cap record across a split boundary: same result for every split size" [NEW] | PASS | Yes. The old reader had no byte cap. O2 would be accepted (3 works, 0 rejects) and OVERSIZE_INPUT_RECORDS would be 0, so the test fails for every split size. |
| G1-5 a | ConfigOmissionAdversarialSpec.scala:88 "E1: two tables with the same name..." (now asserts that the message includes both "dynamodb.queryJobTable" and "dynamodb.idempotencyTable") | PASS | Not because of the new lines. The old message listed every `k=v` pair (git diff of ScholarChainConfig.scala), so it named both keys. The test still fails on the old code through its existing value-echo assertion (MARKDUP77X). The new lines guard against a future refusal that names only one key, or only the path `entries.head._1`. |
| G1-5 b | VectorSpecLoadCountResourceNameAdversarialSpec.scala:124 "B1 (G1-5 b): a stored spec naming another vector bucket or index is refused by describe" [NEW] | PASS | Yes. Before the repair, loadSpec had no bucket or index check (git diff of S3VectorsStore.scala). The forged spec for another bucket has the same dimension and metric, so describeIndex would return Right, and the test fails. For the forged spec for another index, the refusal (if any) would not carry "names another vector bucket or index". Both forged objects are written through the production S3ObjectStore over FakeS3Client (`ifAbsentOnly = false`) at the key the store reads. The premise is asserted. |
| G1-5 c (1) | AnswerRuleAndBudgetAdversarialSpec.scala:210 "C3 (G1-5 c): ONE claim with an identity sentence and a substantive sentence is ANSWERED" [NEW] | PASS | No, and it is not meant to. This is a guard against over-abstaining: the old rule also answered here. Non-vacuous: 1 review, 2 shown sentences, exactly 1 substantive, none held back. |
| G1-5 c (2) | AnswerRuleAndBudgetAdversarialSpec.scala:284-285 "C3 (G1-5 c): a substantive sentence dropped by the claim text limit leaves only identity: ABSTAINED_EVIDENCE" [NEW] | PASS | Yes. The old rule answered when any claim was shown, and the identity sentence is shown. Built with the scripted model and the fixed 2000-character limit: the R1-R3 hop gets 12 work IDs of about 230 characters, as in ClaimLengthAdversarialSpec. The hop sentence is longer than the limit on its own, so `fit` drops it. A control run in the same test, with the ordinary works, gives ANSWERED for the same claim. Preconditions asserted: notShown = 1 and substantive, its length > MaxClaimTextChars, shown = 1 and not substantive, notShownForLength = 1. |
Every item was built. No item was reported as impossible.

VALIDATION RESULTS:
- Format (run 2, log lines 6-8): `crossModuleTests/scalafmtCheck` gave `[success] Total time: 0 s`. `crossModuleTests/Test/scalafmtCheck` printed "scalafmt: Checking 1 Scala sources (.../tests)..." and then `[success] Total time: 1 s`. In run 1 the same check covered 6 sources ("Checking 6 Scala sources") and succeeded. A `grep "isn't formatted"` of the log finds nothing. The PostToolUse formatter hook reformatted each edited file. I ran no separate `scalafmtOnly`.
- SubagentStop (rule 16.6): I expect the stale-marker block, because I changed Scala sources and ran only the targeted testOnly. It had not fired when I wrote this report, so I cannot quote its text. The testOnly result is above (47 of 47 passed, EXIT=0).
- No hook blocked any command during this run.

ASSUMPTIONS:
- The "would fail on the old behaviour" column comes from reading the HEAD diffs of JobMain.scala, ScholarChainConfig.scala and S3VectorsStore.scala, and the descriptions in reports 16 and 17. I did not run the old code.
- The ER expectation for Y~Z is derived by hand from the policy file (accept 0.7, reject 0.35, the weights) and from Features.compute: the score is at most 0.55 and at least 0.45. The premise test also checks the computed features: coauthor_overlap 0, year_proximity 0, and the four name features at 1.0.

RISKS:
- G1-5 a: the new assertion does not separate old from new code (see the table). The value-echo assertion was already the part that separated them.
- The DBLP straddle test runs 10 split sizes through a local Hadoop job. It added about 11 s to the suite.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer (S13) reviews these test changes. Then the documentation step, then the phase's single full `sbt check` by the last owner (docs/agents.md 16.1). That run clears the stale test marker.
