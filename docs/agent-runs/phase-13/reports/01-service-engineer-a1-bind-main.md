# Report 01: service-engineer, step a1 (bind switch, Main arguments, provider key names)

Source: subagent hand-back (handback 1 of 1), delivered to the orchestrator 2026-11-13. First line of the brief: "Brief 01: service-engineer, step a1 (Phase 13, stage S11)". Timestamp: not recorded by the agent. The orchestrator re-observed the log tail (see the end). The text below is the agent's report, condensed only where marked; it is agent-reported unless the orchestrator note says otherwise.

STATUS: COMPLETE. OWNER: service-engineer.

## Files created (agent-reported)
- `modules/services/src/test/scala/scholarchain/services/BindAndStartSpec.scala` (13 new tests)
- `modules/services/container/scholarchain-local.conf` (local container configuration, no secrets, dummy names; configVersion 3, policies `er-researcher-v1` and `graph-v1-er-researcher-v1`, window 2015 to 2018)
- `target/phase13-logs/a1-services-test.sh` and logs `a1-services-test-run1.log`, `a1-services-test.log`

## Files modified (agent-reported)
- `ServiceSettings.scala`: line 137 `allowNonLoopbackBind: Boolean = false` (last field, defaulted); 141 `bindErrors`; 213 `literalAddress` (literal IPv4/IPv6 only, no DNS, rejects zone indexes and brackets); 221 rule `bindErrors(host, allowNonLoopback)` (messages never repeat the host); 202-203 `AnthropicKeyEnv = "ANTHROPIC_API_KEY"`, `VoyageKeyEnv = "VOYAGE_API_KEY"` (names only, nothing reads them); 194 `WildcardHosts` (unused constant); scaladoc states the trade-off.
- `HttpServer.scala` line 81: `bind` refuses whatever `settings.bindErrors` refuses.
- `Main.scala`: 63 `Usage`; 96 strict `parseArgs` with `--bind-host <address>` and `--allow-non-loopback-bind` (unknown, repeated or valueless arguments refused without echoing them); 144 `renderAddress`; 187 settings from arguments; 246 real host and port in the listening line; 250 WARNING on a non-loopback bind; scaladoc has the container start recipe.

## Commands run (agent-reported)
`ps ... grep "[j]ava.*sbt"` before each run (`none`); two runs of `sbt --batch services/test` via `nohup bash target/phase13-logs/a1-services-test.sh` (run 1 had two compiler warnings in the new spec, fixed; run 2 clean). No full `sbt check`, no Docker, no cloud call, no apply.

## Test results (agent-reported, run 2)
`Suites: completed 11, aborted 0`; `Tests: succeeded 92, failed 0, canceled 0`; `All tests passed.`; `EXIT=0`. Previous services count 79 (`target/phase11-logs/services-repair.log`), so 13 new. The log has 3 `AUDIT_INCOMPLETE` WARN lines and 4 "sleep interrupted" traces, identical in counts to phase 10 and 11 logs (from `TestWorld$ExplorableGraph`, existing suites).

New tests cover: default loopback-only (wildcard, private IPs, `127.0.0.2`, host names refused, no host echoed); with the opt-in literal addresses accepted (`0.0.0.0`, `::`, `10.0.0.5`, `172.17.0.2`, `fd00::1`, `2001:db8::7`) while host names, `localhost`, zone-indexed, bracketed, malformed and loopback literals stay refused; wildcard bind serves `/healthz` 200 and `/metrics` 401; `parseArgs` defaults 127.0.0.1:8080, order-free, strict; `Main.start` refuses a wildcard without the opt-in before reading the export; provider key names fixed and distinct; container conf loads through the core loader. A real-fixture test runs `Main.start` with the real `loadExport` over the git-ignored `target/phase8-spark/dblp-1000/...` export: `/readyz` 200, five `POST /v1/query` calls returned 200, four ANSWERED with non-empty evidence and provenance, every evidence href 200; one gave REJECTED_PLAN. That test cancels when the export is absent.

## Validation
Routes, status mapping, timeouts and health checks unchanged. Terraform `main.tf` lines 263-265 inject `ANTHROPIC_API_KEY`, `VOYAGE_API_KEY`, `SC_API_QUERY_TOKEN`: same names, no mismatch; infra-engineer may drop the "ASSUMED" wording (`main.tf` 259-261, Terraform README 307-308).

Container start recipe: mount the export read-only at its host absolute path (manifests hold absolute paths); mount the conf and set `SCHOLARCHAIN_CONFIG_FILE`; pass `-e SC_API_QUERY_TOKEN` by name; publish `-p 127.0.0.1:8080:8080`; command `--export-dir <abs>/_load/graph=graph-v1-er-researcher-v1/run=run-8d1e2f3a-0301-4000-8000-000000000301 --spark-run run-8d1e2f3a-0301-4000-8000-000000000301 --bind-host 0.0.0.0 --allow-non-loopback-bind`.

Security trade-off of the opt-in: plain HTTP, no TLS; the bearer token is the only gate; `/healthz` and `/readyz` unauthenticated; Pekko HTTP 1.3.0 lacks 1.4.x hardening (docs/services.md 17.1 item 1) and the opt-in removes the loopback control; MEDIUM-2 (`/readyz` can open a breaker) is reachable by anyone who reaches the port. Reachability is the human's choice.

## Assumptions (UNVERIFIED)
User 10001:10001 can read the mounted files on Docker Desktop for macOS; file sharing includes `/Users`; tests run with the repository root as working directory (held).

## Risks
Fixture is git-ignored (`target/`), so a clean clone lacks it and the real-export test cancels; mount path is tied to host path by absolute paths in manifests; the ECS task still has no export or config (Terraform sets no `SCHOLARCHAIN_CONFIG_FILE`), a deployed task would still exit 2; `parseArgs` is now strict (no caller found by grep in `modules/` or `tests/`; `ConfigOmissionAdversarialSpec` not run); `WildcardHosts` unused; one of five fixture questions gave REJECTED_PLAN, the smoke script must choose a name known to answer; formatting confirmed only by the PostToolUse hook, `scalafmtCheck` not run separately.

## Manual action required
Start the Docker daemon; decide the exposure path for a non-loopback bind; security review planned. Expected SubagentStop block (section 16 rule 6): the agent said it could not quote it in advance; **no hook block text was included in the hand-back**.

## Routed items (agent)
- documentation-engineer: `docs/services.md` sections 4.4, 14, 16 (79 to 92), 17.1 item 1, 17.3.
- infra-engineer: `smoke-test.sh` docker recipe, export-exists check, token by name; remove "ASSUMED" wording; `services_container_command` stays empty.
- spark-engineer (optional): reproducible fixture export with portable table URIs so a clean clone can run the smoke test.

NEXT GATE: independent security and code review of the bind opt-in and strict parser; infra-engineer finalizes `smoke-test.sh`; the one full check (`scripts/check.sh`, test-engineer) clears the test marker.

## Orchestrator observation (2026-11-13)
Read `target/phase13-logs/a1-services-test.log` tail: `Total number of tests run: 92`, `Tests: succeeded 92, failed 0, canceled 0`, `All tests passed.`, `EXIT=0`; `[warn]`/`[error]` count 0. `git status --short` shows the three modified `.scala` sources, new `BindAndStartSpec.scala` and `modules/services/container/`. No sbt JVM running. Not observed by the orchestrator: the code itself (no diff read yet), the fixture-test behaviour, any Docker run.
