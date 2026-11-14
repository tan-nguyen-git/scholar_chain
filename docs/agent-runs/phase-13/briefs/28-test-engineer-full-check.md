# Brief 28: test-engineer, the one full check of Phase 13 (decision 7)

Human decision (dialog, 2026-11-13): "Full check now". Round 3 review (report 27) is APPROVE WITH FINDINGS; minors NEW-1 to NEW-4 are carried as disclosed limits.

## Task
Run the ONE full `scripts/check.sh`, as its header documents (read the header first and follow its stated usage; do not improvise a different method). Decision 7 asks for a clean clone; if the header's method cannot include the uncommitted Phase 13 work in the run, STOP and report `STATUS: BLOCKED-ON` with the exact text, do not commit, stash or push anything.

## Rules
- One sbt JVM at a time (check first: `ps -axo pid,command | grep "[j]ava.*sbt"`). Run under nohup via a launch script you write inside `tests/` or `target/`, log to the literal path `/Users/roserobot456/Projects/scholar_chain/target/phase13-logs/check-full.log`, final line `EXIT=<code>`. Then poll the log.
- A hook block is evidence: report the exact refusal text; never rephrase to get past it.
- No AWS contact, no Terraform apply/destroy, no marker writes by hand (`sbt markTestRun` writes it only inside the check). No edits outside `tests/**`. Do not fix failures: report them with the owner.
- If the check fails, report which gate failed and stop. Do not run it a second time (section 16 rule 1: the owner of the failing artifact fixes, code-reviewer reviews, then one more run, decided by the orchestrator).

## Report (contract plus)
Exact exit code and the RESULT line; every gate's pass/fail; per-project Tests lines (passed, failed, CANCELED count quoted: theme 2 N7); harness gate 9 count; whether the marker `.claude/.last-test-run` was written (stat before and after); observed output separate from assumptions; clean-clone method and its commit/dirty state as observed.
