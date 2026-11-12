# Report 19: documentation-engineer, docs for the Phase 11 repairs and the test and coverage report (step g)

Source: verbatim model output of the documentation-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the documentation-engineer agent. Docs only." (brief: `../briefs/18-documentation-engineer-phase11-docs.md`). Received 2026-11-11 (UTC timestamp not recorded). The harness prefixed the report with a notice that the text matched an instruction-shaped pattern ("settings-json"); the mention concerns the human's pending action on `.claude/settings.local.json` and was not acted on. The orchestrator's check of the central claims is in `../STATE.md`. The agent's list of inconsistent orchestrator records at the end was acted on by the orchestrator (stale STATE lines fixed).

---

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: Phase 11 step g (S19), brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/18-documentation-engineer-phase11-docs.md. Docs only. I ran no sbt and no test, and I edited no code, test, `.claude/**`, `CLAUDE.md`, `.mcp.json`, `docs/agents.md` or `docs/agent-runs/**`.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/docs/adversarial-testing.md — the Phase 11 test and coverage report. Sections:
  - 21-category coverage matrix: step-0 verdict, the tests Phase 11 added, the verdict after Phase 11, and what is still missing.
  - Test counts.
  - Defects D1–D4 and the MAJOR/MEDIUM findings, with their status.
  - Repair table: finding → owner → report → proving test → whether the old failure was ever executed.
  - What the tests do not prove.
  - Residual risks and limits: G1/G2, A–F LOW findings, F-C, A-3, G2-1, B1, G1-1, the version default, B7, F-1, F-8.

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/docs/storage.md
  - New spec key `graph/v1/vector-index/bucket=<vector bucket>/<index name>/index-spec.json`. It is a breaking change with no fallback.
  - Spec CONFLICT rule, labelled as "creation provenance" (decision 15).
  - G1-3 limit.
  - New §7.4: B2 count-before-write for every manifest table; the `LogicalResourceName` rule and the adapters that use it; D3 gaps; the G1-1 naming rule. Phase 12 Terraform must avoid 12-digit tokens and `amazonaws`, and `Main.start` can throw for such a name.
  - Phase 11 status paragraph and limits.
- /Users/roserobot456/Projects/scholar_chain/docs/services.md
  - Status paragraph.
  - Fixed line references in §3.1 (QueryRequest 67-73, 74-130, 117-125) and §4.4 (HttpServer 35-70, 72-79). I noted the +1 shift in QueryService line numbers.
  - The five Pekko keys and the D-3 explanation, citing LOG `crossmodule-step-e.log` line 775 for the executed control.
  - §6/§8: the normalized fingerprint rule (absent/null/{} are equal; key order and whitespace are ignored; a different question or mode gives 409).
  - §14: the D1/D2 configuration-message repair and the G1-1 `Main.start` limit.
  - §17.2: Phase 11 additions.
- /Users/roserobot456/Projects/scholar_chain/docs/runtime-agents.md
  - Phase 11 status paragraph.
  - §8: the ANSWERED rule (decision 11) and the fixed abstention text.
  - §9: C2 gap text and the `metricVersions["evidenceOmittedForContextBudget"]` key, stating plainly that a count is stored in a map named for versions (G1-2).
  - §11 item 16: N8 closed, with the fixed gap phrases.
  - New item 19: Phase 11 limits.
- /Users/roserobot456/Projects/scholar_chain/docs/hadoop-jobs.md
  - §2 and §4 J01: the record end rule, the 4 MiB cap and `scholarchain.dblp.maxRecordBytes` (64 B to 1 GiB), `OVERSIZE_INPUT_RECORDS`, and the G2-5 prefix-hash limit.
  - J01: `dataset=dblp` only.
  - J02: `dataset=` must match `source=`, and normalize requires `dataset=` and `version=`.
  - J09: a known `exportDataset` is required.
  - §9: the open `version=` question, plus A-5 and A-6.
  - §10: the argument rules after the A-4 change.
  - §11: counter list.
- /Users/roserobot456/Projects/scholar_chain/docs/entity-resolution.md
  - §7: A-2 rule and A-3 option (b) mechanism.
  - §9: the six new counters and three reason codes, outcome changes, the G2-1 limit, and the old "fail loudly" residual rewritten as closed.
  - §13: the A-7 split leak.
  - §14: A-3, G2-1, A-7, F-C.
- /Users/roserobot456/Projects/scholar_chain/docs/spark-jobs.md
  - Phase 11 note.
  - §8 new item 14 (G2-1: Spark does not see the ER flags; `resolutionConfidence` can still be 1.0) and item 15 (B7).
- /Users/roserobot456/Projects/scholar_chain/README.md
  - F-2: committed vs untracked evidence corrected.
  - F-3: replay steps now check out `5a6f4cc`, the first commit with the README and code identical to `f55d39d`; switch to the final tag after Phase 17.
  - F-4: the secrets section now quotes the rule and lists what was repaired and what remains.
  - F-5: MCP use is intent, not enforcement, for the orchestrator.
  - F-7: aligned with tool-versions.md (`sbt --version` printed 2.0.10 and it was allowed).
  - Phase 11 status in §2, the §8 row and a pointer to `docs/agent-runs/phase-11/`; the Model configuration row now cites tool-versions.md; new §10 row for adversarial-testing.md; §12 limits.

COMMANDS RUN (all read-only):
- `grep -n` of the summary lines in all Phase 11 logs.
- `sed -n` and `grep` on the source files cited (services, storage, rag, hadoop, ER, spark, core config).
- `git ls-files`, `git status --short`, `git log --oneline -3`, `git tag`, `git show --stat 5a6f4cc`, `git diff --stat`, `git diff -U0` (QueryService hunk).
- An `awk` count of tests per suite in `crossmodule-step-e.log`, mapped to `tests/*` file names (it wrote a scratch file only, under the session scratchpad).
- The link-check loop below.

TEST RESULTS: none run by me. Command replay: none (the brief forbids sbt and tests). The counts I quote come from these log lines:
- core-repair.log:1268 "Tests: succeeded 1236, failed 0, canceled 0, ignored 0, pending 0", :1271 EXIT=0
- storage-repair.log:448 "Tests: succeeded 324, failed 0, canceled 4, ignored 0, pending 0", :451 EXIT=0
- rag-repair.log:284 "Tests: succeeded 249, failed 0, ...", :287 EXIT=0
- services-repair.log:234 "Tests: succeeded 79, failed 0, ...", :237 EXIT=0
- hadoop-repair.log:258 "Tests: succeeded 150, failed 0, ...", :261 EXIT=0
- er-repair.log:131 "Tests: succeeded 104, failed 0, ...", :134 EXIT=0
- crossmodule-step-a.log:990 "Total number of tests run: 693", :992 "Tests: succeeded 688, failed 5, ...", :993 "*** 5 TESTS FAILED ***", :999 EXIT=1
- dev-e-baseline.log:977 "Total number of tests run: 693", :979 "Tests: succeeded 693, failed 0, ...", :982 EXIT=0
- crossmodule-step-e.log:1066 "Total number of tests run: 731", :1068 "Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0", :1069 "All tests passed.", :1071 EXIT=0; 0 lines matching `FAILED ***`
- phase-10/command-output.md:186 "Total number of tests run: 653"
- My awk split of the 731 tests: adversarial 40 suites/489 tests, contracts 16/149, end-to-end 4/66, integration 4/27. That is 64 suites, matching log line 1067. The 15 new specs hold 78 tests (40 + 38).

VALIDATION RESULTS: I checked links with a shell `[ -e ]` loop over every distinct relative link target in each changed file. No dedicated link-check tool was run, and anchors were not checked. Output:
```
README.md: 83 distinct relative targets, 0 broken
docs/adversarial-testing.md: 30 distinct relative targets, 0 broken
docs/storage.md: 21 distinct relative targets, 0 broken
docs/services.md: 15 distinct relative targets, 0 broken
docs/runtime-agents.md: 22 distinct relative targets, 0 broken
docs/hadoop-jobs.md: 6 distinct relative targets, 0 broken
docs/entity-resolution.md: 10 distinct relative targets, 0 broken
docs/spark-jobs.md: 10 distinct relative targets, 0 broken
```
I ran that loop before adding one link (README → docs/agent-runs/tool-versions.md, which exists and is linked elsewhere in the README).

ASSUMPTIONS:
- The verdicts in the coverage matrix after Phase 11 are my reading of reports 01, 02 and 15, not an independent review. My count is 20 COVERED (some qualified), 1 PARTIAL (12: no full-text pipeline exists), 0 GAP.
- `5a6f4cc` gives the same `sbt check` counts as `f55d39d`. This is inferred from `git show --stat` (it changes only README and docs/agent-runs); it was not replayed.
- QueryService line numbers above line 58 shifted by +1, inferred from the diff hunk `@@ -53,5 +53,6 @@`. I re-checked only the lines I changed.
- `scholarchain.dblp.maxRecordBytes` is not a JobMain argument; I inferred this from the scaladoc key list.

RISKS:
- A parallel test-engineer step e2 (brief 17) may change the 731 count and close G1-5, G2-2 and G2-3. adversarial-testing.md and hadoop-jobs.md mark those as "routed to step e2, not seen".
- The full `sbt check` has not run. Every updated file says so and says the work is uncommitted.

MANUAL ACTION REQUIRED:
- F-1 (`.claude/settings.local.json` entries) is still open per STATE. It is the human's action under decision 10.
- Records under docs/agent-runs that look inconsistent (not edited, because they are human- or orchestrator-owned):
  1. STATE.md line 4 still reads "step b: pass F returned, passes A-E pending", although F-6 is recorded as fixed.
  2. STATE.md has an empty duplicate "## Step status" heading (line 113), and the table row "d2+ ... not started" (line 134) is stale.
  3. phase-11/human-decision.md is still the blank form, while STATE records decisions 1–17. This may be intended until the human fills it in.
  4. tool-versions.md and provenance-ledger.md are untracked. The README now says so.

Claims I could not verify, and how they are marked:
- Every "would fail on the old code" claim except D1, D2, D3(:216), D4 (observed failing at step a) and D-3 (executed control, LOG line 775). These are marked as reasoning.
- The reviewers' findings by reading: G2-1 impact, G1-3, split independence, lookahead cost.
- Pekko behaviour for header types other than Authorization.
- The effect of A-2 and A-3 on the cohorts.
- The B1 "per-vector provenance is the record of contents" (the reviewer's own assumption).
- The project-to-count mapping of the Phase 10 check (inferred in the source record).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:
1. test-engineer step e2.
2. The one full `sbt check` (rule 16.1); its counts then need to replace the "not yet run" statements in adversarial-testing.md §3 and the status lines.
3. Code review of this docs diff, if the orchestrator wants one.
4. The human gate.
