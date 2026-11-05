# code-reviewer, invocation 05 (Phase 3)

Scope: hadoop-engineer 02 (`DblpCohortRun` plus one test), the orchestrator's CURRENT STATUS blocks and Section J, and whole-phase readiness for the human gate. Read-only; it could not run commands and relied on the orchestrator's pasted `sbt check` summaries (it did not see the raw logs, and did not open `code-reviewer-04.md`).

Verdict: **APPROVE WITH FINDINGS.** Phase 3 is ready for the human approval gate on the condition that the human explicitly decides findings 1 and 2.

Findings (condensed from the reviewer's report; severities and owners as given):

1. MAJOR, human decision: Phase 3 scope. The tree holds Hadoop (S04), entity-resolution (S05) and Spark (S06) production code that the spec schedules for Phases 4 to 6. The Phase 3 gate does not review those algorithms; `sbt check` shows they compile and pass their own tests, not that they meet their own stage gates (gold-set evaluation, output invariants). Risk: committing them under Phase 3 as if reviewed. The human either accepts them as early, unreviewed work to be re-reviewed in Phases 4 to 6, or excludes them from the Phase 3 commit.
2. MAJOR, open, stated honestly: ORCID API payload redistribution rights are unresolved. Nothing instructs committing the payloads, but `datasets/` is untracked, so a blanket `git add` would stage them. The commit step needs an explicit exclusion or ignore rule. Owners: human (rights), dataset-engineer (packaging), build-engineer (`.gitignore`, if chosen). The reviewer also noted ORCID public JSON can contain public email fields; the reviewer's grep found none in `datasets/` outside `.gz` files, but did not decode the `.gz` or the ORCID JSON.
3. MINOR, hadoop-engineer: the new test checks only 20 rows of one cohort; its name ("accepts every authentic row") overstates that. It does not cover the rejection path, `main`, output content or provenance, an existing output directory, multi-split behavior, or determinism.
4. MINOR, hadoop-engineer: `DblpCohortRun.main` prints every Hadoop TaskCounter, and several read 0 under LocalJobRunner and could be mistaken for measurements. A measurement entry point in production main code is acceptable (the existing `DblpMapReduce.main` does the same) unless the human wants it moved.
5. MINOR, hadoop-engineer: the nine cohort runs happened before a formatting-only reformat, stderr was not confirmed empty, the gunzipped input was not separately checksummed, and the wall times are identical to 0.01 s across repeats. Section J states these limits and makes no scaling claim.
6. MINOR, factory-engineer: open item C1 (formatter hook path defect). Not a weakening by this diff; the `sbt check` format gate still catches unformatted code.

Claim accuracy: the orchestrator's edits are append-only, within the "assemble reports" allowance, and rewrite no human decision. "ORCID acquisition blocker RESOLVED for local Phase 3" is supported by the professor clarification and S13 invocation 04 and is scoped correctly. The professor is not represented as approving the API method. Section J makes no scaling or distributed claim and does not equate raw occurrences with distinct edges.

Floor invariants: no weakening evidenced in the files the reviewer could read. It could not diff the hooks or settings itself (relied on the orchestrator's empty `git diff --stat`).

Unverified by the reviewer: raw `sbt check` logs, the empty constitutional diff, `code-reviewer-04.md` itself, who made the `phase-02/prompt.md` typo edit, and the nine cohort runs (nobody re-ran them).
