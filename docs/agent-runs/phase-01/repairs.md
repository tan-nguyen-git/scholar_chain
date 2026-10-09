# Phase 1 repair records

## Repair 1: shared-memory defects found in human review, part 1

Date: 2026-10-09. Raised by the orchestrator while walking the human through `CLAUDE.md` and `docs/agents.md`. Routed to factory-engineer (owner of both files). Fixed in `docs/agents.md` only. Nothing committed at the time of the repair.

The human architect accepted two design choices in `CLAUDE.md` as written and left them unchanged: `services` may depend on `core`, `storage` and `rag`; `rag` reaches storage only through ports defined in `core`.

| # | Defect | Owner | Repair |
|---|---|---|---|
| 1 | Sections 4, 9 and 15 cited "decision a" and "decision b", labels from a one-run work order | factory-engineer | Rewritten as "The human architect approved this exception..." (4 places). Grep for decision letters across the control-plane files returns no match. |
| 2 | Section 15 item 4 cited spec line 336 (spark-engineer) for rag-engineer | factory-engineer | Corrected to line 338. Other cited lines (331, 337, 345, 347) were checked against the spec and are correct. |
| 3 | Section 15 item 3 cited "Phase 14", flagged by the orchestrator as unchecked | factory-engineer | The orchestrator's flag was a false alarm. Phase 14 exists in the spec (heading at line 1956, pre-start approval at line 1972). The citation was made precise with those line numbers. No claim was removed. |

Verification by the orchestrator after the repair:

```text
spec line 1956: ## Phase 14: apply and deploy through human approval
spec line 1972: - Human approves the documented deployment command and approved Terraform apply path.
grep -niE "decision [a-f]\b|architect's decision" CLAUDE.md docs/agents.md  -> no output, exit 1
validate-agent-files.sh --all -> validate-agent-files: OK (18 agents, 5 hooks, 5 commands), exit 0
shasum .claude/hooks/guard-write-scope.sh -> b5232888cf61730212b7b7639b4a1227eb688b46 (same as factory-engineer's before and after value)
```

The factory-engineer also reports the section 3 ownership table is unchanged (same hash before and after). The orchestrator did not repeat that hash.

Rerun result: the factory-engineer's reruns of JSON parsing, `bash -n`, executable bits, frontmatter, unique names and the four audits all passed, per its report. Probes are not rerun for this repair, since only prose in `docs/agents.md` changed.

Note for the human: a repair after the first draft means `reports/factory-engineer-01.md` still describes the earlier text of `docs/agents.md`. The repair record above is the update.

## Repair 2: hook gaps found in human review, part 2

Date: 2026-10-09. Raised by the orchestrator while walking the human through `.claude/settings.json` and the hooks. The human approved the two recommended fixes and accepted the other findings as they are. Routed to factory-engineer. Nothing committed at the time of the repair.

Accepted by the human without change: the formatter hook still exits 2 when no formatter exists (expected friction on the first Scala or sbt write in Phase 2); Bash writes outside constitutional paths are not ownership-fenced (documented in docs/agents.md section 14); the smaller review points (text-based false positives, no `stop_hook_active` check, reviewer-fence check tied to the name `code-reviewer`, EMR create on the ask list).

| # | Defect | Repair |
|---|---|---|
| 1 | `verify-tests-ran.sh` registered only under `Stop`, which does not cover subagents | Also registered under `SubagentStop`, same timeout. docs/agents.md sections 10, 13 and 14 updated. The event name is marked UNVERIFIED until a fresh-session probe confirms it fires for a subagent. |
| 2 | Guard rule D8 blocked any command that mentioned a constitutional path, including as a copy source | D8 rewritten: `cp` and `install` block only when the destination is constitutional; redirects and `tee` block on a constitutional target; `mv`, `rm`, `chmod`, `touch` and in-place `sed`/`perl` still block on any constitutional argument; ambiguous forms (command substitution, unresolved `$` destination) fail closed. Paths under `~/.claude/` outside the project are not constitutional. |

Side effect to know about: a destination given as an unresolved shell variable (`cp a $DEST`, `> $out`) is now blocked, so harmless commands with variable destinations will be blocked. The factory-engineer reports `ln`, `rsync` and `dd of=` are not individually parsed.

Verification by the orchestrator after the repair:

```text
shasum .claude/hooks/guard-write-scope.sh -> b5232888cf61730212b7b7639b4a1227eb688b46 (same as after repair 1)
settings.json parses; hook events: PreToolUse, PostToolUse, Stop, SubagentStop
bash -n and test -x pass on all five hooks
validate-agent-files.sh --all -> validate-agent-files: OK (18 agents, 5 hooks, 5 commands)
D8 inert-input probes (guard-dangerous.sh, nothing executed):
  exit=0  cp /Users/x/.claude/projects/p/f.txt docs/agent-runs/phase-01/reports/f.md
  exit=2  cp some/file CLAUDE.md                         [D8]
  exit=2  echo hi > docs/agents.md                       [D8]
  exit=2  echo hi | tee .mcp.json                        [D8]
  exit=2  sed -i s/a/b/ .claude/hooks/guard-dangerous.sh [D8]
  exit=0  ls -la
```

The factory-engineer's report lists 12 more cases (a to j and k1 to k12) and the D1, D2, D4 and D6 re-checks, all matching expectations. The orchestrator re-ran only the six above.

After D8 was narrowed, the orchestrator copied `reports/factory-engineer-01.md` into place with a plain `cp`, which the earlier rule had blocked. The `cp` was allowed, as the new rule intends. The new rule did block a later heredoc append to this same file, because the command text mentioned constitutional paths in a write context. That append was redone with the Edit tool.

Not verified: that `SubagentStop` fires for a subagent. Probe it in the fresh session.

## Repair 3: batched fixes from human review, parts 3 and 4

Date: 2026-10-09. Raised by the orchestrator while walking the human through the agent files, `.mcp.json` and the commands. The human approved each fix below. Routed to factory-engineer. Nothing committed at the time of the repair.

Kept unchanged by the human's choice: the rollback command's incident-runbook approval path; code-reviewer law 6 wording; the D8 false positive on `cd` into a constitutional directory combined with a `<` input redirect.

| Fix | Change | Files |
|---|---|---|
| A | New guard rule D9: Bash writes under `scripts/` are blocked for every agent except infra-engineer. Running a script is not blocked. Depends on `agent_type`, like D8. | guard-dangerous.sh, docs/agents.md §10 and §14, deploy-engineer.md |
| B | The seed `factory-engineer.md` report contract aligned to the 14-field contract, with DIFF REPORT and AUDIT RESULTS sections. Frontmatter and other sections unchanged. | factory-engineer.md |
| C | "Module contract tests" (`modules/core`, domain-engineer) and "cross-module contract tests" (`tests/contracts`, test-engineer) defined and used. | CLAUDE.md, docs/agents.md §3 notes, §6 S02 and S12, domain-engineer.md, test-engineer.md |
| D | GitHub MCP server switched to the official image `ghcr.io/github/github-mcp-server` with `GITHUB_READ_ONLY=1`. `READ_OPERATIONS_ONLY` marked verified. All four version pins left as placeholders for the human. | .mcp.json, docs/agents.md §11 and §14 |
| E | Stage owners (hadoop, entity-resolution, spark, storage) may run a local bounded sample of their own stage's code, with no cloud access and no registered script. Every other run stays with deploy-engineer. This widens autonomy and needs ratification. | run-pipeline.md, docs/agents.md §6 S15, four stage agent files |
| F | experiment.md gate 4 reworded: resizing runs only through a registered script; raw resize commands are denied; cluster creation is on the ask list. | experiment.md |

Sources for fix D, checked by the orchestrator on 2026-10-09:
- GitHub server README, https://github.com/github/github-mcp-server: image `ghcr.io/github/github-mcp-server`, token variable `GITHUB_PERSONAL_ACCESS_TOKEN`, Docker read-only mode `-e GITHUB_READ_ONLY=1`.
- PyPI, awslabs.aws-api-mcp-server: `READ_OPERATIONS_ONLY` "When set to "true", restricts execution to read-only operations only."

Verification by the orchestrator after the repair (inert JSON fed to guard-dangerous.sh; nothing executed):

```text
exit=2 agent=deploy-engineer  sed -i s/a/b/ scripts/deploy.sh  [D9-scripts-bash-write]
exit=2 agent=none  cp /tmp/x scripts/deploy.sh  [D9-scripts-bash-write]
exit=0 agent=infra-engineer  sed -i s/a/b/ scripts/deploy.sh
exit=0 agent=deploy-engineer  ./scripts/deploy.sh staging
exit=2 agent=none  cp some/file CLAUDE.md  [D8-constitution-bash-write]
exit=0 agent=none  cp /Users/x/.claude/projects/p/f.txt docs/agent-runs/phase-01/reports/f.md
exit=2 agent=none  git push --force origin main  [D2-force-push]
json ok .claude/settings.json
json ok .mcp.json
validate-agent-files: OK (18 agents, 5 hooks, 5 commands)
b5232888cf61730212b7b7639b4a1227eb688b46  .claude/hooks/guard-write-scope.sh
UNVERIFIED-PIN-REQUIRED count in .mcp.json: 4
```

The factory-engineer reports 63 of 63 D9 and regression cases passing, and 29 of 29 old-versus-new guard comparisons identical. The orchestrator re-ran only the cases above.

Risks reported by the factory-engineer and left open for the human:
1. Hook scripts run from disk, so hook edits take effect in the current session immediately, before ratification.
2. D9 fails closed on `./scripts/x.sh --sha $(...) > file`, and every agent is now blocked from `echo x > $OUT`.
3. If `agent_type` is absent, infra-engineer is also blocked from Bash writes under `scripts/` (its Write and Edit tools still work).
4. Leftover unqualified "contract tests" wording remains in docs/agents.md §5 and S07, storage-engineer.md and build-engineer.md. These are outside fix C's listed scope.
5. One stale sentence in docs/agents.md §11: "Every value that is not a name is a placeholder."
6. The GitHub MCP server now needs Docker.
