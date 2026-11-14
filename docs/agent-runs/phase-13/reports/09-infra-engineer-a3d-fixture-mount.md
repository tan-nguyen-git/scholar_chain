# Report 09: infra-engineer, step a3d (smoke-test.sh: mount at /fixture, pass the mapping)

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 09: infra-engineer, step a3d (Phase 13): mount the export at /fixture and pass the URI prefix mapping". Timestamp: not recorded by the agent. Condensed by the orchestrator; agent-reported unless the orchestrator note says otherwise.

STATUS: COMPLETE. OWNER: infra-engineer. No hook block reported. No script, sbt, Terraform or AWS command run. Files: only `scripts/smoke-test.sh` (local mode only); one scratchpad probe `probe.sh`.

## Changes (agent-reported)
- Header "Container recipe" (about lines 23-50): the false "mounted at its host absolute path" claim is gone; now `-v <host export dir>:/fixture:ro` plus `--uri-prefix-map <host export dir>=/fixture`, manifests and `.crc` sidecars read byte-identical; the old recipe is stated to have been OBSERVED TO FAIL on Docker Desktop for macOS (report 07, STATE.md), and the new one UNVERIFIED in a container until the next `--local` run; path rules listed; command line shows `--export-dir /fixture/_load/graph=graph-v1-er-researcher-v1/run=<run>`.
- `SC_OPS_SMOKE_EXPORT_DIR` configuration line (about 116) states the new rules.
- Preflight (about 459-485): existing absolute, `.`/`..`, `:`, `,`, control-character checks unchanged; new refusals (exit 2): `=`, `\`, `?`, `#`, `@` or whitespace (474-475); empty path (root) or `//` empty segment after stripping the trailing `/` (478-479); path over 4096 characters (481-482); `readonly SC_FIXTURE_MOUNT="/fixture"` (485).
- Step 2 exit 3 "outside the export" check (539-548): every S3-manifest `.tables[].uri` must start with `<export>/`; now also a non-string uri or a remainder with a `.` or `..` segment counts as outside, matching `UriPrefixMap.mapTables`; message mentions the mapping.
- Step 3 (590-615): `SC_CONTAINER_LOAD_DIR=/fixture/_load/graph=${SC_GRAPH_POLICY}/run=${SC_SPARK_RUN}`, `SC_URI_PREFIX_MAP=${SC_EXPORT_DIR}=/fixture`; mount `-v "${SC_EXPORT_DIR}:${SC_FIXTURE_MOUNT}:ro"`; arguments `--export-dir "$SC_CONTAINER_LOAD_DIR" --uri-prefix-map "$SC_URI_PREFIX_MAP"`; host-side manifest-existence checks unchanged. Record gets `container_export_dir=`.
- Unchanged: researcher-name default, every other refusal, exit codes, the 9 local step markers, all cloud mode. No other script repeats the false claim (grep of `scripts/`).

## Test results and validation (agent-reported)
First shellcheck rc 1 (SC1003 info at line 474, `*'\'*`), changed to `*\\*`; final `bash -n` rc 0 and shellcheck rc 0. Scratchpad probe of the new case pattern: `/a/b` ok; `/a=b`, `/a\b`, `/a?b`, `/a#b`, `/a@b`, `/a b`, `/a<TAB>b` refused; `/a//b` empty-segment refusal. jq filter on synthetic URIs: 4 outside (expected); second synthetic set: 0. On the real manifest: 0 outside of 349 tables. Docker probes (`docker run --rm --pull never -v <export>:/fixture:ro --entrypoint ls scholarchain-services:local <dir>`, no `-R`): `/fixture/_load/graph=.../run=...` listed the four load manifests (rc 0); the first mapped table directory listed `_SUCCESS` and one `.snappy.parquet` (rc 0). Not observed by the agent: a full container start with the new arguments; `.crc` dotfile visibility (plain `ls` hides them).

## Assumptions and risks
`Main` accepts `--uri-prefix-map` as in report 08 (parse rules read from `UriPrefixMap.scala` lines 53-71, not run); only S3-manifest table URIs are mapped. The script stays AUTHORED, NOT APPROVED (registry empty). The new recipe is UNVERIFIED end to end; the host export path appears in the container argument list (visible in `docker inspect`, not a secret); the stricter step 2 turns a non-string uri into exit 3 (previously jq would have errored, exit 1).

NEXT GATE: orchestrator reruns `scripts/smoke-test.sh --local`; code-reviewer reviews this diff with a1c.

## Orchestrator observation (2026-11-13)
Ran `bash -n scripts/smoke-test.sh` (OK) and `shellcheck scripts/smoke-test.sh` (`EXIT=0`); no sbt running. Not observed: the script diff, the probes, the jq results. **Image staleness found by the orchestrator:** `scholarchain-services:local` was built by `package.sh` before a1b and a1c (18:41), so it does not contain `--uri-prefix-map`; the smoke rerun needs a rebuild first (package.sh rerun launched, see STATE.md).
