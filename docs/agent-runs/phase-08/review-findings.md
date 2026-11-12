# Phase 8 review findings

Assembled by the orchestrator on 2026-11-11 from files that already exist (the agent reports in `reports/`, the logs under `target/phase8-logs/`, `STATE.md`, `commit.md`). Excerpts are verbatim; nothing is summarised or reconstructed beyond what is said. This phase did not write a `review-findings.md` at the time; the findings are in the reviewer reports listed below.

The reviewers (code-reviewer) have no write tools and ran no command; their findings are by reading (see each report for what it could not verify).

| report | verdict line(s) |
|---|---|
| [02-code-reviewer-step0.md](reports/02-code-reviewer-step0.md) | VERDICT: **REJECT as staged.** Approvable after re-staging with V0 instead of V1, F3 and F5 fixed, F2's zsh heredoc probe recorded, and preferably S1-b. A fresh reviewer must review the re-staged patc |
| [04-code-reviewer-step0.2.md](reports/04-code-reviewer-step0.2.md) | VERDICT: **REJECT.** Approvable with findings once R1 is fixed with probes and R3 is resolved. |
| [06-code-reviewer-step0.3.md](reports/06-code-reviewer-step0.3.md) | VERDICT: **REJECT** on the work order's check (1) as stated. R1 (the 0.2 regression) is closed. **No finding is a weakening relative to the installed hook**; all are pre-existing gaps, and the patch i |
| [07-code-reviewer-step0.4.md](reports/07-code-reviewer-step0.4.md) | VERDICT: **APPROVE WITH FINDINGS.** |

## 02-code-reviewer-step0.md

Findings section, verbatim (lines 9-23 of the report):

> ## Findings
> - **F1 HIGH (blocking unless V0).** V1 variable resolution is not shown safe. It replaces the fail-closed `$VAR` default for D8/D9 with a deny-list parser (patch lines 80-134); zsh untested; D8/D9 run only on the resolved text (lines 280, 291), losing today's raw-text check, unlike D7 (line 138). Fix: adopt V0; if V1 is kept, also evaluate D8/D9 on raw `$cmd`.
> - **F2 MEDIUM.** H1 inert-heredoc rule plausible but analysis incomplete; termination probed only under /bin/bash 3.2, not zsh. Fix: probe under zsh, record in section 14.
> - **F3 MEDIUM.** Section 16.1 and CLAUDE.md say "exactly one full sbt check" and omit the human's failure path (STATE.md: fix, review, one rerun, then ask). Fix: add the failure path.
> - **F4 LOW.** Section 16.3 log dir `target/phase-logs/` vs Phase 8 `target/phase8-logs/`. Pick one convention, e.g. `target/phase<N>-logs/`.
> - **F5 LOW.** Docs line 409 claims the narrowings let nothing through; unproven. Reword to "every probe still blocks; not proven complete".
> - **F6 LOW.** S1 `.aws` left-anchor narrows beyond the disclosed case (`<word>.aws/`). Disclose, or choose S1-b.
> - **F7 LOW (design note).** Stop exemption: no path to exit 0 for SubagentStop or for a main stop with no in-project sbt found. Residual: it applies to any in-project sbt JVM, including one the orchestrator started. Field names UNVERIFIED. Record in section 14.
> - **F8 INFO.** Author's literal-path steps after the D9 block count as a different path to the blocked result under proposed rule 16.4. Human decides.
>
> Ownership: all touched files are factory-engineer's. No violation.
> Recommendations: **V0 over V1; S1-b over S1.**
> Harness note: the author's report matched an instruction-shaped pattern ("settings-json"); the reviewer followed no directives from it.
> NEXT GATE: factory-engineer re-stages, fresh code-reviewer re-reviews, then human ratification and restart.
>

## 04-code-reviewer-step0.2.md

Findings section, verbatim (lines 9-19 of the report):

> ## Findings
> - **R1 HIGH (blocking, floor-invariant regression).** The new ANSI-C unwrap (staged guard line 254) drops the `$` before the redirect and cp/install checks (lines 281-283, 307-309), so an escaped target such as `$'\056claude'/settings.json` (decoded by the shell to `.claude/...`) is no longer failed closed. The installed hook blocks it (installed line 210). The same applies to cp/install destinations and D9 (`$'\163cripts'`), and to `\xHH` escapes. No probe covers escaped ANSI-C targets. Fix: fail closed on any target containing a backslash after the unwrap (or keep the `$` check on the pre-unwrap token); add block probes for `\NNN`, `\xHH`, `\u` in redirect, cp, install, tee targets under D8 and D9.
> - **R2 LOW.** Section 14 known limits omit `~user/...`, zsh named directories (`hash -d`), and zsh `=cmd` expansion. All pre-existing.
> - **R3 LOW.** The patch omits `.claude/hooks/format-scala.sh`, which prompt.md step 0(a) requires in the diff; its "verified" claim is unreviewed here.
> - **R4 INFO.** `/dev/null` and fd-dup redirects no longer count as write evidence for the cd/ambiguity rules; opens no new class.
> - **R5 INFO.** H1 lets a data file contain denied command text that is executed later; same as the Write tool today. Optionally record.
> - **R6 INFO.** S1-b residual: a bare file literally named `sys.env.<member>` or `process.env.<UPPER>` is exempt. No real secret path exposed.
> - **R7 INFO.** Section 16.1 adds "That owner is normally test-engineer"; human confirms at ratification.
>
> Checks: V1 gone; SECRET_RE identical to installed; H1 with the control-character gate: no executing shape found (not proven); SubagentStop has no exit-0 path; section 16 and CLAUDE.md match STATE.md apart from R7.
>

## 06-code-reviewer-step0.3.md

Findings section, verbatim (lines 7-17 of the report):

> ## Findings
> - **F1 HIGH, pre-existing.** A backslash-newline before the operand of mv, rm, chmod, touch, sed -i, perl -i, a cd target or the test marker passes D7/D8/D9, because `norm` is split on newlines before continuations are joined (staged line 288; D7 line 165). Section 13's unqualified "escaped write targets fail closed" is inaccurate. Fix: join continuations before D7 and the split, add probes; or record and narrow the wording.
> - **F2 HIGH, pre-existing, unrecorded.** Redirect forms not parsed as redirects: (a) glued `word>target` (line 280 anchor), including a glued escaped target; (b) zsh `>!`, `>>!`; (c) `<>`. No probe, not in section 14, and settings.json has no second-layer Bash deny for constitutional paths. Fix: parse in-token redirects, or record.
> - **F3 MEDIUM, pre-existing, unrecorded.** Glob/brace expansion in a target (`CLAUD?.md`) and a space-split command substitution in a cp destination. Fix: fail closed on glob chars and `$(`/backtick with a write verb, or record.
> - **F4 MEDIUM, pre-existing.** D7 runs only on raw text, so factory-engineer (exempt from D8) could write the marker with a quote-split name. Fix: also run D7 on normalized text, or record.
> - **F5 LOW.** Section 14's "Verified" formatter claim is broader than the evidence (only the `.scala` path was observed). Narrow it.
> - **F6 INFO.** No other floor invariant weakened. The test-stop main-session exemption is a narrowing the human should ratify knowingly. SubagentStop has no exit-0 path.
> - **F7 INFO.** Patch at least as strict as installed outside the reviewed narrowings.
> - **F8 INFO.** R2-R6 recorded; R7 left for the human.
> - **F9 INFO.** The setup-copy workaround is for human judgement.
>

## 07-code-reviewer-step0.4.md

Findings section, verbatim (lines 12-21 of the report):

> ## Findings
> 1. **MEDIUM.** Section 14 (0.4 patch line 515) says every Bash write to `scripts/` "in a form the hook parses is blocked" and names only F1-F4 and `>&word` as unblocked. Other listed known limits (`~+`, unresolved `$D` mv operand, verb from a variable, cd into an ancestor, `~user`, named dirs, `=cmd`) are also unblocked. Fix: "The forms in F1 to F4, `>&word`, and the other known limits listed above are not blocked."
> 2. LOW. F3 should say "`cp` or `install` destination"; the `$NAME` operand lists should include `perl -i`.
> 3. LOW. Section 13's "pre-existing and also allowed by the installed hook" should note "read from code, not probed".
> 4. LOW. The formatter "Observed" line presents the command string, which comes from the hook's code, as observed.
> 5. INFO. No floor invariant weakened relative to 0.3; no ownership violation; no behaviour change, so no new tests.
>
> The sha256 `ef78c5b0…` was observed by the human, not the reviewer.
> NEXT GATE: human ratification of 0.4 (or a docs-only 0.5 for finding 1), then a session restart; the scheduled follow-up diff closes F1-F4 and `>&word`.
>
