# Brief 06: infra-engineer, step a3b (Phase 13): smoke-test.sh researcher name and stale text

Work order: `docs/agent-runs/phase-13/prompt.md`, state: `docs/agent-runs/phase-13/STATE.md`, your earlier report `reports/03-infra-engineer-a3-scripts.md`, and `reports/05-service-engineer-a1b-researcher-name.md` (read it: name, question, request-shape comparison, two mismatches).

## Task (small, `scripts/smoke-test.sh` only unless a doc comment elsewhere in `scripts/**` repeats the same stale claim)
1. Header line 55 cites `BindAndStartSpec.scala` line 345 for the question template; it is now line 318. Prefer a pointer that does not go stale (name the `SMOKE-NAME` log line and the test name instead of a line number).
2. Header lines 59-63 say the answering names are in no log. They are in `target/phase13-logs/a1b-services-test.log` (the `SMOKE-NAME` and `SMOKE-CANDIDATE` lines, produced by the BindAndStartSpec real-export test, which cancels when the git-ignored Phase 8 export is absent). Update the text; state that the name depends on that export and that a different export can change it (the test prints the new first-answering name).
3. `--researcher-name` is required in local mode (lines ~412-413). Make `Mustafa Bilgic 0001` the documented DEFAULT (still overridable), validated as before. Explain in the header that a name that is not ANSWERED is a failed check, and that candidate 5 (`Yasmine N. El-Glaly`) gives REJECTED_PLAN, so it must not be used.
4. Keep every refusal, exit code and step marker semantics unchanged. Do not touch other scripts unless they repeat the same stale claim.

## Rules (copy of prompt.md section 7)
- You own `scripts/**`. Decline anything else and name the owner.
- Allowed: Edit and Write tools, `bash -n`, `shellcheck`, reading files. **Do NOT run** `smoke-test.sh` or any other script, sbt, Docker, Terraform or any AWS command.
- Keep prose that mentions secret-file words, Terraform apply or destroy words, or constitutional file names out of Bash commands. Use literal absolute paths.
- A hook block is evidence: do not rephrase, restructure or use another tool to reach the blocked result; return `STATUS: BLOCKED-ON` with the exact text.
- Separate observed from assumed; claims with file and line. One handback at the end using the infra-engineer contract. Nothing here authorises runs, cloud calls or registering scripts.
