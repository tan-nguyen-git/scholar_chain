# Brief 09: domain-engineer, repair D1 / D-1 / E1 (step d, core)

Phase 11, step d (repair round 1), owner modules/core. Given by the orchestrator on 2026-11-11 after the human's decision 13 (repair all MAJOR and MEDIUM findings). Source findings: `reports/06-code-reviewer-pass-D.md` (D-1), `reports/04-code-reviewer-pass-E.md` (E1), `reports/02-test-engineer-gap-tests.md` (D1).

---

Use the domain-engineer agent. You own `modules/core/**` only. Read `docs/agents.md` section 16, `docs/agent-runs/phase-11/STATE.md`, and the three reports above (your finding sections only).

## Finding to repair (verified by the orchestrator at these lines)
A malformed or duplicate configuration value is repeated in the error message, so a secret in a configuration value (for example user information in an endpoint) reaches the operator's stderr through `services/Main.scala`. Echo sites, as the reviewers found them:
- `modules/core/src/main/scala/scholarchain/core/validation/Validation.scala:155`: `s"is not a valid $what: '$value'"` (shared `Rules.matches`). The same file's `Rules.id` (~:225), `anyId` (~:245) and `utcInstant` (~:178) also echo values.
- `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala` :567-568 (`distinctValues` prints every `key=value`), :590 (`got ${c.neptune.port}`), :449 (`cannot load $pathString: ${e.getMessage}`) and :464 (`wrong type: ${e.getMessage}`).

Required behaviour: a configuration error names the KEY (path) and the expected shape or rule, and never contains the rejected value. For :449 and :464 do not forward the library message (it may quote file text); use a fixed phrase with the key or file label only, and keep nothing that could carry a secret. Decide, and say in your report, whether you fix the shared `Rules.*` messages (affects every record validator and possibly golden or contract expectations) or redact at the config layer only. Prefer the narrowest change that makes every configuration echo site value-free; if you change a shared rule, find every test in core that matches on the old text (search for the old message fragments) and report each.

Do NOT change: the config schema, key names, schema versions, goldens, or what is validated (only the message text). Out of scope: D-6, D-7 and C6 (recorded as limits), D3 (storage-engineer), D2 pass-through in services.

## Tests
You may add or adjust feature tests inside `modules/core/src/test` for the behaviour you change (module tests belong to you). You must NOT edit `tests/**` (test-engineer will rerun the expectations there: `ConfigOmissionAdversarialSpec` lines :58, :73, :138 are the tests that currently fail for D1/D2 and must pass after your fix without being changed; do not read that file to tailor your message to it, derive the rule from the finding). Add core tests that cover: each echo site above (including the duplicate-table case and the out-of-range port case), with a marker value that must not appear in the message.

## Rules
- Edit with the Edit and Write tools only. No sed, python or perl source rewrites. Never write `rm` in any command. Do not use the words ".env", ".key" or "credentials" in a command or grep (say "token"). Literal absolute paths only; no `$VAR` write targets.
- Format: after editing, run `sbt core/scalafmtCheck` and `core/Test/scalafmtCheck`; format files with `core/scalafmtOnly <absolute path>` (never the root-scoped task). No "isn't formatted properly" line may remain.
- **One sbt JVM at a time.** Before starting sbt: `ps -axo pid,command | grep "[j]ava.*sbt"` (none is running now). Long runs: launch script written with the Write tool under `/Users/roserobot456/Projects/scholar_chain/target/phase11-logs/`, run under `nohup`, log to a literal absolute path `/Users/roserobot456/Projects/scholar_chain/target/phase11-logs/core-repair.log` with a final `EXIT=<code>` line, poll with an until-loop (a foreground `sleep` is refused). Do not log to a scratchpad. Run ONLY `sbt core/test` (and the format checks). Do NOT run the root `sbt check`, and do not write `.claude/.last-test-run`.
- A hook block is evidence: report it verbatim, do not rephrase or route around it. SubagentStop is strict (rule 16.6): you changed Scala and ran only `core/test`, so the stale-marker block is expected; record its exact text and your `core/test` result; do not clear it by running the full check.
- Record only commands you ran and what you observed. Say what you did NOT verify. You did not write the tests that prove your repair in `tests/`; say so.
- Send ONE final structured report at the very end (STATUS, OWNER, WORK ORDER, FILES CREATED, FILES MODIFIED, COMMANDS RUN, TEST RESULTS with exact counts, VALIDATION RESULTS, ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED, BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, NEXT GATE), plus: the list of every message changed (old fragment, new text), every existing test whose expectation you had to change and why, and any golden or contract that changed (there should be none).
