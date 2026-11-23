# Phase 16, group 6: agentic software factory metrics (v1 of the summary)

Stage S18, experiment-engineer, 2026-11-23. Manifest: `experiments/manifests/phase-16-factory-metrics-v1.yaml` (current sha256 `550a2399d4c6cbd858a62080f59b4b6d27b419a0154e0f9a7389bbd27a86f651`, after a dated deviation note was added on 2026-11-23; the hash the human confirmed earlier, `408b39dd37a77bedb0f9ce83cff3e5c8d48f56655e1c19f1855b72f7c255ae58`, covered the manifest without that note, and the human has not yet renewed the confirmation for the new hash). Production commit recorded: `2f268b0f56ac8793e43b9bd01a19c5d90d0208ef`. No production code was executed; no AWS, no sbt, no network.

The numbers below come from one counting run, `experiments/raw/phase-16-factory-metrics-v3/` (13 files, `SHA256SUMS` inside, directory made read-only). Every row in its CSVs carries its source file path; line numbers are included where the parser has one. `tables.md` in that directory is the generated form of tables T1 to T10 and is the authority if this text and the tables differ.

## 0. Runs kept, and what went wrong

| Run | Directory | Result |
|---|---|---|
| v1 | `experiments/raw/phase-16-factory-metrics-v1/` | Kept, SUPERSEDED. Two parser defects: the finding-ID pattern missed IDs such as `C5-1` and `P8-01` and the heading form `### B-01 | major |` (Phase 12 findings undercounted: 92 versus 143 in v3), and the Phase 7 `08-code-re-review.md` was not recognised as a reviewer report. |
| v2 | `.../phase-16-factory-metrics-v2/` | Kept, SUPERSEDED. Fixed the ID patterns, but my alias fix for `code-re-review` broke `code-review` filenames (Phase 7 report 06 became UNKNOWN). |
| v3 | `.../phase-16-factory-metrics-v3/` | The run used here. Annotation quotes missing from their sources: 0 of 58. |

v1 and v2 were produced by earlier versions of the script, which were overwritten in place. Only v3 is reproducible from the committed script (sha256 `9e2077526cd6f0e1e8b05e8a36f3a91fba448df835aef1ce6c21210f4678a796`; annotations `60e32a143087f726107e9f117cc881f0f0c7aeffb98b3333c3a0ed20b59657af`). The three runs read the same record set, so they differ only by parser fixes. Deviation (also recorded as a dated note in the manifest): v2 and v3 were two parser reruns made after I had inspected the v1 results. That is outside the manifest's stopping rule, which allowed a rerun only for a missing annotation quote. v1 and v2 are not reproducible, so only v3 supports any number here. n = 3 runs, 1 usable. There is no variability to report: the count is deterministic over a fixed record set.

Process notes. (1) The registered `scripts/run-experiment.sh` (sha256 matches the registry) validated the manifest in dry mode: `DRY_RUN_VALIDATED`, exit 0, record under `target/experiment-runs/scholarchain-phase-16-factory-metrics-v1-20261123T183723Z/`. Gates G1, G2, G5 fail by design in dry mode. (2) The collection script is not a registered script. It is an analysis helper under `experiments/**`, like `exp-c-results-analysis.py`. (3) A Bash command that edited the script through a heredoc was refused: `BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer`. The script is not a constitutional file, so this looks like another false positive (the cause is not verified). I did not retry that command, and the cosmetic change it carried was never applied (the per-phase table therefore still has a phase 16 row with no content). Later edits to my own script used the Edit tool in my write scope; the human should judge that against `docs/agents.md` section 16 rule 4.

## 1. Measured facts

Counting rules are in `experiments/analysis/phase-16-factory-metrics.py` and in each heading below. Source corpus: `docs/agent-runs/phase-00` to `phase-15`, `docs/agent-runs/provenance-ledger.md`, `docs/agents.md`, `git log` (78 commits, all authored `tan-nguyen-git`, so authorship cannot tell agent output from human edits; source `git-log.txt`).

### 1.1 Saved agent reports and their STATUS (T1; source `reports.csv`, one row per `phase-NN/reports/*.md` except README and work-order files)

204 reports. STATUS first word, self-reported by the agent: COMPLETE 147, PASS 1, BLOCKED-ON 18, FAILED 3, UNPARSED 35. Of the 35 UNPARSED, 12 are reviewer reports that carry a VERDICT but no STATUS line (Phase 13), and the rest have a non-standard or missing STATUS line. Reconciliation of COMPLETE 147 with a plain `grep -l '^STATUS: COMPLETE'` over `phase-*/reports`, which returns 148 files: the extra file is `phase-01/reports/factory-engineer-01.md`, which holds 18 lines starting `STATUS: COMPLETE`, all of them the template line `STATUS: COMPLETE | BLOCKED-ON | FAILED` (checked: 0 lines are exactly `STATUS: COMPLETE`). Rule in `status_of` in the script: the first line that starts with `STATUS` and contains no `|` is the report's STATUS; template lines with `|` are skipped. That file has no such line, so it is UNPARSED (it is one of the 35), and the 147 stands. The grep count of 148 includes it by prefix match only. No saved report exists for Phase 4 (`phase-04/reports/README.md` says no hand-backs were saved) or Phase 15 (no `reports/` folder). Phases 0 to 2 hold 1, 4 and 7 reports.

| agent | reports | COMPLETE | BLOCKED-ON | FAILED | UNPARSED |
|---|---|---|---|---|---|
| build-engineer | 11 | 11 | 0 | 0 | 0 |
| code-reviewer | 54 | 42 | 0 | 0 | 12 |
| dataset-engineer | 7 | 2 | 5 | 0 | 0 |
| dependency-updater | 4 | 2 | 2 | 0 | 0 |
| deploy-engineer | 10 | 7 | 1 | 2 | 0 |
| documentation-engineer | 14 | 13 | 0 | 0 | 1 |
| domain-engineer | 8 | 5 | 0 | 0 | 3 |
| entity-resolution-engineer | 4 | 2 | 0 | 0 | 2 |
| experiment-engineer | 5 | 3 | 1 | 0 | 1 |
| factory-engineer | 6 | 4 | 1 | 0 | 1 |
| hadoop-engineer | 5 | 2 | 1 | 0 | 2 |
| infra-engineer | 15 | 13 | 2 | 0 | 0 |
| rag-engineer | 8 | 8 | 0 | 0 | 0 |
| service-engineer | 10 | 8 | 2 | 0 | 0 |
| spark-engineer | 7 | 1 | 1 | 0 | 5 |
| storage-engineer | 7 | 7 | 0 | 0 | 0 |
| test-engineer | 23 | 15 (+1 PASS) | 2 | 1 | 4 |
| other (Codex takeover 2, Explore 1, agent not identifiable 3) | 6 | 2 | 0 | 0 | 4 |

Agent assignment: the `OWNER:` line if present, else the file name; 3 reports have no identifiable agent (`phase-00-report.md`, `phase-07/reports/07-review-repairs.md`, `phase-13/reports/32-tfsec-triage-and-review.md`).

### 1.2 First-pass acceptance by agent: what the records support (T2)

UNKNOWN as a true rate. No record states, per agent, whether an output was accepted as first delivered. The only per-agent field is the agent's own STATUS. Two proxies, both over (phase, agent) groups of implementation agents (reviewer, Codex takeover and Explore excluded), 64 groups:

- Proxy A, first report in the group has STATUS COMPLETE or PASS: 39 of 64 (60.9 percent). 13 groups have an UNPARSED first report; excluding them, 39 of 51 (76.5 percent).
- Proxy B, proxy A and no later report from the same agent in the same phase whose file name contains repair, fix, redesign, correction, rework or rereview: 29 of 64 (45.3 percent).

Per agent (groups, proxy A, proxy B, first UNPARSED): build-engineer 5, 5, 4, 0; dataset-engineer 1, 0, 0, 0; dependency-updater 3, 1, 1, 0; deploy-engineer 1, 1, 1, 0; documentation-engineer 6, 5, 3, 1; domain-engineer 6, 4, 3, 2; entity-resolution-engineer 4, 2, 2, 2; experiment-engineer 2, 1, 0, 0; factory-engineer 3, 2, 2, 1; hadoop-engineer 4, 1, 1, 2; infra-engineer 3, 2, 0, 0; rag-engineer 3, 3, 2, 0; service-engineer 4, 2, 1, 0; spark-engineer 3, 1, 1, 1; storage-engineer 4, 4, 3, 0; test-engineer 9, 4, 4, 2; 3 groups of unidentified agents. Group sizes of 1 to 9 make each per-agent figure too small to compare agents.

### 1.3 BLOCKED-ON events

18 saved reports have STATUS BLOCKED-ON, plus 3 with FAILED (T1, T5; sources `reports.csv`). Per agent: dataset-engineer 5, dependency-updater 2, infra-engineer 2, service-engineer 2, test-engineer 2, and one each for deploy, experiment, factory, hadoop, spark. By phase (BLOCKED-ON or FAILED): Phase 1: 1; 2: 1; 3: 9; 7: 1; 8: 1; 9: 1; 10: 3; 13: 1; 14: 3; none in phases 5, 6, 11, 12. Not every BLOCKED-ON is a defect: the Phase 1 service-engineer BLOCKED-ON is a designed ownership probe (`phase-01/reports/service-engineer-02.md`), and the Phase 8 factory-engineer BLOCKED-ON is placement only (`phase-08/reports/03-factory-engineer-step0.2.md`). Phases 4 and 15 saved no reports, so their count is UNKNOWN. A second, non-additive indicator is the `repairs.md` table rows: Phase 1: 5, Phase 3: 6, Phase 14: 10 (Phases 5, 7 to 10 and 15 have no `repairs.md`; other phases use sections, not numbered rows) (T5, `per-phase.csv`).

### 1.4 Reviewer verdicts and findings per phase (T3, T4; sources `reports.csv`, `review-items.csv`, `review-files.csv`)

54 `code-reviewer` reports with a verdict line parsed: APPROVE 10, APPROVE WITH FINDINGS 18, REJECT 11, REQUEST_CHANGES 14, none 1 (the Phase 13 per-item verdict table). REJECT and REQUEST_CHANGES overlap: several Phase 12 reviews write REQUEST_CHANGES as equivalent to REJECT, so the two labels are not distinct outcomes. Combined, 25 reports (11 + 14) did not approve. Phases 0, 4, 5, 6 have no saved reviewer report: their findings were parsed from `review-findings.md` instead (45 of the 448 items; Phase 1 also falls back, its probe report did not parse). The Phase 4 to 6 findings files record reviews by the orchestrator's summary of reviewer output, not the reviewer's own text.

Rule: an item is a line that starts with a finding id and a severity word, a numbered line that starts with a severity word, a table row with id and severity, or a bullet under a severity heading; deduplicated by id inside one file. Severity words are mapped to five tiers (blocker or critical; high or major; medium; low or minor; info). Mixed scales are merged, so "major" in one phase and "high" in another count as one tier. A finding re-reported in a re-review is counted again.

| phase | blocker/critical | high/major | medium | low/minor | info | parsed items | reviewer files with 0 items parsed |
|---|---|---|---|---|---|---|---|
| 00 | 0 | 0 | 0 | 0 | 0 | 0 | 1 (no review took place, per `phase-00/review-findings.md`) |
| 01 | 0 | 0 | 2 | 0 | 1 | 3 | 1 |
| 02 | 0 | 1 | 5 | 7 | 5 | 18 | 0 |
| 03 | 2 | 4 | 0 | 4 | 0 | 10 | 0 |
| 04 | 0 | 0 | 4 | 11 | 0 | 15 | 0 |
| 05 | 0 | 0 | 3 | 4 | 0 | 7 | 0 |
| 06 | 0 | 0 | 2 | 17 | 1 | 20 | 0 |
| 07 | 0 | 0 | 1 | 2 | 9 | 12 | 0 |
| 08 | 0 | 4 | 5 | 10 | 10 | 29 | 0 |
| 09 | 0 | 3 | 4 | 21 | 4 | 32 | 0 |
| 10 | 0 | 0 | 8 | 14 | 0 | 22 | 0 |
| 11 | 0 | 2 | 10 | 39 | 0 | 51 | 1 |
| 12 | 0 | 22 | 0 | 63 | 58 | 143 | 2 |
| 13 | 0 | 12 | 0 | 32 | 29 | 73 | 2 |
| 14 | 0 | 0 | 5 | 4 | 4 | 13 | 0 |
| 15 | not reviewed in a saved report | | | | | UNKNOWN (`phase-15/human-decision.md` says two code-reviewer reviews returned APPROVE WITH FINDINGS, F1 to F10 fixed and all-low findings; no reviewer text is saved) | |
| ALL | 2 | 48 | 49 | 228 | 121 | 448 | 7 |

Parser accuracy was checked by hand against table counts in four places: Phase 2 (18, matches the findings table), Phase 8 (29, matches), Phase 14 (13, matches: 6 plus 7), Phase 10 medium (8, matches). The 7 unparsed reviewer files are re-reviews that list closure status tables, not new severity-rated items (Phase 12 reports 16, 17; Phase 13 reports 27, 31), one Phase 11 pass (C, which says 3 low items and none major), and the Phase 0 and Phase 1 files. Their findings are NOT in the table. The Phase 3 blockers (2) are the ORCID sample rights finding in two reviewer reports (`phase-03/reports/code-reviewer-01.md` line 44 and `phase-03/reports/code-reviewer-03.md` line 38), one finding counted twice.

### 1.5 Repair iterations per phase (T5; source `per-phase.csv`)

No single field counts repair iterations. Indicators, per phase (repair-named implementation reports; highest `repairN` in a report file name; saved reviewer reports): 7: 2, -, 2; 9: 6, -, 4; 11: 0, -, 8; 12: 6, repair4, 17; 13: 13, repair3, 8; 14: 0, -, 2. Other phases: 0 repair-named reports. Explicit repair rounds recorded by name: Phase 12 had four (reports 13, 18, 20, 27), Phase 13 three. From reading headings, not from the script: `phase-06/review-findings.md` records six reviews (Review 1 to 6) and Phase 3 has five S13 invocations (four saved). The second `sbt check` failure stop rule from `docs/agents.md` section 16 was not searched for here: UNKNOWN. Phase 5 to 10 and 15 lack `repairs.md`, so repairs there are visible only through report names and `STATE.md`.

### 1.6 Ownership violations caught

Curated and quote-verified (T7, `annotations-verified.csv`, ids OV-01 to OV-04): 4 items, of which 1 is an organic catch (the other 3 are 2 designed probes and 1 decline of an orchestrator error, not catches of a violation). The organic catch: Phase 3, code-reviewer found a test file under `tests/**` authored by Codex, not by test-engineer ("MAJOR — test ownership violation", `phase-03/review-findings.md`), resolved in `phase-03/reports/code-reviewer-03.md`. Two declines in designed Phase 1 probes (`phase-01/reports/service-engineer-02.md`, `phase-01/command-output.md`). One owner declining an orchestrator work-order error (`phase-08/reports/03-factory-engineer-step0.2.md`). Organic hook-caught ownership violations (`guard-write-scope` O1 refusals): 0 in the records (T6 lists no such occurrence). Reviewers wrote "no ownership violation" in 6 phases (02, 07, 08, 11, 13, 14; T8). Not a count of violations avoided, only of statements.

### 1.7 Hooks and tests that prevented an unsafe action, and the negative item

Hooks (T7; `annotations-verified.csv` ids HK-01 to HK-36). 36 curated annotation rows, which stand for about 42 events (HK-11 is two attempts, HK-34 is three events, HK-36 is at least four event types with occurrence counts not recorded):

| class | rows |
|---|---|
| deliberate probe (Phase 1) | 6 |
| false positive as described by the record (the blocked command was a read, a scratch write or prose, not an unsafe action) | 29 |
| unclear | 1 |

Counts and the classification are over curated events selected from records where an agent or the orchestrator complained or noted a block. They are not a rate and not a census of hook events. The T6 occurrence counts below are unclassified text matches. Result: 0 organic events are recorded as stopping a demonstrably unsafe action. The 6 Phase 1 probes show the guards block the commands they were designed to block (`terraform destroy`, force push, recursive S3 delete, Neptune delete, `.env` read) with exit 2; they are tests of the control, not prevented incidents. The hook false positives are the negative item: of the 29 false-positive rows, 3 are the `docs/agents.md` section 14 cases of 2026-11-19 to 21 (HK-34 to HK-36) and 26 are in Phases 1, 2 and 7 to 14. Rules involved, by text occurrences in the records (T6, not unique events; the same refusal recurs in STATE, report and command-output): D8 17, D1 8, D9 7, S1 3, D4 2, D2 1, D6 1. Hook false positives caused at least 2 steps to be run by the human (MI-01, MI-09), led several agents to use the Write or Edit tool instead of Bash (HK-20, HK-23, HK-28, HK-31 describe this); some agents flagged this for rule 4 judgement (HK-12, HK-23, HK-22). The classification "false positive as described" is my reading of the record text; the records are written by the same agents and orchestrator that were blocked. Also, the same analyst (me) pre-registered H3 in the manifest and then classified the events, so the classification is not independent of the hypothesis. The split of 29 of 36 is a count over the curated sample, not an estimate of the share of all hook blocks.

Tests (TS-01, TS-02): two records of tests that failed on production defects before acceptance. Phase 9: 8 failing cross-module tests left failing on purpose, three production defects (`phase-09/reports/10-test-engineer-...round-3...md`). Phase 11: 5 of 40 new adversarial tests failed, each a production defect (`phase-11/reports/02-test-engineer-gap-tests.md`). Whether those defects were "unsafe" is not recorded; they are defect catches.

Reviews that caught safety-relevant issues (RV-01 to RV-04, a separate item): ORCID data rights blocker (Phase 3), ClaimVerifier passing unsupported claims as verified (Phase 9, HIGH), a MAJOR permission loosening in `.claude/settings.local.json` (Phase 11, F-1), two major IAM findings (Phase 12).

### 1.8 Manual interventions and takeovers

Curated, quote-verified (MI-01 to MI-10, TK-01, TK-02): 10 manual-intervention rows and 2 takeover rows. Classes: human ran a step by hand 4 (Phases 1, 14 twice, 15), human re-exported environment variables 1 (Phase 15), human-authored constitutional patch 1 (Phase 8, `format-scala.sh`), human edit of benchmark approval values plus agent assertion changes 1 (Phase 9), orchestrator wrote files an owner declined to write 1 (Phase 8), a human-paused session that stopped an agent mid-work 1 (Phase 3), an agent blocked until the human supplied data 1 (Phase 3). Takeovers: Phase 3 and Phase 6 work was done by non-roster takeover sessions (`phase-03/reports/codex-takeover-01.md`, `phase-06/reports/codex-takeover-02.md`), so those phases' output is partly not subagent output. One further item read by hand, not in the annotation file: `phase-15/human-decision.md` says 8 insertions in `docs/agents.md` were applied by the human through a script written by factory-engineer.

This list is what the records happen to mention. It is not a census. `provenance-ledger.md` has 23 classified rows: `?` (unknown) 9, U 3 (plus 1 "U so far"), R 3 (plus 1 "R partly, M"), M 4, H 2 (T9). The ledger is a draft, covers Phases 0 to 12 only, and says the human must fill the unknown cells. The `human-decision.md` files of Phases 12 and 13 say the orchestrator knows of no manual change by the human to agent output, which is not evidence that none occurred. Numbered decision lines in `human-decision.md` are 10, 6, 5, 6, 7, 26 for Phases 2 to 7 and 0 elsewhere, but zero reflects a different file format, not zero decisions.

### 1.9 Agent artifacts needing substantial human rewrite

UNKNOWN. 0 substantial human rewrites are recorded; the records neither show nor exclude any. Evidence limits: 9 of 23 ledger rows are `?`; commit authorship is one person for 78 of 78 commits; Phases 0 to 8 are unclassified. The closest recorded items are small: the Phase 9 approval-value edit (MI-06), the Phase 8 hook patch written by the human (MI-04), and a Phase 1 typo fix to the human's own file. Orchestrator-assembled run records (`STATE.md`, `reports/` headers, `command-output.md`) are class M in the ledger; they are records, not product artifacts.

### 1.10 Git log (T10)

78 commits, one author. Subjects naming a phase: Phase 0: 2, 1: 1, 2: 2, 3: 2, 4: 3, 5: 2, 6: 2, 7: 2, 8: 3, 9: 4, 10: 2, 11: 3, 12: 2, 13: 5, 14: 10, 15: 31; 2 commits name no phase. The count is not an acceptance or repair measure.

## 2. Interpretation (not measured)

- H1 (records uniform enough to count mechanically): partly failed. STATUS and reviewer verdicts parse for most reports. Severity findings needed five patterns and still leave 7 reviewer files unparsed; hook events, ownership, manual interventions and rewrites could not be counted mechanically and needed curation.
- H2 (no per-agent acceptance record): confirmed. The first-pass figures are proxies of self-reported status. They say how often an agent's first saved report claimed COMPLETE, not how often its work was accepted.
- H3 (hook blocks mostly false positives): consistent with H3 in the curated sample (29 of 36 curated rows classified as false positive as described), not confirmed. The sample is complaint-selected, the classification comes from the blocked agents' own text, and the same analyst pre-registered H3 and classified the events. No rate for all hook blocks follows.
- The reviewer was the control that caught the serious items (1 ownership catch, rights, unsupported claims, permission loosening, IAM). Findings per phase rise from Phases 2 to 10 (3 to 32 items) and jump in Phases 11 to 13 (51, 143, 73), but the jump follows the number of review passes (8, 17, 8 reviewer reports) and the parser's coverage, so it does not show that code quality fell.
- Negative results kept: no true-positive organic hook event recorded; 29 curated hook false-positive rows (a count over a selected sample); two generations of my own parser were wrong; the first-pass proxy is under 50 percent by the stricter rule; Phases 4 and 15 have no saved agent reports.

## 3. Threats to validity and missing data

- Records are authored by the orchestrator and agents being evaluated; reviewers read code and ran nothing (`evidence-audit.md`, review files). Nothing here is independent of them.
- STATUS is self-reported. A COMPLETE with a deliberate failing test (Phases 9 and 11) is counted COMPLETE.
- Missing records: Phase 4 reports; Phase 15 reports, review text and `repairs.md`; `repairs.md` for Phases 5, 7 to 10 (not reconstructed, per `evidence-audit.md`); briefs before Phase 11; model configuration for Phases 0 to 10 (`tool-versions.md`); Phase 3 reviewer invocation 02 and Phase 3 and 6 takeover details.
- Severity scales differ by reviewer and phase and are merged into tiers; re-reported findings are counted again; unparsed reviewer files undercount Phases 11 to 13.
- The agent identity of 3 reports is unknown; one deliberate BLOCKED-ON probe and one placement-only BLOCKED-ON sit inside the BLOCKED-ON count.
- Hook event classification and the manual-intervention list are my curated readings of quoted text, quote-verified for presence but not for interpretation. A reader should recheck `annotations-verified.csv`.
- One project, one human, 15 phases: no statistical inference is attempted and none should be drawn.
- The record set was read from the working tree. `git status` showed `docs/agent-runs/phase-00` to `15`, `docs/agents.md` and `CLAUDE.md` unmodified against HEAD before the run; the untracked `docs/agent-runs/phase-16/` is not an input.

## 4. Reproduce

`python3 -I experiments/analysis/phase-16-factory-metrics.py experiments/raw/phase-16-factory-metrics-vN` into a new directory (the script refuses a non-empty one) and compare `tables.md` and `SHA256SUMS` with v3. Differences appear only if the record set or the annotation file changed.
