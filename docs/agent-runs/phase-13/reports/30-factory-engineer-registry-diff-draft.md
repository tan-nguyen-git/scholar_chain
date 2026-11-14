# Report 30: factory-engineer, DRAFT registry diff (decision 4)

Source: subagent hand-back (1 of 1), 2026-11-13, brief `briefs/30-factory-engineer-registry-diff-draft.md`. Condensed by the orchestrator; agent-reported unless marked.

STATUS: COMPLETE. Created one file: `target/phase13-logs/registry-diff-draft.md` (79 lines; ORCHESTRATOR-OBSERVED: exists, 10027 bytes, 19:52; `git status --short .claude docs/agents.md CLAUDE.md` printed nothing, so no live constitutional file changed). No unified diff exists because no live file was edited. NOTHING IS REGISTERED; the registry in `docs/agents.md` section 8 stays EMPTY until the human ratifies in Phase 14 and restarts the session.

## Content of the draft (agent)
Proposed section 8 text listing ten scripts (plan, deploy, rollback, smoke-test, cleanup, run-bounded-pipeline, package, check, run-experiment, archive-evidence) with owner, sha256 snapshot, modes, cloud-contact classification and human-approval need; approved environments still none. Change list: section 3 `scripts/**` row optionally points to section 8; sections 6, 10, 15, `settings.json` and the hook: no change proposed. Risks R1-R9 in the file.

## Risks and open items (agent)
- Hashes are a snapshot of an UNCOMMITTED tree and are enforced by no hook or script: recompute after committing the scripts and before ratification.
- Cloud-contact classification comes from headers and grep counts, UNVERIFIED by execution. Scripts never run in the cloud.
- UNVERIFIED that the ask-list pattern `Bash(./scripts/*)` covers `bash scripts/x.sh`, absolute paths or `cd` forms. D9 depends on the still-UNVERIFIED hook field `agent_type`.
- Open human decision (R7): stage mapping and executors for check.sh, package.sh, archive-evidence.sh and run-experiment.sh; under current S15 text deploy-engineer is the only executor.
- `tests/run-full-check.sh` is untracked under `tests/` and outside this registry. `scripts/lib` and `scripts/tests` fall under the existing infra-engineer row.
- Audits not run (collision, orphan in full); one-writer for `scripts/**` read from code, not probed. Floor invariants unchanged by the proposal (not re-verified by execution).
- The harness flagged the report text as instruction-shaped (settings-json pattern); the orchestrator found nothing in it asking for an action.

## Manual action (human)
Review the draft, decide R7, commit the scripts, recompute hashes, ratify in Phase 14, restart the session.
