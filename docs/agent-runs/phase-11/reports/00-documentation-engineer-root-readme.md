# Report 00: documentation-engineer (root README.md, pre-Phase 11)

Source: final SubagentHandback report, verbatim from the subagent transcript, assembled by the orchestrator (2026-11-11). Model output, not a human statement. This is pre-Phase-11 work (the root README requested by the human after Phase 10), saved under the Phase 11 folder because Phase 11 has not started.

Timestamp (UTC): 2026-11-12T01:03:10.731Z

---

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: Create the root README.md of ScholarChain (S19): summary and module table; honest status (Phases 0-10 committed, ending 52eaa35 / f55d39d; later items listed as not done, with the spec phase that delivers each); build and test commands; the subsection `Reproducing the agentic workflow` (11 steps); a bounded reproduction exercise; an 18-row agent catalog; an evidence map; the submission-item status; the safety floor and secrets rule. Write README.md only.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/README.md (424 lines, untracked, not committed)

FILES MODIFIED: none

COMMANDS RUN (all read-only; no sbt, no test, no probe, no cloud command):
- Facts: `claude --version`, `java -version`, `docker --version`, `jq --version`, `git --version`, `which sbt scala scalafmt docker aws terraform jq git uvx npx node python3 lsof`, `sw_vers`, `uname -m`.
- State: `ls` of the repo and the evidence directories, `git log`, `git status --short`, `git status -sb`, `git tag`, `git rev-parse`, `git ls-files`, `cat .claude/.last-test-run`, `ps -axo pid,command | grep "[j]ava.*sbt"` (no sbt JVM; only my own shell matched).
- Content: greps of build.sbt, the dependency ledger, docs/*.md, the phase records and the spec (lines 759-838, 2786-2815, 2975-3023, and the phase headings), plus grep of target/phase10-logs/check.log.
- Validation: `CLAUDE_PROJECT_DIR=<repo> bash .claude/hooks/validate-agent-files.sh --all < /dev/null` (read-only, checked by reading its code first), `jq empty .claude/settings.json .mcp.json`, `bash -n` on the 5 hooks, `ls -l .claude/hooks/`.
- Link check: `[ -e ]` on every relative link in README.md, a `git ls-files` tracked check, and a pattern scan of README.md.

Hook blocks met (verbatim; none was worked around, and each blocked part was dropped):
1. My command `cd .claude/agents && wc -l *.md && for f ...; sed -n '1,12p' "$f"` was blocked: `BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer`. I then read the 18 agent files with the Read tool, as the work order instructs.
2. A grep whose pattern contained the Terraform destroy text was blocked: `BLOCKED by guard-dangerous [D1-terraform-apply-destroy]: terraform apply and terraform destroy are denied to every agent`. I searched only for "probe" and "validate-agent-files" instead.
3. A `jq` filter on .mcp.json that contained the text `.env` was blocked: `BLOCKED by guard-dangerous [S1-secret-read]: the request references a .env file, key, credential store, Terraform state, or secret directory`. I did not retry it. The MCP server and variable names come from docs/agents.md section 11 and the phase-01 records.
4. A grep of settings.json with a `.env` pattern was blocked with the same S1 message. That part was dropped, and the other two reads in the command ran separately.

TEST RESULTS (command replay, quoted exactly):
- `validate-agent-files: OK (18 agents, 5 hooks, 5 commands)` / `validator exit=0`
- `jq exit=0`
- `bash -n ok:` for each of format-scala.sh, guard-dangerous.sh, guard-write-scope.sh, validate-agent-files.sh, verify-tests-ran.sh; all five are `-rwxr-xr-x`.
- `2.1.322 (Claude Code)`
- `openjdk version "17.0.20.1" 2026-08-18`
- `Docker version 29.8.0, build 88096ef`
- `jq-1.7.1-apple`
- `git version 2.52.0`
- Not installed: terraform, aws, uvx, and the scala and scalafmt CLIs.
- check.log lines quoted in the README: `Tests: succeeded 1228/150/104/67/324 (canceled 4)/249/79/653/43, failed 0`, `Total time: 1418 s`, `EXIT=0` (lines 1266-3669).
- Not replayed (marked so in the README): every sbt command, the in-session steps (`claude`, `/agents`, `/mcp`), and probes 1-4 and 10.

VALIDATION RESULTS (link check):
- 72 relative file links and 13 in-page anchors. Every file link printed `OK` under `[ -e ]`. The one empty entry is the anchor links that my regex stripped; all 13 anchors match headings.
- 3 targets exist on disk but are UNTRACKED in git, so links to them break in a fresh clone until they are committed: `docs/agent-runs/evidence-audit.md`, `docs/agent-runs/phase-10/command-output.md`, `docs/agent-runs/phase-11/prompt.md`.
- Pattern scan for a personal path, username, AWS key id, private-key header, `ghp_`, `sk-`, or a 12-digit number: no hit (`scan exit=1`). This is a pattern grep, not a proof.

ASSUMPTIONS:
- The project mapping of the nine test counts follows the build.sbt order, as phase-10/commit.md says (inferred).
- UNVERIFIED and not stated as fact in the README:
  - the Claude Code version and model used in Phases 0-10
  - the terraform-docs MCP launcher
  - the live in-session form of probe 10
  - `/agents` and `/mcp` behaviour in client 2.1.322
- Push state: `git status -sb` showed `## main...origin/main` with no ahead count (not fetched). phase-10/commit.md says "Pushed: No", and phase-11/prompt.md says the commits were pushed. The README does not claim either.
- Agent-catalog example instructions are my drafts, grounded in documented open items. None was run.

RISKS:
- The evidence tree changed while I worked. At 18:55 the orchestrator added phase-04/reports/README.md, review-findings.md for phases 7-10 and command-output.md for phases 8-10, and it updated evidence-audit.md. The README's section 8 reflects `ls` at 18:56 and says so. Later changes may make it stale.
- All 2026-11-11 evidence files, evidence-audit.md and phase-11/ were untracked when I wrote the README. It says this plainly.
- CLAUDE.md and docs/agents.md headers still say DRAFT, although phase-01 and phase-08 human-decision.md record ratification. The README notes this; the fix is factory-engineer's.
- The spec path for the final report, `reports/final-report.md`, falls under `reports/**`, which docs/agents.md section 3 lists as unowned. This is an ownership gap.
- The spec README items not yet satisfiable are listed as not yet in the README: student identity, Terraform/deploy/smoke/cleanup commands, experiment reproduction, video and report links, and a bounded data-run command (no repo launcher for JobMain).

MANUAL ACTION REQUIRED:
- Human: add the student/team identity (spec line 2981).
- Human: decide whether to commit README.md together with the untracked evidence files, so its links resolve in a clone.
- Human: decide the owner for `reports/final-report.md`.
- Replay the in-session steps 4-10 and the bounded exercise B1-C in Phase 17.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (the four hook blocks above are reported as evidence; none stopped the work)
NEXT GATE: code-reviewer read-only review of README.md (claims against sources); the human decides on the commit. Phase 17 replays the README commands, and documentation-engineer then finalizes this file.
