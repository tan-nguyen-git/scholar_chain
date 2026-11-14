# Brief 30: factory-engineer, DRAFT registry diff (Phase 13 decision 4)

Decision 4: the registry diff is drafted last and ratified by the human in Phase 14. NOTHING is registered now.

## Task
Prepare a constitutional DIFF PROPOSAL only: do NOT edit `docs/agents.md`, `.claude/**`, `CLAUDE.md` or any live constitutional file. Write the proposal as one file: `/Users/roserobot456/Projects/scholar_chain/target/phase13-logs/registry-diff-draft.md` containing (a) the proposed new text for `docs/agents.md` section 8 (approved scripts: `scripts/plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `cleanup.sh`, `run-bounded-pipeline.sh`, `package.sh`, `check.sh`, `run-experiment.sh`, `archive-evidence.sh`; for each: owner, sha256 of the file as you compute it now, modes, which are cloud-contacting, which need human approval; approved environments: still none), (b) the matching change list for any section 3/6/10 row that mentions scripts, (c) what stays unchanged, (d) open risks: the scripts were shellchecked and harness-tested offline only, never run in cloud, hooks D9 and ask-list behavior, `scripts/tests/` and `scripts/lib/` placement, and the guard-write-scope row. Mark every unverified item UNVERIFIED. Compute sha256 with `shasum -a 256` (read-only).

## Rules
No Terraform apply/destroy, no AWS contact, no sbt, no edit outside that one file. A hook block is evidence: report exact text, do not retry in another form. Report contract; state that ratification and a session restart are the human's.
