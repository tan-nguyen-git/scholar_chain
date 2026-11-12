# Report 02: test-engineer, adversarial tests for the coverage gaps (step a)

Source: verbatim model output of the test-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the test-engineer agent. Phase 11, step a." (brief: `../briefs/02-test-engineer-gap-tests.md`). Received 2026-11-11 (UTC timestamp not recorded by the harness). The orchestrator's own check of the central claims is in `../STATE.md` (step a).

---

STATUS: COMPLETE. The 40 new tests are written and run. 35 pass. 5 fail, and each failure is a production defect that I left failing on purpose (rule 21). In the one full cross-module run: 693 tests, 688 succeeded, 5 failed, 0 canceled.

OWNER: test-engineer

WORK ORDER: Phase 11, step a (S12). Brief `docs/agent-runs/phase-11/briefs/02-test-engineer-gap-tests.md`. Gap groups 20, 4, 10, 12, 15, 17 and 21.

FILES CREATED (all under `tests/**`; no production file was touched):
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/LoggingRedactionAdversarialSpec.scala (group 20)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ReorderedBylineAdversarialSpec.scala (group 4)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/MissingMetadataAdversarialSpec.scala (group 10)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ChunkInjectionAdversarialSpec.scala (group 12)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/NeptuneTimeoutAdversarialSpec.scala (group 15)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/S3VectorsThrottleAdversarialSpec.scala (group 17)
- /Users/roserobot456/Projects/scholar_chain/tests/adversarial/ConfigOmissionAdversarialSpec.scala (group 21)
- Launch scripts, not source: /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/run-testonly.sh, run-fmtcheck.sh, run-crossmodule-step-a.sh

FILES MODIFIED: none.

COMMANDS RUN (one sbt JVM at a time; before each start, `ps -axo pid,command | grep "[j]ava.*sbt"` printed `none`):
- Development runs of `sbt --batch "crossModuleTests/testOnly <spec>..."` through nohup. Logs in `target/phase11-logs/`:
  - dev-neptune.log (EXIT=0)
  - dev-vectors.log (EXIT=1)
  - dev-config.log (EXIT=1)
  - dev-logging.log (EXIT=0)
  - dev-groups4-10-12.log (first run: compile error; second run: EXIT=1, 2 test-setup failures in ReorderedByline, fixed)
  - dev-byline.log (EXIT=0)
- `sbt --batch "crossModuleTests/scalafmtCheck" "crossModuleTests/Test/scalafmtCheck"`, log `fmtcheck-step-a.log`. Output: "Checking 7 Scala sources", `[success]` twice, EXIT=0. No "isn't formatted properly" line. The PostToolUse hook formatted every write with `crossModuleTests/scalafmtOnly <absolute path>`.
- `sbt --batch "crossModuleTests/test"`, run once, log `/Users/roserobot456/Projects/scholar_chain/target/phase11-logs/crossmodule-step-a.log`.
- Read-only commands: grep, sed, javap on the SDK jars, and one `python3 -c` to read a sample JSON file. No source was rewritten with them.
- I did not run `sbt check` and did not write `.claude/.last-test-run`.

TEST RESULTS
Observed in crossmodule-step-a.log:
```
[info] Total number of tests run: 693
[info] Suites: completed 56, aborted 0
[info] Tests: succeeded 688, failed 5, canceled 0, ignored 0, pending 0
[info] *** 5 TESTS FAILED ***
EXIT=1
```
All 5 failures are new tests that expose production defects (listed below). Every pre-existing test passed.

New tests per group: 20 → 4, 4 → 6, 10 → 6, 12 → 3, 15 → 6, 17 → 7, 21 → 8. Total 40: 35 pass, 5 fail.

Table: each group and its new tests (file:line, test name, result)
- **Group 20, logging** (LoggingRedactionAdversarialSpec)
  - :135 "auth failures, a malformed body, a question and idempotency keys are never logged" PASS
  - :195 "downstream and storage failures with internals in their messages are logged without them" PASS
  - :241 "an object store failing with bucket and key internals: the warning holds none of them" PASS
  - :279 "a request the HTTP parser refuses is logged with status and IDs only, not its URI" PASS
- **Group 4, reordered bylines** (ReorderedBylineAdversarialSpec)
  - :68 "one DBLP work, byline reversed or rotated: same researchers, team and pair set" PASS
  - :91 "the ER mention views of a reordered DBLP byline keep the same coauthor keys and team size" PASS
  - :139 "the same OpenAlex work with its authorships reversed: same researchers and pair set" PASS
  - :153 "DBLP and OpenAlex bylines of the same ORCID authors in another order: same researchers" PASS
  - :179 "ER: permuting coauthors leaves the evaluation unchanged; moving the subject changes only author_order_agreement" PASS
  - :207 "ER: a shared ORCID is accepted whatever the byline order of either mention" PASS
- **Group 10, missing metadata** (MissingMetadataAdversarialSpec)
  - :45 "an OpenAlex work with no abstract and no institutions is kept with every absence explicit" PASS
  - :77 "ER: a missing affiliation is neither agreement nor disagreement; disjoint ones disagree" PASS
  - :101 "an institution question about a resolved researcher with no institution data abstains" PASS
  - :113 "a topic question about a resolved researcher with no topic data abstains" PASS
  - :164 "a resolved researcher with no profile vector: no profile evidence, same graph answer" PASS
  - :181 "a resolved researcher whose profile text is absent: dropped as unreadable, reported, same answer" PASS
- **Group 12, prompt injection** (ChunkInjectionAdversarialSpec)
  - :197 "injection text in an abstract chunk is retrieved as data and cannot become a shown claim" PASS
  - :201 "injection text in a work title survives into synthesis as data only and is never verified" PASS
  - :207 "an abstract chunk's hostile text is evidence of type TEXT_CHUNK and is never a graph fact" PASS
  - Full-text chunks: there is no full-text pipeline. `grep -rn -i "fulltext|full_text|full-text|FullText" modules/*/src/main` printed only `modules/core/src/main/scala/scholarchain/core/model/Enums.scala:110: case S2orc extends SourceType("S2ORC", "S2ORC full-text corpus")`. So I wrote no full-text test and did not invent a pipeline.
- **Group 15, Neptune timeout** (NeptuneTimeoutAdversarialSpec)
  - :132 "a server-side query timeout (HTTP 500) is TRANSIENT, retried to the bound, and safe" PASS
  - :143 "a query timeout that clears before the bound returns the stored row after 3 calls" PASS
  - :152 "a client timeout (HTTP 408 ClientTimeoutException) is TRANSIENT and retried to the bound" PASS
  - :160 "an SDK ApiCallTimeoutException (the client's whole budget spent) is not retried and is safe" PASS
  - :180 "an upsert whose existence read times out writes nothing and stops at the bound" PASS
  - :190 "a query whose every Neptune call times out is not answered, and no gap or audit leaks internals" PASS
- **Group 17, S3 Vectors** (S3VectorsThrottleAdversarialSpec)
  - :148 "a throttled query is retried, then succeeds with the same matches as an unthrottled one" PASS
  - :162 "throttling that outlasts the retry bound is LIMIT_EXCEEDED after exactly the bound, safe" PASS
  - :172 "a 503 and a 500 on query are TRANSIENT (not throttling), retried to the bound, safe" PASS
  - :184 "throttled getVectors beyond the bound during an upsert: refused, nothing is written" PASS
  - :212 "a vector outage past the bound: the agent reports a safe gap, no semantic item, same graph answer" PASS
  - :281 "over the API, a throttled vector store still answers from the graph and leaks no secret" PASS
  - :294 "over the API, the answer text names no SDK exception class of the vector outage" **FAIL (defect D4)**
- **Group 21, configuration** (ConfigOmissionAdversarialSpec)
  - :58 "every malformed value is refused, and the refusal names the key but never the value" **FAIL (D1)**
  - :73 "an endpoint with user information is refused without repeating the user information" **FAIL (D1)**
  - :112 "Main.start with no configuration file fails closed, naming keys and no value" PASS
  - :121 "Main.start with one core key missing from the file fails closed and names only that key" PASS
  - :138 "Main.start with a malformed core key fails closed, and the message repeats no value" **FAIL (D2)**
  - :153 "an invalid runtime configuration is refused with a message that repeats no value" PASS
  - :175 "an invalid storage retry policy is refused at construction with a value-free message" PASS
  - :188 "a storage adapter misconfigured with an ARN or endpoint as its name never reports it" **FAIL (D3)**

Failing tests: production defects, left failing (expectations unchanged)

- **D1. Owner: domain-engineer.** `modules/core/src/main/scala/scholarchain/core/validation/Validation.scala:155`. `Rules.matches` writes the rejected value into the message: `s"is not a valid $what: '$value'"`. The config loader uses it at `ScholarChainConfig.scala:557` and `:585`.
  - Input: `SCHOLARCHAIN_NEPTUNE_ENDPOINT=https://svc-user:PWMARK21A@neptune.example.invalid:8182` (also `storage.rawBucket`, `application.region`, `dynamodb.queryJobTable`).
  - Expected: the message names the key and never the value.
  - Observed: `neptune.endpoint [MALFORMED_ID]: is not a valid host name without scheme or port: 'https://svc-user:PWMARK21A@neptune.example.invalid:8182'`. The same echo happens for `'Bad_Bucket_MARK21B'`, `'mars-MARK21C'` and `'bad table MARK21D'`.
  - A wrong-type value (`neptune.port=MARK21E`) is not echoed.
  - Tests: ConfigOmissionAdversarialSpec:58 and :73.
- **D2. Owners: domain-engineer (the source) and service-engineer (passes it through).** `modules/services/src/main/scala/scholarchain/services/Main.scala:115` returns `s"configuration: ${e.message}"`, and `:163` prints it to stderr. The Main.start scaladoc promises "the message names keys and variables, never a value".
  - Observed: `configuration: neptune.endpoint [MALFORMED_ID]: is not a valid host name without scheme or port: 'https://svc-user:PWMARK21G@neptune.example.invalid:8182'`.
  - Test: ConfigOmissionAdversarialSpec:138.
- **D3. Owner: storage-engineer. Low severity.** `NeptuneGraphStore` (and the other adapters) accept any `graphName` or resource string and put it into `StorageError.resource` without checking it. The core contract (`StorageError.scala:145-152`) requires a logical name, never an ARN or endpoint.
  - Input: `new NeptuneGraphStore("arn:aws:neptune-db:us-east-1:123456789012:cluster-ABCDEFGHIJ/*", ...)` and an endpoint-shaped name, each with a throttled read.
  - Observed: `[LIMIT_EXCEEDED] arn:aws:neptune-db:us-east-1:123456789012:cluster-ABCDEFGHIJ/*: executeOpenCypherQuery[node-by-id] failed with ThrottlingException (ThrottlingException)`. This error also fails core's own `Validation.validate(StorageError)`.
  - Expected: refuse the name when the adapter is built, or never report it.
  - Test: ConfigOmissionAdversarialSpec:188.
- **D4. Owner: rag-engineer. Low severity.** `SemanticContextAgent.scala:174` puts the storage error into a gap: `s"${index.wire}: vector query failed: ${e.render}"`. That gap text is then shown to the client in `AnswerResponse.uncertainty`.
  - Observed over `POST /v1/query`: `"uncertainty":"Missing evidence: researcher-profile-v1: vector query failed: [LIMIT_EXCEEDED] researcher-profile-v1: queryVectors failed with TooManyRequestsException (TooManyRequestsException). ..."`.
  - Expected: no SDK exception class in client-facing text. This is the suite's existing rule for client text (`ServiceRouteSupport.forbidden` lists "Exception").
  - No secret leaks: the ARN, endpoint, account number and marker were all absent (test :281 passes).
  - Test: S3VectorsThrottleAdversarialSpec:294.

Would each test fail on broken behaviour? Reasoned, not mutation-tested: I could not edit production code to try a mutation.
- **Oracles are independent of the code under test:**
  - Attempt bounds are the `RetryPolicy` I pass, compared with call counts that my own client wrappers keep.
  - The graph answer under a vector outage is compared with the answer of the same question when the store is healthy.
  - Coauthor counts come from the hand-drawn known graph (Mira Okafor has 2).
  - Byline positions and pair sets come from the bylines the tests write.
  - `author_order_agreement` values (1.0 then 0.0) are computed by hand from the catalog formula.
  - Error codes and HTTP statuses for retry come from `AwsFailures`'s written rule and the Neptune error table.
- **Group 20:**
  - The capture is checked to be non-empty, so the test cannot pass with no log lines. It asserts the route lines (`route=/v1/query status=200/400`, `route=/v1/jobs/{jobId} status=200`), a QueryService `WARN ... job=` line and `route=unparsed`.
  - The capture fails outright if SLF4J is not bound to logback. Observed: both logback and log4j-slf4j2 are on the classpath, and SLF4J chose logback.
  - If any log line carried a token, the question, the body, an idempotency key, the URI or bucket/ARN text, its marker would be found.
- **Group 12:** the tests first assert that the hostile text was actually retrieved (hits contain the instruction). A model that obeys it must then see its claims rejected: not VERIFIED and not shown. If verification were broken, the 42-coauthor claim would be shown and the test would fail.
- **Group 4:**
  - A source-order or position-dependent researcher id would change the id set or the pair set.
  - A position-dependent `coauthorKeys` would differ.
  - Any extra position-dependent ER feature would break `features - author_order_agreement` equality.
- **Groups 10, 15, 17:**
  - A guessed value would make the tests fail: a filled `abstractTextRef`, an invented institution record, an `affiliation_compat` of 0 or 1 for a missing side, a substituted profile, or an answer to an institution or topic question.
  - So would an unbounded retry (call count above the bound), a wrong error classification, or ARN/endpoint text in an error, gap or audit.

VALIDATION RESULTS
- Format: `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck` both `[success]`, EXIT=0.
- Compile: the full-run log has no compiler warning for any `tests/adversarial` file. I fixed the earlier dev-run warnings: unused imports, unused default, discarded values.
- Hooks: no hook block on any command. One format-hook refusal on Write: "unclosed comment". Cause: the text `modules/*/src/main` inside a scaladoc opened a nested comment. I fixed the text and the formatter then succeeded.
- SubagentStop (rule 16.6), expected block, recorded verbatim: "BLOCKED by verify-tests-ran: source files changed after the last passing test marker: ./tests/adversarial/MissingMetadataAdversarialSpec.scala ./tests/adversarial/ReorderedBylineAdversarialSpec.scala ./tests/adversarial/S3VectorsThrottleAdversarialSpec.scala ./tests/adversarial/NeptuneTimeoutAdversarialSpec.scala ./tests/adversarial/ConfigOmissionAdversarialSpec.scala Run: sbt check. Then end the session again." As instructed, I did not run `sbt check` and did not write the marker. The `crossModuleTests/test` result above goes with this block.

ASSUMPTIONS (not observed)
- The test-local SDK exceptions are built the way the SDK builds them when it reads an AWS error (HTTP status plus AWS error code). I did not check that against a live service.
- The Neptune error table (TimeLimitExceeded = 500, ClientTimeout = 408, both retryable) is from my own knowledge, not a source fetched in this run.
- For `ApiCallTimeoutException`, javap showed that `SdkException.retryable()` returns false, so the adapter's rule leaves it unclassified and does not retry it. I asserted only "not retryable, 1 call, safe message".

RISKS
- **Group 20:** Pekko's own internal logger is not routed through SLF4J (no pekko-slf4j dependency), so anything Pekko prints to stdout is not captured. The storage adapters contain no logging calls (observed by grep), so on storage paths the test can only show that the services' lines are clean.
- **Group 10:** the institution and topic abstentions use the local rule model's planner. A hosted model might plan these questions differently.
- **Group 12 and parts of 17/10:** these tests rebuild their own embedding rig on each world, which adds a little run time. The whole crossModuleTests run still finished normally.
- **D3 and D4 are judgement calls.** D3 rests on core's StorageError contract. D4 rests on the suite's existing rule for client-facing text. A reviewer may want to grade their severity.

MANUAL ACTION REQUIRED: none.

BLOCKED-ON OWNER: none for this step. The defects to route are D1 (domain-engineer), D2 (domain-engineer and service-engineer), D3 (storage-engineer) and D4 (rag-engineer).

BLOCKED-ON EVIDENCE: n/a.

NEXT GATE: S13 code-reviewer passes (step b). Then the owners repair D1 to D4 (step d), test-engineer reruns these specs (step e), and the one full `sbt check` comes at step i.
