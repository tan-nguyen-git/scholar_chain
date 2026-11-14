# Report 06: infra-engineer, step a3b (smoke-test.sh researcher name and stale text)

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 06: infra-engineer, step a3b (Phase 13): smoke-test.sh researcher name and stale text". Timestamp: not recorded by the agent. Condensed by the orchestrator; agent-reported unless the orchestrator note says otherwise.

STATUS: COMPLETE. OWNER: infra-engineer. No hook block reported. No script, sbt, Docker, Terraform or AWS command run.

## Files modified: `scripts/smoke-test.sh` only
1. Header "The researcher name" (lines 53-73): stale pointer to `BindAndStartSpec.scala` line 345 replaced by the test name ("answer the same first candidate name in two independent starts, the second with the container recipe, with evidence and provenance"), its `question` helper and the `SMOKE-CANDIDATE` / `SMOKE-NAME` log lines; "names are in no log" replaced by a pointer to `target/phase13-logs/a1b-services-test.log` (candidates 1-4 ANSWERED, candidate 5 `Yasmine N. El-Glaly` REJECTED_PLAN, not to be used); states the default depends on the git-ignored Phase 8 export, that the test cancels where it is absent, that another export can change the name (rerun the test, use the `SMOKE-NAME` name); any outcome other than ANSWERED is a failed check (`CHECK query-outcome FAIL`, exit 5).
2. Arguments, configuration, usage (lines 90, 105-106, 127): default stated; the argument wins over the environment variable; name optional in `--local` usage.
3. Argument parsing (lines 278-287): `readonly SC_DEFAULT_RESEARCHER_NAME="Mustafa Bilgic 0001"`; flag `SC_RESEARCHER_NAME_GIVEN` set by `--researcher-name`.
4. Local preflight (lines 427-436): "required" refusal replaced; default applied only in local mode when neither the argument nor `SC_OPS_SMOKE_RESEARCHER_NAME` gives a name; an explicitly empty `--researcher-name ""` is still refused (exit 2); control-character and 200-character checks unchanged and apply to the default.
5. Step 5 hint text now points to the `SMOKE-NAME` line; check name, result and exit code unchanged.
Cloud-mode refusal (line 727) unchanged; the default is never applied in cloud mode. All other refusals, exit codes, step numbers and markers unchanged. No other script touched (grep found no other file with the stale claims).

## Commands run (agent-reported)
grep searches; `bash -n scripts/smoke-test.sh` EXIT 0; `shellcheck scripts/smoke-test.sh` EXIT 0; `git diff --stat -- scripts/smoke-test.sh` (602 insertions, 23 deletions against HEAD, includes the a3 rewrite). Nothing run.

## Assumptions and risks
Test name at `BindAndStartSpec.scala` line 293, cancel at 295, `question` helper 318, log lines at 375 and 423; log lines 82-92 match report 05 (line 92 `SMOKE-NAME ... [Mustafa Bilgic 0001] ... stable-across-runs=true`). Not checked: the container answers the name as the in-process test did. Design choice: empty `SC_OPS_SMOKE_RESEARCHER_NAME` falls back to the default; empty `--researcher-name ""` refused. Risks: the default is tied to the git-ignored Phase 8 DBLP 1k export; a different export or `SC_OPS_SMOKE_EXPORT_DIR` without a name will probably fail `query-outcome` (never a false pass). `smoke-test.sh` is still AUTHORED, NOT APPROVED (registry empty).

NEXT GATE: code-reviewer reviews this diff with `BindAndStartSpec.scala`; then a human-authorised local smoke run (`scripts/smoke-test.sh --local`, no name argument needed); then the phase's one full check.

## Orchestrator observation (2026-11-13)
Ran `bash -n scripts/smoke-test.sh` (OK) and `shellcheck scripts/smoke-test.sh` (`EXIT=0`). `grep -n` shows `readonly SC_DEFAULT_RESEARCHER_NAME="Mustafa Bilgic 0001"` at line 282, the empty-argument refusal at line 430 and the fallback at line 432. Not observed: any script run, the header text, the diff.
