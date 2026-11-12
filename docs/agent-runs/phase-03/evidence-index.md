# Phase 03 evidence index

Assembled by the orchestrator on 2026-11-11 (Phase 11, human decision 1: an index file, no renames) by the script `target/phase11-logs/build-evidence-index.sh`. The "present or ABSENT" column is the result of a file-existence test run by that script on 2026-11-11; it says nothing about the content. This index maps the file names the specification asks for (spec lines 2788-2806) to the files this project actually recorded. No file was renamed and no existing record was edited. The in-repo contract is `docs/agent-runs/README.md`; the audit of what exists is `docs/agent-runs/evidence-audit.md`.

| Spec name | Real file or files in this directory | Present or ABSENT |
|---|---|---|
| `prompt.md` | `prompt.md` (the work order) | present |
| `agent-report.md` | `agent-report.md` (an orchestrator-assembled index of `reports/`), `reports/` | present / present |
| `review-report.md` | `review-report.md` (assembled index), `review-findings.md` | present / present |
| `test-report.md` | `test-report.md` (assembled index), `command-output.md` | present / present |
| `human-gate.md` | `human-gate.md` (assembled summary), `human-decision.md` (human-owned) | present / present |
| `repair-NN.md` | `repair-01.md` (assembled index), `repairs.md` | present / present |
| `commit.txt` | `commit.txt` (assembled from `git show -s`), `commit.md` | present / present |
| (project record) `STATE.md` | the orchestrator's step ledger (Phases 7 to 11 only) | ABSENT |

## Files in this directory (`ls`, 2026-11-11)

```text
agent-report.md
claude-handoff-prompt.md
command-output.md
commit.md
commit.txt
evidence-index.md
human-decision.md
human-gate.md
professor-clarification-work-order.md
prompt.md
repair-01.md
repairs.md
reports
review-findings.md
review-report.md
test-report.md
```
