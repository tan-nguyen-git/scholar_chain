# Phase 8 report 07: code-reviewer, step 0.4 review

Transcribed and condensed by the orchestrator, 2026-11-10. Reviewer ran no commands (read-only); hunk identity confirmed by reading both patches line by line, not by hash.

VERDICT: **APPROVE WITH FINDINGS.**

## Checks
1. guard-dangerous.sh, verify-tests-ran.sh, CLAUDE.md and format-scala.sh hunks identical to 0.3: PASS by reading.
2. F1-F4 recorded accurately against the staged 0.3 code; formatter wording matches the evidence: PASS with findings below.
3. Nothing else in docs/agents.md changed beyond decision 14; decision 15 (R7 sentence) holds: PASS.

## Findings
1. **MEDIUM.** Section 14 (0.4 patch line 515) says every Bash write to `scripts/` "in a form the hook parses is blocked" and names only F1-F4 and `>&word` as unblocked. Other listed known limits (`~+`, unresolved `$D` mv operand, verb from a variable, cd into an ancestor, `~user`, named dirs, `=cmd`) are also unblocked. Fix: "The forms in F1 to F4, `>&word`, and the other known limits listed above are not blocked."
2. LOW. F3 should say "`cp` or `install` destination"; the `$NAME` operand lists should include `perl -i`.
3. LOW. Section 13's "pre-existing and also allowed by the installed hook" should note "read from code, not probed".
4. LOW. The formatter "Observed" line presents the command string, which comes from the hook's code, as observed.
5. INFO. No floor invariant weakened relative to 0.3; no ownership violation; no behaviour change, so no new tests.

The sha256 `ef78c5b0…` was observed by the human, not the reviewer.
NEXT GATE: human ratification of 0.4 (or a docs-only 0.5 for finding 1), then a session restart; the scheduled follow-up diff closes F1-F4 and `>&word`.
