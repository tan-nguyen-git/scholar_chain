# Phase 11 evidence index

Assembled by the orchestrator on 2026-11-11 (Phase 11, human decision 1: an index file, no renames) by the script `target/phase11-logs/build-evidence-index.sh`. The "present or ABSENT" column is the result of a file-existence test run by that script on 2026-11-11; it says nothing about the content. This index maps the file names the specification asks for (spec lines 2788-2806) to the files this project actually recorded. No file was renamed and no existing record was edited. The in-repo contract is `docs/agent-runs/README.md`; the audit of what exists is `docs/agent-runs/evidence-audit.md`.

| Spec name | Real file or files in this directory | Present or ABSENT |
|---|---|---|
| `prompt.md` | `prompt.md` (the work order) | present |
| `agent-report.md` | `reports/` (the verbatim subagent reports 01 to 21, numbered in arrival order) and `briefs/` (the exact instruction given to each subagent) | present |
| `review-report.md` | `review-findings.md`; the reviewer reports `reports/03-...` to `reports/08-...` (first review passes F, E, C, D, B, A) and `reports/16-...`, `reports/17-...` (repair review G1, G2) | present |
| `test-report.md` | `reports/01-...` (coverage matrix), `reports/02-...`, `reports/15-...`, `reports/18-...`, `reports/20-...` (test-engineer reports), `command-output.md`, and `docs/adversarial-testing.md` (the coverage and test report) | present |
| `human-gate.md` | `human-decision.md` (human-owned; `STATE.md` records every decision verbatim) | present |
| `repair-NN.md` | `repairs.md` (sections R1 to R8, one per repair) | present |
| `commit.txt` | `commit.md` (written only after the human approves and commits) | ABSENT |
| (project record) `STATE.md` | the orchestrator's step ledger (Phases 7 to 11 only) | present |

## Files in this directory (`ls`, 2026-11-11)

```text
STATE.md
briefs
command-output.md
evidence-index.md
human-decision.md
prompt.md
repairs.md
reports
review-findings.md
```
