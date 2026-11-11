# Phase 8 report 02: code-reviewer, step 0.1 pre-ratification review

Transcribed by the orchestrator from the agent's final report, 2026-11-10. Reviewer ran no commands (read-only).

VERDICT: **REJECT as staged.** Approvable after re-staging with V0 instead of V1, F3 and F5 fixed, F2's zsh heredoc probe recorded, and preferably S1-b. A fresh reviewer must review the re-staged patch.

Scope limit (reviewer's words, summarized): a safety classifier stopped the review partway; the adversarial analysis of H1 and V1 is incomplete. F1 and F2 report "no proof of safety", not a demonstrated bypass. Treat both as not cleared.

## Findings
- **F1 HIGH (blocking unless V0).** V1 variable resolution is not shown safe. It replaces the fail-closed `$VAR` default for D8/D9 with a deny-list parser (patch lines 80-134); zsh untested; D8/D9 run only on the resolved text (lines 280, 291), losing today's raw-text check, unlike D7 (line 138). Fix: adopt V0; if V1 is kept, also evaluate D8/D9 on raw `$cmd`.
- **F2 MEDIUM.** H1 inert-heredoc rule plausible but analysis incomplete; termination probed only under /bin/bash 3.2, not zsh. Fix: probe under zsh, record in section 14.
- **F3 MEDIUM.** Section 16.1 and CLAUDE.md say "exactly one full sbt check" and omit the human's failure path (STATE.md: fix, review, one rerun, then ask). Fix: add the failure path.
- **F4 LOW.** Section 16.3 log dir `target/phase-logs/` vs Phase 8 `target/phase8-logs/`. Pick one convention, e.g. `target/phase<N>-logs/`.
- **F5 LOW.** Docs line 409 claims the narrowings let nothing through; unproven. Reword to "every probe still blocks; not proven complete".
- **F6 LOW.** S1 `.aws` left-anchor narrows beyond the disclosed case (`<word>.aws/`). Disclose, or choose S1-b.
- **F7 LOW (design note).** Stop exemption: no path to exit 0 for SubagentStop or for a main stop with no in-project sbt found. Residual: it applies to any in-project sbt JVM, including one the orchestrator started. Field names UNVERIFIED. Record in section 14.
- **F8 INFO.** Author's literal-path steps after the D9 block count as a different path to the blocked result under proposed rule 16.4. Human decides.

Ownership: all touched files are factory-engineer's. No violation.
Recommendations: **V0 over V1; S1-b over S1.**
Harness note: the author's report matched an instruction-shaped pattern ("settings-json"); the reviewer followed no directives from it.
NEXT GATE: factory-engineer re-stages, fresh code-reviewer re-reviews, then human ratification and restart.
