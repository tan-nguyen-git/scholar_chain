# Report 10: service-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 3 of 4 from this run.

Work order (first line of the brief): Phase 10, step e (S11 REST services and runtime composition). Read, in this order: CLAUDE.

Timestamp (UTC): 2026-11-11T23:19:49.126Z

---

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: Phase 10, step e fix (human decision 16, "Fix in services"). Parser-level HTTP rejections must carry trace IDs and a typed body.

Requests the parser refuses now get the typed error body and generated `X-Request-Id`/`X-Trace-Id` headers, with no parser text. Tested over a real socket: 414, 431 and a NUL in the path all pass. `sbt services/test`: 65 succeeded, 0 failed, EXIT=0; both format checks passed. I did not run test-engineer's gate test (`tests/` is not mine).

HOW I CHECKED THE PEKKO HTTP 1.3.0 MECHANISM (read from the cached jar, `pekko-http-core_3-1.3.0.jar`):
- **Config key.** `reference.conf`, block `pekko.http.server.parsing` (lines ~204-209), says: "When a request is so malformed we cannot create a RequestContext out of it, the regular exception handling does not apply … To customize this error response, set error-handler to the FQCN of an implementation of org.apache.pekko.http.ParsingErrorHandler". The line is `error-handler = "org.apache.pekko.http.DefaultParsingErrorHandler$"`.
- **Interface** (`javap`). `org.apache.pekko.http.ParsingErrorHandler` is an abstract class with one method: `handle(scaladsl.model.StatusCode, scaladsl.model.ErrorInfo, event.LoggingAdapter, scaladsl.settings.ServerSettings): javadsl.model.HttpResponse`.
- **Instantiation** (`javap -c ServerSettingsImpl`). `parsingErrorHandlerInstance` calls `ExtendedActorSystem.dynamicAccess.createInstanceFor(parsingErrorHandler, Nil)`, so the class needs a no-argument constructor.
- **Call site** (`javap -c HttpServerBluePrint$ControllerStage$$anon$10`). `finishWithIllegalRequestError(StatusCode, ErrorInfo)` calls `parsingErrorHandler.handle(...)` and emits the response with `ForceClose`.

WHAT CHANGED:
- **New** `/Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/http/TypedParsingErrorHandler.scala` (`final class TypedParsingErrorHandler extends ParsingErrorHandler`):
  - Generates a new request ID (`req-…`) and trace ID (32 hex), because no header of an unparsed request can be trusted.
  - Keeps Pekko's HTTP status, and returns the `ErrorBody` JSON (`retryable` false) with the `X-Request-Id`/`X-Trace-Id` headers.
  - The code and message are fixed per status.
  - It never reads or renders the `ErrorInfo`, so no limit value, parser detail or input can appear.
  - It logs one line with the status and the two IDs only.
- **Modified** `/Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/HttpServer.scala`: the Pekko config now sets `pekko.http.server.parsing.error-handler` to `HttpServer.ParsingErrorHandlerClass` (`scholarchain.services.http.TypedParsingErrorHandler`).
- **Modified** `/Users/roserobot456/Projects/scholar_chain/modules/services/src/main/scala/scholarchain/services/api/ApiErrors.scala`: three new codes.
- **New** `/Users/roserobot456/Projects/scholar_chain/modules/services/src/test/scala/scholarchain/services/ParserRefusalSpec.scala`: 5 tests, over a raw `java.net.Socket` to 127.0.0.1 on an ephemeral port with the production Pekko settings; the server is unbound and the actor system terminated afterwards.
- **New** `/Users/roserobot456/Projects/scholar_chain/target/phase10-logs/run-services-fix.sh` (launch script).

STATUS-CODE TABLE (additions):

| Pekko status | Code | Message | Retryable |
|---|---|---|---|
| 414 | URI_TOO_LONG | "the request URI is longer than the server accepts" | no |
| 431 | HEADER_TOO_LARGE | "a request header or the header block is larger than the server accepts" | no |
| 400 | MALFORMED_REQUEST | "the request could not be parsed" | no |
| 413 (from the parser) | PAYLOAD_TOO_LARGE | "the request body is larger than the limit" (same as the route-level one) | no |
| any other status | MALFORMED_REQUEST | "the request could not be parsed" | no |

For "any other status" (for example 505) the HTTP status stays Pekko's, so the code's nominal 400 can differ from the response status. This only happens in that fallback.

TESTS (ParserRefusalSpec):
- A 5009-character URI gives 414 URI_TOO_LONG.
- A 5000-character header value gives 431 HEADER_TOO_LARGE.
- `GET /v1/jobs/job\0x` gives 400 MALFORMED_REQUEST.
- Each of those asserts:
  - `Content-Type: application/json`;
  - the `X-Request-Id` and `X-Trace-Id` headers equal the body's IDs;
  - the request ID was generated (`req-…`), so the client's `X-Request-Id: client-req-0001` sent with the long URI is ignored and not echoed;
  - the trace ID is 32 hex, the message is the fixed text, and `retryable` is false;
  - the body contains none of: "configured", "limit", "Illegal", "Invalid input", NUL, "4096", "4k", "8192", "exceeds", the echoed input, or the header name.
- A well-formed `GET /healthz` still returns 200 through the routes, with the trace header.
- A unit test covers the per-status mapping.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` before launching: empty. After the run: empty.
- `sbt --batch "services/test" "services/scalafmtCheck" "services/Test/scalafmtCheck"`, once, through the nohup script, logging to /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/services-fix.log.
- No full `sbt check`. `.claude/.last-test-run` is unchanged (Nov 11 13:50). Only modules/services and the target log directory changed; tests/, core, storage, rag, build.sbt and the ledger were not touched.

TEST RESULTS (observed, services-fix.log):
```
[info] Tests: succeeded 65, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[success] Total time: 14 s, completed Nov 11, 2026, 5:19:16 PM
[info] scalafmt: Checking 3 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/services)...
[success] Total time: 1 s, completed Nov 11, 2026, 5:19:16 PM
[info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/services)...
[success] Total time: 0 s, completed Nov 11, 2026, 5:19:16 PM
EXIT=0
```
- There is no `[error]`, `[warn]` or "isn't formatted properly" line.
- Two expected WARN lines appear: the object-store failure test (it logs a generated job ID only), and Hadoop's NativeCodeLoader from the missing-export test.
- ParserRefusalSpec listed all 5 tests as passed.

OBSERVED VS ASSUMED / WHAT CANNOT BE CLOSED:
- **Observed:** my own raw-socket tests of 414, 431 and NUL-in-path, using the production settings from `HttpServer.pekkoConfig`.
- **Assumed, not run by me:** that test-engineer's `ServiceSocketAdversarialSpec` gate test now passes unchanged. It should, if it binds with `HttpServer.pekkoConfig` or `HttpServer.bind` under that config. If it builds its own ActorSystem config without the error-handler key, it will still see Pekko's default handler.
- **Not covered by this handler:** connection-level failures before a request is framed (for example TLS, or a closed connection mid-headers) produce no HTTP response, so there is nothing to type.
- **Untested statuses:** a parser 413 and the "any other status" fallback (for example 505) were exercised only through the mapping unit test, not over the wire.
- **SubagentStop:** I expect it to block on the stale marker (rule 16.6), but I did not observe it.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
MANUAL ACTION REQUIRED: none.

NEXT GATE: test-engineer re-runs `ServiceSocketAdversarialSpec` unchanged; then code-reviewer, then the one full `sbt check`.
