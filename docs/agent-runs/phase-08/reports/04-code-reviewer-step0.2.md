# Phase 8 report 04: code-reviewer, step 0.2 fresh re-review

Transcribed and condensed by the orchestrator, 2026-11-10. Reviewer ran no commands (read-only).

VERDICT: **REJECT.** Approvable with findings once R1 is fixed with probes and R3 is resolved.

Prior findings F1-F7: all closed (F8 was human decision 12).

## Findings
- **R1 HIGH (blocking, floor-invariant regression).** The new ANSI-C unwrap (staged guard line 254) drops the `$` before the redirect and cp/install checks (lines 281-283, 307-309), so an escaped target such as `$'\056claude'/settings.json` (decoded by the shell to `.claude/...`) is no longer failed closed. The installed hook blocks it (installed line 210). The same applies to cp/install destinations and D9 (`$'\163cripts'`), and to `\xHH` escapes. No probe covers escaped ANSI-C targets. Fix: fail closed on any target containing a backslash after the unwrap (or keep the `$` check on the pre-unwrap token); add block probes for `\NNN`, `\xHH`, `\u` in redirect, cp, install, tee targets under D8 and D9.
- **R2 LOW.** Section 14 known limits omit `~user/...`, zsh named directories (`hash -d`), and zsh `=cmd` expansion. All pre-existing.
- **R3 LOW.** The patch omits `.claude/hooks/format-scala.sh`, which prompt.md step 0(a) requires in the diff; its "verified" claim is unreviewed here.
- **R4 INFO.** `/dev/null` and fd-dup redirects no longer count as write evidence for the cd/ambiguity rules; opens no new class.
- **R5 INFO.** H1 lets a data file contain denied command text that is executed later; same as the Write tool today. Optionally record.
- **R6 INFO.** S1-b residual: a bare file literally named `sys.env.<member>` or `process.env.<UPPER>` is exempt. No real secret path exposed.
- **R7 INFO.** Section 16.1 adds "That owner is normally test-engineer"; human confirms at ratification.

Checks: V1 gone; SECRET_RE identical to installed; H1 with the control-character gate: no executing shape found (not proven); SubagentStop has no exit-0 path; section 16 and CLAUDE.md match STATE.md apart from R7.

## Orchestrator's attempt to confirm R1
The orchestrator tried to feed the R1 input (as a JSON payload file) to the installed and staged hooks. The live guard BLOCKED the command, verbatim: "BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer". Not rerun. R1 rests on the reviewer's reading.
