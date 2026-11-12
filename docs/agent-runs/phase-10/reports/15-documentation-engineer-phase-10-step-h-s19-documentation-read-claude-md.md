# Report 15: documentation-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step h (S19 documentation). Read CLAUDE.md, docs/agents.md (sections 3, 10, 16),

Timestamp (UTC): 2026-11-12T00:13:31.728Z

---

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: Phase 10, step h (S19 documentation): new docs/services.md, updates to docs/runtime-agents.md and docs/storage.md, and a sweep of docs/ for config v2, QueryAudit/VerificationReport v1 and "five operational tables". I edited docs only. No source, build or test file was touched, and no sbt or test was run.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/docs/services.md (485 lines). Sections:
  - 0: read-first
  - 1: decisions 1-18
  - 2: route table (method, path, scope, timeout)
  - 3: status mapping for all 32 ApiErrorCodes (HTTP status, retryable flag, where each is raised), success statuses, and the FAILED-job and LOW-3 wording
  - 4: timeout policy (synchronousDeadlineMs vs jobDeadlineMs, route timeouts, retries on idempotent reads only, breaker 5/5 s/1, pools 16+64 and 4+16, Pekko parser limits)
  - 5: dependency graph (core, storage, rag; Pekko 1.7.1 and Pekko HTTP 1.3.0)
  - 6: request contract
  - 7: authentication (env var names SC_API_QUERY_TOKEN and SC_API_READ_TOKEN, no values)
  - 8: idempotency
  - 9: job lifecycle
  - 10: evidence lookup path
  - 11: explain (what is and is not persisted)
  - 12: graph bounds
  - 13: operations endpoints
  - 14: composition root and Main
  - 15: examples
  - 16: test counts and what the tests do not prove
  - 17: known limits and deployment preconditions (M6, decision 12, MEDIUM-1/2, LOW-1..8, L4, L6, build notes)
  - 18: link check

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/docs/runtime-agents.md: a dated Phase 10 header note, plus "*Phase 10 (2026-11-11)*" notes at:
  - section 0 item 4
  - stage 10 row
  - version labels (now rag-verify-v3 and rag-audit-v2)
  - 3.3 (v2 goldens)
  - 7.2 (VERIFIED may be KEPT, WEAKENED or REMOVED)
  - 7.5
  - 7.6 (L3 closed in code; the Phase 9 history is kept)
  - 9 (QueryAudit v2 claims; new items 6 and 7: index order, indexPersisted, services fail closed for ANSWERED)
  - 11 items 5-7 and 17
  - 11.1 (what was delivered and what remains)
  - 13
  - 15

  The original text is unchanged. git diff --stat: 33 lines changed.
- /Users/roserobot456/Projects/scholar_chain/docs/storage.md: a Phase 10 update note.
  - 3.3: eight tables; a table of the three new tables with keys, write rules and TTL; read-back verification on all eight stores; config v3 keys and rules.
  - New 3.5: LocalDynamoDbClient and LocalObjectStore, memory-only and must not back a deployed service.
  - Section 4: key table rows and a TTL paragraph addendum.
  - Section 10: cleanup note.
  - Section 13: DynamoDbConfig now eight tables.
  - Section 14: link-check note.

  git diff --stat: 38 lines changed.

COMMANDS RUN (all read-only): git status, git diff --stat, git rev-parse; grep, sed, tail and wc over sources and over target/phase10-logs/*.log; find and stat on modules/services; ls of the goldens; ps for an sbt JVM (none was running); a bash `-e` loop over the extracted relative link targets.

TEST RESULTS: No command was replayed; the work order forbids sbt. All counts are quoted from logs:
- core.log:1258 "Tests: succeeded 1228, failed 0, canceled 0", :1261 EXIT=0
- storage.log:419 "succeeded 312, failed 0, canceled 4", :425 EXIT=0
- storage-c2.log:433 "succeeded 324, failed 0, canceled 4", :439 EXIT=0
- rag.log:277 "succeeded 249, failed 0", :283 EXIT=0
- services.log:103 "succeeded 56", :106 EXIT=0
- services-c2.log:113 "succeeded 60", :119 EXIT=0
- services-fix.log:125 "succeeded 65", :132 EXIT=0
- services-review-fix.log:225 "Tests: succeeded 79, failed 0, canceled 0, ignored 0, pending 0", :230 EXIT=0
- cross-module.log:910 "succeeded 642, failed 1", :916 EXIT=1
- cross-module-socket.log:43 "succeeded 5, failed 0", :46 EXIT=0
- cross-module-rerun.log:932 "Tests: succeeded 653, failed 0, canceled 0, ignored 0, pending 0", :935 EXIT=0
- a2-build.log:583 EXIT=0

The docs say plainly that no full sbt check has run in Phase 10.

VALIDATION RESULTS: The Glob tool is not available in this session ("Error: No such tool available: Glob"), so I checked existence with a read-only bash `[ -e ]` loop over every relative link in the three files. Output: "checked=40 broken=0". Section anchors are not used.

ASSUMPTIONS / facts I could not fully source (all marked in the text):
- Graph exploration routes would answer 502 under Main. This is an ASSUMPTION from reading LocalAnalyticsGraphStore (no delegate, runtime queries only). STATE says the same, also read from code.
- LocalDynamoDbClient has no TTL expiry. Based on a grep only.
- INVALID_HEADER is declared but never emitted. Based on a grep only.
- These are UNVERIFIED: the jar and Docker start-up, Main against a real export, and the agent-reported test counts in ShownActionPersistenceSpec (12) and the LocalObjectStore tests (12).
- The mapping of the ten required tests to test names is mine.

RISKS / INCONSISTENCIES FOUND:
1. STATE.md "Step status" table (lines 112-125) is stale. It shows f and g as "pending", but the ledger above it records step f, f2 and reviews #1 and #2 as DONE.
2. A stale source comment. ServiceSettings.scala lines 89-92 still call the token env-var names "an open item for domain-engineer", which human decision 14 closed. Owner: service-engineer. Recorded in services.md 17.3; not edited.
3. ApiErrorCode.InvalidHeader (400) has no emitter in modules/services/src/main.
4. The published route timeout for POST /v1/query (sync + storeCall) differs from the code path: admission wait, then the sync budget, with a replay adding a second store step. HttpServer's backstop uses sync + 2×storeCall. This is documented, not a defect claim.
5. ExplainService reads QueryAudit v2 from the key prefix `query-audit/v1/`. The key prefix and the schema version differ, which is not a defect but may confuse readers.
6. runtime-agents.md still carried rag-verify-v2 and rag-audit-v1 (now v3 and v2 in RuntimeConfig.scala:31,34). Updated with a dated note.
7. The test-engineer's f2 report never reached the orchestrator, so the test caveats rely on the step f caveats and review #2 LOW-6.

No secret value appears in any file; only env-var names are used.

MANUAL ACTION REQUIRED: None from docs. The full sbt check (step i) must still run. These docs make no source file newer than the marker.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: step i, the ONE full `sbt check` (test-engineer), then human review of docs/services.md section 17 (deployment preconditions).
