# Report 02: build-engineer

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step a2 (S01 build structure for services). Read CLAUDE.md, docs/agents.md, docs

Timestamp (UTC): 2026-11-11T20:08:01.525Z

---

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 10, step a2 (S01). Add the six Pekko dependency lines to the `services` project in build.sbt, reading versions from the ledger. Check resolution, compile, assembly with a merged reference.conf, crossModuleTests Test/compile, verifyLedger and the sbt format check. No full `sbt check`, and no marker write.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/a2-build.sh (the launch script, under target/)
- /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/a2-build.log (the evidence log, ends with `EXIT=0`)

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/build.sbt: 12 lines added and 1 changed, all in the `services` `libraryDependencies`. A comma was added after the hadoop-client-runtime line. Then come two comment blocks and these six lines, using the accessor the file actually uses, `L.value(...)`. There is no version literal.
  "org.apache.pekko" %% "pekko-actor" % L.value("pekko.version"),
  "org.apache.pekko" %% "pekko-stream" % L.value("pekko.version"),
  "org.apache.pekko" %% "pekko-http" % L.value("pekko.http.version"),
  "org.apache.pekko" %% "pekko-http-testkit" % L.value("pekko.http.version") % Test,
  "org.apache.pekko" %% "pekko-stream-testkit" % L.value("pekko.version") % Test,
  "org.apache.pekko" %% "pekko-testkit" % L.value("pekko.version") % Test
  - I added no merge rule, no excludeDependencies and no dependencyOverrides.
  - I did not change `services` dependsOn.
  - I did not touch the ledger.

COMMANDS RUN (observed):
1. `ps -axo pid,command | grep "[j]ava.*sbt"` printed nothing before launch, so no sbt was running.
2. I ran `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase10-logs/a2-build.sh`. It starts one sbt JVM that runs these tasks in order:
   - `services/update`
   - `services/evicted`
   - `show services/Compile/dependencyClasspath`
   - `show services/Runtime/fullClasspath`
   - `show services/Test/dependencyClasspath`
   - `services/compile`
   - `services/test`
   - `crossModuleTests/Test/compile`
   - `show crossModuleTests/Test/dependencyClasspath`
   - `verifyLedger`
   - `scalafmtSbtCheck`
   - `services/assembly`
   I polled the log with an until-loop. Last log line: `EXIT=0`. Every task printed `[success]`. `grep -c -i "\[error\]|\[warn\]|conflicting cross-version"` returned 0.
3. Resolved versions (observed in the log):
   - `services/evicted`: `org.scala-lang:scala3-library_3:3.3.7 is selected over {3.3.1, 3.3.6}`. pekko-http_3, pekko-http-core_3 and pekko-parsing_3 1.3.0 depend on 3.3.6. parboiled_3 2.5.1 and geny_3 depend on 3.3.1. pekko-actor_3 and pekko-stream_3 1.7.1 depend on 3.3.7.
   - `services/evicted` also showed `com.typesafe:config:1.4.9 is selected over 1.4.5`. ssl-config-core_3 0.7.1 asks for 1.4.5. pekko-actor and core ask for 1.4.9, which is the ledger value.
   - On the services Compile, Runtime and Test classpaths: scala3-library_3-3.3.7.jar and scala-library-2.13.16.jar. There is no other scala-library version on those three.
   - Pekko jars: pekko-actor_3, pekko-stream_3 and pekko-protobuf-v3_3 at 1.7.1. pekko-http_3, pekko-http-core_3 and pekko-parsing_3 at 1.3.0. Then ssl-config-core_3 0.7.1, parboiled_3 2.5.1, reactive-streams 1.0.4 and config 1.4.9. On Test only: pekko-http-testkit_3 1.3.0, pekko-stream-testkit_3 1.7.1, pekko-testkit_3 1.7.1 and scalatest_3 3.2.20.
   - The crossModuleTests Test classpath holds one scala-library-2.13.17.jar. That comes from Spark, which was already in Test scope before this change; verifyLedger reports Spark's scala-library as `resolved 2.13.17 <= 2.13.17`. The only `_2.13` artifacts there are Spark's existing closure (spark-*, json4s, chill, scala-xml_2.13 and so on). There are no `pekko-*_2.13` artifacts.
4. `verifyLedger` printed sbt.version = 1.13.0, .scalafmt.conf = 3.11.5, the Dockerfile FROM matching the ledger, and `sparkAnalytics Compile scala-library <= ledger scala213.runtime.version: resolved 2.13.17 <= 2.13.17`, then `[success]`.
5. `scalafmtSbtCheck` printed `scalafmt: Checking 2 Scala sources ...` and then `[success]`.
6. `services/assembly` printed these merge counts: Rename 118, Deduplicate 764, Discard 360, FilterDistinctLines 4, Concat 5. Then `Built: .../target/modules/services/scala-3.3.7/scholarchain-services.jar` and `[success]`.
7. Jar inspection with `unzip -l` / `unzip -p`. I did not start the jar.
   - The jar root holds reference.conf (130630 bytes, 2726 lines), version.conf and pekko-http-version.conf.
   - In reference.conf: `ssl-config {` (line 4), `include "version"` (177), `pekko {` (179) with `actor {`, `include "pekko-http-version"` (1621), `pekko.http {` (1623) with `server {` (1625) and `client {` (1968), a second `pekko.http {` (2443), and `pekko {` / `stream {` (2525-2526).
   - `grep -c "pekko.http"` = 35. The jar has 27 entries matching `org/apache/pekko/http/scaladsl/Http`.
   - Conclusion: the existing default concat rule merges every Compile Pekko reference.conf (actor, stream, http-core, http, ssl-config). No new merge rule was needed.

TEST RESULTS: `services/test` printed `[success]`. modules/services has no source files, so no tests ran; I saw no `Tests:` summary line for it. I did not run a full `sbt check` (rule 16.1).

VALIDATION RESULTS:
- `services/compile`: success.
- `crossModuleTests/Test/compile`: success, with no cross-version suffix error.
- `verifyLedger`: success.
- `scalafmtSbtCheck`: success.
- `services/assembly`: success, with a merged Pekko reference.conf.
- `git status --short` after the run: ` M build.sbt`, ` M project/dependency-ledger.properties` (dependency-updater's change, not mine), `?? docs/agent-runs/phase-10/STATE.md`, `?? reports/dependencies/phase-10-services-http.md`.

ASSUMPTIONS:
- The 5 Concat merges are the five Compile reference.conf files. This is inferred from the count and the block layout in the merged file, not from a debug listing.
- Most tasks finished in 0-2 s. That suggests incremental work, and maybe some resolution already cached by dependency-updater's Maven run. The `[success]` results were observed; the caching is not.
- Whether the jar starts with this config is UNVERIFIED, because I did not start it.

RISKS:
- Pekko HTTP 1.3.0 lacks the 1.4.x HTTP parsing hardening fixes (human decision 11; dependency report section 4).
- The vulnerability review is incomplete (human decision 12).
- verifyLedger still checks the scala-library bound only for sparkAnalytics, not for services. The upper bound for services was checked by hand in this run and is not enforced on later changes. Adding a services bound to verifyLedger would be a separate build change.
- pekko-http-testkit 1.3.0 was built against scalatest 3.2.19, and the ledger pins 3.2.20. No services test source exists yet, so this linkage is untested.
- build.sbt is now newer than `.claude/.last-test-run`, so the marker is stale until the phase's one full `sbt check`.

MANUAL ACTION REQUIRED: none. SubagentStop may block on the stale marker. That is expected under docs/agents.md 16.6. No block text had been shown to me when I wrote this report, so I have no exact refusal text to quote. I did not run a full check and did not write the marker.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer reviews the build.sbt diff (S13). Then step b, domain-engineer. The single full `sbt check` comes at step i (test-engineer).
