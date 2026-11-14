# Phase 13 repairs

Review and repair history. Reviewer claims come from reading only. Details: `STATE.md`, `review-findings.md`, `reports/`.

| Round | Trigger | Owners | Outcome |
|---|---|---|---|
| Smoke failures (before review) | container exited (Docker Desktop mount path; uid 10001 without passwd entry) | service-engineer (`--uri-prefix-map`, reports 08), infra-engineer (`/fixture` mount, 09), build-engineer (passwd/group entry, 10) | smoke passed 11 checks |
| First review (3 fresh reviewers, reports 11-13) | decision 8 | code-reviewer | findings indexed in `review-findings.md`, eight human decisions D1-D8 |
| Repair round 1 (reports 14-18) | review findings, "Recommended scope" | infra, service, build, experiment, documentation | re-review reports 21-23 |
| Repair round 2 (reports 19-20) | "Follow-ups, then re-review" | experiment, documentation | re-review |
| Repair round 3 (reports 24-26) | "Small third round" (beyond decision 8, by the human's instruction) | infra, documentation, experiment (stopped after about 1 hour, no report) | narrow review report 27: APPROVE WITH FINDINGS, no critical or major |
| Full check | human chose "Full check now" | test-engineer (report 28) | exit 0 on first run; no repair needed |
| Docs step | README reproduction steps, NEW-2, NEW-3 | documentation-engineer (report 29) | done |

## Carried as disclosed limits (not repaired)
NEW-1 plan `.meta` not labelled by revision (infra); NEW-4 stale experiment `raw_archiving` text (experiment-engineer); NEW-5 `Main.scala` "once" wording (service-engineer), `docs/services.md` line 11; NEW-6 to NEW-8 informational; R1-N4 residual, R1-N7, R1-N11; theme 2 N1 (production logback.xml), N3 (launch exception path), N4 (git 2.32), N5, N7 (canceled count now quoted), N8; spec scale-event experiment gap; tfsec triage file (decision 9) not made.

## Orchestrator conduct corrected during the phase
Overwritten `package.log` (rerun logged separately), "fixture, NOT real DBLP data" assumption removed, taskDyn comparison claim marked inferred, stale STATE header. All recorded in `STATE.md`.
