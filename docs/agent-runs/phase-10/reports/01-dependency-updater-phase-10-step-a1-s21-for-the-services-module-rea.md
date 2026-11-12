# Report 01: dependency-updater

Source: final SubagentHandback report of a subagent run, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Handback 1 of 1 from this run.

Work order (first line of the brief): Phase 10, step a1 (S21 for the services module). Read CLAUDE.md, docs/agents.md, docs/agen

Timestamp (UTC): 2026-11-11T20:05:18.046Z

---

STATUS: BLOCKED-ON

**Summary:** I picked Apache Pekko HTTP 1.3.0 on Apache Pekko 1.7.1 and wrote both keys and the evidence report. The status is BLOCKED-ON, not COMPLETE, for three reasons. I did not run `sbt check`, as the brief forbids. No approved vulnerability scanner was named. And there is a version trade-off only the human can decide: the newest Pekko HTTP (1.4.x) has parsing fixes that 1.3.0 lacks, but it would push the Scala library above the ledger bound.

OWNER: dependency-updater

WORK ORDER: Phase 10 step a1 (S21 for `services`). Inputs: `docs/agent-runs/phase-10/prompt.md` sections 5, 7, 8; `docs/agent-runs/phase-10/STATE.md` human decision 1 (2026-11-11).

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/reports/dependencies/phase-10-services-http.md
- Scratchpad only, not in the repository:
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-La263g/b1e2667d-866d-4e38-a886-e9ba64fc5f2b/scratchpad/pekko/pom.xml
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-La263g/b1e2667d-866d-4e38-a886-e9ba64fc5f2b/scratchpad/http4s/pom.xml
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-La263g/b1e2667d-866d-4e38-a886-e9ba64fc5f2b/scratchpad/osv-query.json
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-La263g/b1e2667d-866d-4e38-a886-e9ba64fc5f2b/scratchpad/tools/jarscan.py
  - /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-La263g/b1e2667d-866d-4e38-a886-e9ba64fc5f2b/scratchpad/tools/LedgerCheck.java
  - the downloaded jars in /private/tmp/claude-501/-Users-roserobot456--claude-spares-spare-La263g/b1e2667d-866d-4e38-a886-e9ba64fc5f2b/scratchpad/pekko-jars/

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/project/dependency-ledger.properties
  - Two new keys, `pekko.version=1.7.1` and `pekko.http.version=1.3.0`, in a new "Services HTTP layer" comment section.
  - The header comment now names the 2026-11-11 observation and the new report.
  - No existing value changed.
  - Observed `git diff --stat`: `1 file changed, 31 insertions(+), 1 deletion(-)`.

COMMANDS RUN (all observed):
1. `ps -axo pid,command | grep "[j]ava.*sbt"` printed nothing (no sbt JVM). `date -u` printed `Wed Nov 11 19:57:45 UTC 2026`.
2. `curl` of Maven Central `maven-metadata.xml` and `.pom` files for Pekko, Pekko HTTP, http4s, `scala3-library_3`, ssl-config and parboiled (all HTTP 200). URL list is in report section 9.
3. `which cs coursier mvn osv-scanner trivy grype dependency-check`: only `/opt/homebrew/bin/mvn` was found. `mvn -v` printed Maven 3.9.12, Java 17.0.20.1.
4. My first `mvn dependency:tree` command used `$S` redirect targets, which the brief forbids. The hook blocked it, verbatim:
   `PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer Route: factory-engineer, through the orchestrator, after human ratification and a session restart. This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence.`
   - The targets were my scratchpad, not a constitutional file. This is the fail-closed rule for `$NAME` targets.
   - I reran the same command with literal absolute scratchpad paths, as `docs/agents.md` section 10 prescribes ("Write such targets as literal absolute paths"). Please judge whether that rerun was acceptable under rule 16.4.
5. `mvn -q -B -f <scratchpad>/pekko/pom.xml dependency:tree ...` gave `pekko mvn exit=0`. The same for http4s gave `http4s mvn exit=0`. The trees are quoted verbatim in report section 3.1.
6. A shell loop read every resolved POM in `~/.m2` for its declared `scala3-library_3`, `scala-library` and `org.scala-lang.modules`.
7. `mvn ... dependency:copy-dependencies` gave `exit=0`, then `python3 -I jarscan.py` read the jars, then `unzip -Z1` checked for duplicate entries. The only repeated entry besides `META-INF/LICENSE`, `META-INF/NOTICE` and `MANIFEST.MF` (which the scan left out) was `reference.conf`.
8. `curl` of the Pekko and Pekko HTTP release-notes and security pages (HTTP 200). The GitHub releases API returned an empty list.
9. `curl -X POST https://api.osv.dev/v1/querybatch`, twice (output under VALIDATION RESULTS).
10. `grep` of the Spark 4.1.1 parent POM in the coursier cache for `pekko|parboiled|ssl-config|akka`: 0 matches.
11. `java LedgerCheck.java <ledger>`, then `git diff --stat` and `git status --short`.

TEST RESULTS: none. I ran no `sbt check` and no sbt task, because the brief forbids it. No sbt output exists to quote. The only ledger validation is `java.util.Properties` parsing, observed:
```
keys=25
pekko.version=1.7.1
pekko.http.version=1.3.0
scala3.version=3.3.7
typesafe.config.version=1.4.9
bad=0
```

VALIDATION RESULTS: no approved scanner was named, so under role law 4 **the vulnerability review is INCOMPLETE**. What I ran instead was an OSV.dev lookup, not a scanner.
- Batch query of 23 exact coordinates: Pekko HTTP 1.3.0 and 1.4.2, the Pekko 1.7.1 modules, ssl-config-core 0.7.1, parboiled 2.5.1, reactive-streams 1.0.4, config 1.4.9, scala3-library 3.3.7, scala-library 2.13.16, http4s 0.23.37. Response, verbatim:
```
{"results":[{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{}]}
HTTP 200
```
- Positive control (snappy-java 1.1.10.8) plus package-wide queries with no version, for Pekko and ssl-config. Response, verbatim:
```
{"results":[{"vulns":[{"id":"GHSA-gwq9-9ffj-mvrv","modified":"2026-10-27T15:47:24.498155Z"},{"id":"GHSA-q233-g92q-qxp6","modified":"2026-10-27T15:47:24.815707Z"},{"id":"GHSA-xqrx-qh46-34m7","modified":"2026-10-27T15:47:25.122359Z"}]},{},{},{},{},{},{}]}
HTTP 200
```
- The full claim: on 2026-11-11, OSV holds no advisory for these coordinates. The closure checked is the Maven-resolved one, not an sbt-resolved classpath.
- I did not check the Apache Announce mailing list archive or the Pekko security-announcements subpage.

ASSUMPTIONS (each addition; these are new keys, not bumps, so there is no old version):
- `pekko.version`: none, now 1.7.1.
  - Governs `org.apache.pekko:pekko-actor_3` and `pekko-stream_3` (Compile), and `pekko-testkit_3` and `pekko-stream-testkit_3` (Test).
  - Observed: it is the newest 1.x release; its POM declares `scala3-library_3` 3.3.7 and `config` 1.4.9, equal to the ledger.
  - Release notes read: Pekko releases-1.7 (1.7.0 and 1.7.1 bug fixes; "1.7.x releases support Java 8 and above").
- `pekko.http.version`: none, now 1.3.0.
  - Governs `pekko-http_3` (Compile) and `pekko-http-testkit_3` (Test).
  - Observed: its POM declares `scala3-library_3` 3.3.6. Every 1.4.x POM (1.4.0, 1.4.1, 1.4.2) declares 3.3.8, whose scala-library is 2.13.18, above `scala213.runtime.version` 2.13.17.
  - Release notes read: Pekko HTTP releases-1.3 ("use Pekko 1.1.x jars (or later 1.x releases)") and releases-1.4.
- Rejected:
  - http4s 0.23.37: 26 transitives, and fs2 3.14.0 declares scala3 3.3.8.
  - http4s 0.23.38: its POM declares 3.3.8.
  - http4s 1.0.0-M49 and Pekko HTTP 2.0.0-M2: milestones.
  - Pekko 2.0.0: a new major line.
  - JDK httpserver: human decision 1 chose a library.
  - cask, Tapir, ZIO HTTP: not evaluated.
- JSON stays upickle only: Pekko HTTP's Compile closure has no JSON library (spray-json is test scope only). Bodies go through the built-in String and ByteString marshallers.
- How `verifyLedger` enforces the bound (read from `build.sbt` lines 463-485): it checks only the sparkAnalytics Compile scala-library. It would NOT catch a 2.13.18 arriving through `services` or `crossModuleTests`.
- Assumed, not verified: sbt/coursier resolves `services` to 3.3.7 and 2.13.16, as the POM maxima imply. Whether sbt 1.13.0 overrides a transitive `scala3-library_3` back to `scalaVersion` is UNVERIFIED.

RISKS:
1. **HTTP parsing hardening gap.** Pekko HTTP 1.4.1 and 1.4.2 carry fixes that 1.3.0 lacks: Content-Length parsing (PR1243), CRLF injection through chunk trailers (PR1270), Transfer-Encoding rejection (PR1267), chunk-size whitespace (PR1257), multipart header state (PR1279), and HTTP/2 items. No advisory exists for them. Mitigations are in report section 4: run behind the load balancer, keep HTTP/2 off, cap `max-content-length`, reject chunked request bodies if they are not needed.
2. **Assembly config merge.** Every Pekko `reference.conf` must be concatenated into the fat JAR. The current default concat should handle it, but this is UNVERIFIED until `services/assembly` runs and the jar starts. LICENSE and NOTICE are covered by the existing rename rule. There are no `META-INF/services` files, no `module-info.class`, and no duplicate classes.
3. **Fat JAR size.** The `services` jar grows by about 24.4 MB.
4. **Testkit and scalatest patch level.** `pekko-http-testkit` 1.3.0 was built against scalatest 3.2.19; the ledger pins 3.2.20 (same 3.2 line).
5. **Logging.** Pekko logs through its own logger unless `pekko-slf4j` is added. That would need a new ledger key.

MANUAL ACTION REQUIRED:
1. Human architect: choose report section 4 option (A) keep Pekko HTTP 1.3.0 (the current ledger), or (B) 1.4.2, which accepts scala3-library 3.3.8 / scala-library 2.13.18 on the `services` and `crossModuleTests` classpaths. (B) is a Scala runtime change and needs approval.
2. Human architect: name an approved vulnerability scanner, or accept the OSV lookup as incomplete.
3. No major upgrade is proposed.

BLOCKED-ON OWNER:
- build-engineer, through the orchestrator: wire the lines below, run `sbt services/test`, and later the phase's one full `sbt check`.
- Human architect: items 1 and 2 under MANUAL ACTION REQUIRED.

BLOCKED-ON EVIDENCE:
- No sbt resolution or `sbt check` output exists for these keys, because I was forbidden to start sbt.
- The ledger keys are inert until `build.sbt` reads them.
- Lines for build-engineer to add to `services` `libraryDependencies`, nothing else (report section 7):
```scala
"org.apache.pekko" %% "pekko-actor"          % L.value("pekko.version"),
"org.apache.pekko" %% "pekko-stream"         % L.value("pekko.version"),
"org.apache.pekko" %% "pekko-http"           % L.value("pekko.http.version"),
"org.apache.pekko" %% "pekko-http-testkit"   % L.value("pekko.http.version") % Test,
"org.apache.pekko" %% "pekko-stream-testkit" % L.value("pekko.version") % Test,
"org.apache.pekko" %% "pekko-testkit"        % L.value("pekko.version") % Test
```
- Why these are declared explicitly: pekko-http declares pekko-stream as `provided`, and pekko-http-testkit declares both Pekko testkits as `provided`.

NEXT GATE: once the lines above are wired, build-engineer checks these three things in its `sbt services/test` run:
- `services/update` resolves scala3-library 3.3.7 and scala-library 2.13.16.
- `crossModuleTests` shows no cross-version suffix error.
- `services/assembly` builds with Pekko's `reference.conf` blocks concatenated.

After that: code-reviewer (S13), then the one full `sbt check` (step i).
