# Agent run records

This directory holds the evidence for each project phase. It is the only memory that crosses sessions, together with the committed repository.

Ownership: see `docs/agents.md` section 9. factory-engineer seeded this README in Phase 1. From Phase 2 onward it is owned by documentation-engineer, after the Phase 2 constitutional diff is ratified. Human ratification records under this directory are human-owned at all times.

## What is stored, and what is not

Stored:

- The phase work order, verbatim, as the human wrote it.
- Each agent's final report, using the report contract below, verbatim.
- Deterministic command output, pasted verbatim, with the exact command line above it.
- Review findings from `code-reviewer`.
- Human gate decisions and the ratification statement.
- Repair records for every BLOCKED-ON item, with the owner and the fix.
- The commit hash that the human records after acceptance.

Not stored:

- Hidden model reasoning. Chain-of-thought, scratch reasoning, and internal deliberation are never written here, in reports, or in any constitutional file. Reports state observable actions, outputs, assumptions, and risks.
- Secret values, credentials, tokens, or the contents of `.env` files.
- Any run-specific state written into `CLAUDE.md`, `docs/agents.md`, or `.claude/**`. Run state stays in this directory.

## Directory layout for one phase

```text
docs/agent-runs/phase-NN-<short-slug>/
  work-order.md          the work order exactly as given by the human
  reports/               one file per agent invocation, named <agent>-<sequence>.md
  command-output.md      exact commands and their observed output
  review-findings.md     code-reviewer findings, or "none" with the scope reviewed
  repairs.md             BLOCKED-ON items, owner, repair, and rerun result
  human-decision.md      human gate decisions and ratification statement (human-owned)
  commit.md              commit hash recorded by the human after acceptance (human-owned)
```

The orchestrator assembles `reports/`, `command-output.md`, `review-findings.md`, and `repairs.md` from agent output. No agent rewrites a human decision.

## Agent report contract

Every agent ends with exactly these fields, in this order:

```text
STATUS: COMPLETE | BLOCKED-ON | FAILED
OWNER:
WORK ORDER:
FILES CREATED:
FILES MODIFIED:
COMMANDS RUN:
TEST RESULTS:
VALIDATION RESULTS:
ASSUMPTIONS:
RISKS:
MANUAL ACTION REQUIRED:
BLOCKED-ON OWNER:
BLOCKED-ON EVIDENCE:
NEXT GATE:
```

An agent never reports a command as successful unless it observed the successful output. A reported command must appear in `COMMANDS RUN` with the output that supports the claim.

## Phase header

Each `command-output.md` and the phase summary begin with:

```text
PHASE:
WORK ORDER FILE:
ORCHESTRATOR SESSION START (date):
AGENTS INVOKED (in order):
GATES AND RESULTS:
HUMAN RATIFICATION STATEMENT:
COMMIT HASH (human-recorded):
```

## Evidence rules

- Quote command output exactly. Do not summarize it.
- Keep each run's details here, not in constitutional files.
- A phase is accepted only when the human has reviewed the constitutional diff, every gate in the spec phase is recorded as passed, and the human has written the decision file.
