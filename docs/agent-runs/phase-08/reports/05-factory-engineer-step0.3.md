# Phase 8 report 05: factory-engineer, step 0.3 re-stage

Transcribed and condensed by the orchestrator, 2026-11-10. Items marked (orchestrator) were re-checked by the orchestrator.

STATUS: COMPLETE. Files placed by the orchestrator under `staged/` (`phase-08-step0.3.patch`; `step0.3/staged`, `step0.3/probes`, `step0.3/out`).

## Patch
- `staged/phase-08-step0.3.patch`, 686 lines, sha256 `350d3ad933d77a39f8c03407dd0d7f90d5ee7e3015197c64adc6d16c9ed43be6` (orchestrator: hash matches).
- Five files: guard-dangerous.sh (0.2 + R1 fix), docs/agents.md (0.2 + R1, R2, R4, R5, R6 notes), CLAUDE.md and verify-tests-ran.sh (unchanged since 0.2), format-scala.sh (R3: the working-tree diff against HEAD, content unchanged).
- Live tree: `git apply --check --exclude=.claude/hooks/format-scala.sh` OK, and the reverse check shows the format-scala.sh hunk is already present (orchestrator: both observed).
- How to apply: **(a)** `git apply --exclude=.claude/hooks/format-scala.sh docs/agent-runs/phase-08/staged/phase-08-step0.3.patch`, then commit all five files together. (b) is a human-only restore-then-apply from clean HEAD.

## R1 fix
`$'` and `$"` become a quote plus a marker instead of losing the `$`. A redirect target, last cp/install argument, or tee argument with a backslash or the marker is unparsable and fails closed. An escaped token in a segment makes mv, rm, chmod, touch, sed -i, perl -i, cp -t fail closed; with a constitutional path, or with two escapes, the segment blocks.
- R1 reproduced: every escaped-target case is allowed by step 0.2 and blocked by step 0.3. The fix also closes pre-existing installed gaps (escaped tee, mv, sed -i, cd, cp -t; `\CLAUDE.md`; `\cp`; backslash-newline).
- New false positives, all fail closed and disclosed in section 14 (for example, any backslash in a write target; `grep $'\t' CLAUDE.md`).
- Residuals not closed, all also allowed by the installed hook: verb from a variable, escaped verb with a variable destination, `~user`, zsh `hash -d`, zsh `=cmd`.

## Probe totals (step 0.3 hook)
guard 142/0, step0.2 cases 62/0, ANSI 5/0, gaps 4/0 + 4/0, big 3/0, R1 59/0, R1-D9-as-factory 14/0, R2 gaps 6/0. No verdict changed between 0.2 and 0.3 across the 224 earlier cases. Stop: staged 17/0, installed 16/1.
(orchestrator: the nine TOTAL lines above appear in `step0.3/out/guard-probes-step0.3.out`. The orchestrator read the saved output; it did not rerun the probes.)

## Hook blocks during the run (verbatim rules)
D9 once (`$SP` destinations on the setup copy; then copied with literal paths, disclosed for human judgement); S1 twice (audit commands with a deny-list grep and jq `.key`; dropped, not retried).

## For the human
- R7: confirm or strike "That owner is normally test-engineer" in section 16.1.
- Judge the setup-copy workaround.
- Rerun the probe sets against the installed hooks after the restart.
