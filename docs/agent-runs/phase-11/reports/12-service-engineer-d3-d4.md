# Report 12: service-engineer, repair of D-3 and D-4 (step d4, services)

Source: verbatim model output of the service-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the service-engineer agent. You own `modules/services/**` only." (brief: `../briefs/12-service-engineer-d3-d4.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: Phase 11 step d4 (S11 repair round 1), brief docs/agent-runs/phase-11/briefs/12-service-engineer-d3-d4.md. Repair D-3 (Pekko header logging) and D-4 (normalized idempotency fingerprint) in modules/services only. I did not write the proving tests (test-engineer writes them).

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/services-repair.sh (launch script, not a source file)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/services-repair.log (run log)

FILES MODIFIED (git diff --stat: 3 files, 40 insertions, 9 deletions):
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/HttpServer.scala (D-3: five config keys added, scaladoc updated)
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/api/QueryRequest.scala (D-4)
- /Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/app/QueryService.scala (D-4: line 132 fingerprints `request.fingerprintSource`; scaladoc item 1 updated)

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt" || echo none` before the launch printed `none`. After the run it printed `none` again.
- Pekko inspection was done in the scratchpad only. I unzipped `reference.conf` and classes from `~/Library/Caches/Coursier/.../pekko-http-core_3/1.3.0/pekko-http-core_3-1.3.0.jar`, ran `grep` on reference.conf, ran `javap -c -p -constants` on `HttpHeaderParser$`, `HttpHeaderParser$ModeledHeaderValueParser`, `impl/engine/parsing/package$` and `impl/model/parser/HeaderParser`, and ran `grep -rla` over the extracted classes.
- `nohup bash .../target/phase11-logs/services-repair.sh`, which runs `sbt --batch "services/scalafmtCheck" "services/Test/scalafmtCheck" "services/test"` and logs to /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/services-repair.log with a final EXIT line. I polled it with an until-loop.
- `git status --short modules/services` and `git diff --stat -- modules/services`.
- The PostToolUse formatter hook ran automatically after my Edit calls. It reported that it reformatted HttpServer.scala and QueryService.scala (only the scaladoc lines were rewrapped).

TEST RESULTS (observed in services-repair.log):
- "Total number of tests run: 79"
- "Suites: completed 10, aborted 0"
- "Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0"
- "All tests passed."
- "[success] Total time: 14 s"
- `EXIT=0`
- No tests were added or edited.

VALIDATION RESULTS:
- Format: two `[success]` lines for the two scalafmtCheck tasks (log lines 7-8). One log line reads "scalafmt: Checking 3 Scala sources (.../modules/services)...".
- `grep -c "\[error\]"` returned 0, and `grep -c "formatted properly"` returned 0.
- `git status` shows only the three files above modified under modules/services.
- I did not run a root `sbt check` and did not write `.claude/.last-test-run`.
- I did not see the SubagentStop stale-marker block text before this report. It is expected under rule 16.6.

D-3: WHAT PEKKO HTTP 1.3.0 DOES (observed from reference.conf and javap)
- reference.conf, `pekko.http.parsing` section, sets `illegal-header-warnings = on` and `error-logging-verbosity = full`. Its comment says that a header which cannot be parsed into its model class is kept as a RawHeader and logged "with the configured `error-logging-verbosity`".
- `HttpHeaderParser$.defaultIllegalHeaderHandler`: when `illegalHeaderWarnings` is on, it calls `package$.logParsingError(info.withSummaryPrepended("Illegal header"), log, errorLoggingVerbosity, ignoreIllegalHeaderFor)`.
- `logParsingError` behaves as follows:
  - Off: returns without logging.
  - Simple: `log.warning(info.summary)`.
  - Full: `log.warning(info.formatPretty)`.
- `ModeledHeaderValueParser` prepends "Illegal '<header name>' header" to the parser's ErrorInfo.
- `HeaderParser.parseError` builds that ErrorInfo from parboiled2 `ErrorFormatter.format(error, input)` and `ErrorFormatter.formatErrorLine(error, input)`.
- Conclusion, inferred from the method names and not run: with the defaults, a malformed modeled header such as `Authorization: Bearer <bad token>` is logged at WARNING, and the detail is the parser's error line, which contains the header value. Even with `simple`, the summary would name the offending character and column.
- The only other `logParsingError` call sites in the jar are `DefaultParsingErrorHandler` (replaced by our TypedParsingErrorHandler, which logs status and generated IDs only) and `Http2Blueprint` (HTTP/2 is off).

SETTING CHOSEN: option (a). These keys were added to `HttpServer.pekkoConfig`:
- `pekko.http.server.parsing.illegal-header-warnings = off`
- `pekko.http.server.parsing.error-logging-verbosity = off`
- `pekko.http.server.log-unencrypted-network-bytes = off` (already the default, now explicit)
- `pekko.http.parsing.illegal-header-warnings = off`
- `pekko.http.parsing.error-logging-verbosity = off`

The parser-refusal behaviour is unchanged: `error-handler` is still TypedParsingErrorHandler, and ParserRefusalSpec and LiveServerSpec pass. I did not observe that Pekko actually emits no header line at runtime. No test captures Pekko's stdout; that test belongs to test-engineer.

D-4: THE EXACT NORMALIZED-FINGERPRINT RULE
- `QueryRequest` is now `QueryRequest(question: String, mode: SubmitMode)`. The `parsed` raw-body field is removed.
- `fingerprintSource = {"question": <question exactly as sent>, "mode": <effective mode wire, AUTO when mode is absent or null>, "constraints": {}}`.
- The fingerprint is `IdempotencyRecord.fingerprintOf(fingerprintSource)`, which is core's existing canonicalize (sorted keys, compact write) plus textHash. Core is unchanged.
- Constraints: a valid body can only hold absent, `null` or `{}` constraints (any key is 400 or 422), so all three map to `{}`.
- Effect:
  - These now replay instead of conflicting: `{"question":"q"}`, `{"question":"q","mode":"AUTO"}`, `{"question":"q","mode":null}`, `{"question":"q","constraints":{}}` and `{"question":"q","constraints":null}`, with any key order or whitespace.
  - A different question still conflicts with 409 IDEMPOTENCY_CONFLICT, and so does ASYNC versus AUTO or absent mode.
  - The question is not trimmed or case-folded, so "q" and " q" still conflict.
- I needed no core change, so there is no BLOCKED-ON domain-engineer.

EXISTING TESTS EDITED: none.
- No existing services test relied on the old behaviour where bodies differing only by defaults conflicted.
- `QueryApiSpec` "replay the same job and result for the same key and body" sends `mode: AUTO` both times. It still passes.
- `QueryApiSpec` "refuse the same key with a different body as 409" uses a different question. It still passes.

D2/E3: I made no change in Main.scala. The optional defence in depth (printing only error paths and codes) was not done, because it would change operator text that existing tests may match, and the brief marks it optional. Main.scala:81-85 is left as instructed.

DOCS THAT MUST CHANGE (documentation-engineer, docs/services.md):
1. The idempotency section (near line 225, where "`mode` defaults to `AUTO`" is stated) must say:
   - The fingerprint covers the normalized request: question as sent, effective mode with AUTO filled in, and constraints, where absent, null and {} are equal.
   - The fingerprint does not cover raw body bytes. Key order and whitespace are irrelevant.
   - A different question or a different effective mode with the same key is 409 IDEMPOTENCY_CONFLICT.
2. The server and Pekko configuration or logging section (and section 17 limits, if it lists D-3) must say:
   - Pekko HTTP illegal-header warnings and parser error logging are off (both keys, server and shared parsing).
   - Unencrypted byte logging is off.
   - Parser refusals are still answered by TypedParsingErrorHandler with typed bodies.

ASSUMPTIONS:
- Overriding `pekko.http.server.parsing.*` on top of the resolved `ConfigFactory.defaultReference()` takes effect, by the same mechanism as the existing `max-uri-length` override, which tests exercise.
- My reading of parboiled2 `formatErrorLine` as printing the input line comes from the method name and standard parboiled2 behaviour. I did not run it.

RISKS:
- `QueryRequest`'s constructor and the removed `parsed` field are a source-incompatible change. I was told not to read `tests/**`, so I did not check whether any cross-module test constructs `QueryRequest` with three arguments or reads `.parsed`. The crossModuleTests compile in the full check will show it.
- Turning off `error-logging-verbosity` also hides harmless parser diagnostics from operators. That is acceptable, because refusals are still logged by our handler with status and IDs.
- Idempotency records stored by an earlier version hold raw-body fingerprints. A retry across an upgrade with a body that differs only by defaults could conflict once. No deployed store exists, so this is noted only.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:
- test-engineer writes the proving tests: a Pekko stdout capture test with the production `pekkoConfig` and a malformed `Authorization` header, and idempotency replay tests for the default-equivalent bodies plus the conflict tests for a different question and a different mode.
- After that: code-reviewer review, a documentation-engineer update of docs/services.md as listed above, and the one full `sbt check` for the phase.
