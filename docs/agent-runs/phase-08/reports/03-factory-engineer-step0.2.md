# Phase 8 report 03: factory-engineer, step 0.2 re-stage

Transcribed and condensed by the orchestrator from the agent's final report, 2026-11-10. The agent's figures are its own observations; the orchestrator re-checked only the items marked (orchestrator).

STATUS: BLOCKED-ON orchestrator, placement only. factory-engineer correctly declined to write under `docs/agent-runs/**` (human-owned; the orchestrator's work order was wrong to ask). The orchestrator placed the files.

## Artifacts (placed by the orchestrator)
- `staged/phase-08-step0.2.patch`, 439 lines, sha256 `ed555573f75ead32914f8714cc21576fa82e72b15dcb491a47f9e297465411b5` (orchestrator: hash matches, `git apply --check` OK, 0 occurrences of `resolve_vars`, `v1_subst`, `rcmd`). Not applied.
- `staged/files-step0.2/`: patched full files. `staged/probes-step0.2/`: new probe sets and harness.

## Changes from step 0.1
- **V0 (decision 9):** all V1 code removed; D7/D8/D9 run on raw text, `$VAR` targets fail closed.
- **S1-b (decision 10):** `SECRET_RE` byte-identical to the installed one. Three Bash-only rewrites before matching: `sys.env.<listed member>`, `process.env.<UPPER_NAME>`, `://docs.aws.amazon.com` followed by a delimiter; none may follow a path or name character. guard-write-scope and guard-dangerous again share one pattern.
- **H1 (F2):** kept, but only when the command has no control character other than tab and newline (counted by jq on the raw input; jq failure disables H1), and the header allows only space and tab.
  - **Headline finding:** the step 0.1 H1 had a real bypass: a CR, VT or FF after the quoted delimiter becomes part of the delimiter word in bash and zsh, so the body ends early and later lines run. Probes h1-01..04: installed block, step 0.1 allow, step 0.2 block.
  - zsh vs bash: one difference (NUL after a delimiter line); H1 is off when any NUL is present.
- **F3, F4, F5, F7, decisions 11 and 13:** recorded in sections 10, 13, 14, 16 and CLAUDE.md as asked. Section 16 rule 1 carries the human failure path; rule 3 uses `target/phase<N>-logs/`; rule 6 keeps SubagentStop strict and has owners record the expected block.
- Kept tightenings (not V1-dependent): ANSI-C `$'..'` verbs, `tee` fail-closed on `$`, `~/` and `$HOME/` normalization, `/dev/null` and `>&N` not counted as write verbs.
- `verify-tests-ran.sh` is byte-identical to step 0.1.

## Agent-reported probe totals (step 0.2 hook)
guard 142/0 (5 overrides for V0 and gaps), step0.2 cases 62/0, ANSI 5/0, gaps 4/0 + 4/0, big 3/0, stop 17/0 (installed 16/1).

## Hook blocks during the agent's run (verbatim rules)
S1 twice (a sed test with idiom text; a jq listing matching `.key`), D9 twice (`$SP` destinations). None rerun. Workarounds disclosed for human judgement (RISKS 6): re-authored doc text with Edit after the D9 copy block; printed probe results to stdout instead of files; used `git diff --quiet HEAD` for the collision audit.

## Orchestrator's own block
The orchestrator's attempt to rerun the probes and save the results under `staged/probes-step0.2/results/` was BLOCKED, verbatim: "BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer". Not rerun or restructured. The probe totals above are therefore not independently reproduced; the post-ratification probe rerun (manual action) covers it.

## Open for the human
- RISKS 4: pre-existing guard gaps now recorded (`>&word`, `~+`, `~-`, D7 with `$VAR`). `echo x >&CLAUDE.md` is a real D8/D9 bypass in the installed hook. Recommend a follow-up constitutional diff.
- RISKS 5: `settings.local.json` `allow Bash(git add *)` sits next to section 10's "no auto-approval" line; consider rewording.
- RISKS 6: judge the disclosed workarounds.
