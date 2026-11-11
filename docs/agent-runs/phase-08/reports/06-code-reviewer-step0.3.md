# Phase 8 report 06: code-reviewer, step 0.3 fresh re-review

Transcribed and condensed by the orchestrator, 2026-11-10. Reviewer ran no commands (read-only). Findings come from reading the staged code; none was executed.

VERDICT: **REJECT** on the work order's check (1) as stated. R1 (the 0.2 regression) is closed. **No finding is a weakening relative to the installed hook**; all are pre-existing gaps, and the patch is at least as strict as the installed hook on every traced path apart from the reviewed H1, S1-b and /dev/null narrowings.

## Findings
- **F1 HIGH, pre-existing.** A backslash-newline before the operand of mv, rm, chmod, touch, sed -i, perl -i, a cd target or the test marker passes D7/D8/D9, because `norm` is split on newlines before continuations are joined (staged line 288; D7 line 165). Section 13's unqualified "escaped write targets fail closed" is inaccurate. Fix: join continuations before D7 and the split, add probes; or record and narrow the wording.
- **F2 HIGH, pre-existing, unrecorded.** Redirect forms not parsed as redirects: (a) glued `word>target` (line 280 anchor), including a glued escaped target; (b) zsh `>!`, `>>!`; (c) `<>`. No probe, not in section 14, and settings.json has no second-layer Bash deny for constitutional paths. Fix: parse in-token redirects, or record.
- **F3 MEDIUM, pre-existing, unrecorded.** Glob/brace expansion in a target (`CLAUD?.md`) and a space-split command substitution in a cp destination. Fix: fail closed on glob chars and `$(`/backtick with a write verb, or record.
- **F4 MEDIUM, pre-existing.** D7 runs only on raw text, so factory-engineer (exempt from D8) could write the marker with a quote-split name. Fix: also run D7 on normalized text, or record.
- **F5 LOW.** Section 14's "Verified" formatter claim is broader than the evidence (only the `.scala` path was observed). Narrow it.
- **F6 INFO.** No other floor invariant weakened. The test-stop main-session exemption is a narrowing the human should ratify knowingly. SubagentStop has no exit-0 path.
- **F7 INFO.** Patch at least as strict as installed outside the reviewed narrowings.
- **F8 INFO.** R2-R6 recorded; R7 left for the human.
- **F9 INFO.** The setup-copy workaround is for human judgement.

## Ways forward (reviewer)
- (a) factory-engineer closes F1, F2, F4 with probes and corrects F5 → expected APPROVE WITH FINDINGS (F3).
- (b) The human ratifies 0.3 with F1-F4 recorded as known limits in section 14, section 13 wording narrowed, F5 corrected — still an agents.md-only re-stage.
