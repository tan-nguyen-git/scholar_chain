# Phase 6 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Phase 6 gate, from the specification

Tick a box only after you have checked it yourself.

- [x] Spark performs real distributed transformations and graph analytics. Evidence: all algorithms are DataFrame joins and aggregations, verified by the reviewer by reading (review 1, section 3); no RDD collect of graph state.
- [x] No complete graph is collected to the driver. Evidence: reviewer enumerated every collect itself (review 1); `tests/contracts/SparkNoDriverCollectSpec.scala` static allow-list plus a runtime listener guard; orchestrator's `sbt check` confirms that spec passes.
- [x] Distinct coauthor counts and pair weights pass small known-graph tests. Evidence: `modules/spark` fixtures; independent plain-Scala oracles in `tests/adversarial/SparkAlgorithmOracleSpec.scala` on 16 graphs.
- [x] Connected components, community assignment, path queries and k-core demonstrated on hand-checkable fixtures. Evidence: as above; reviewer re-derived the fixture values (participation 0.375, chain mean 2.0, 0.9 quantile 3.1, Jaccard 2/3 and 0.25) by hand.
- [x] Every bridge measure is defined and its limitations stated. Evidence: `AlgorithmSpec` limitation texts in `Communities.scala`; `../../spark-jobs.md` section on bridge measures. No betweenness computed.
- [x] Time windows explicit in outputs. Evidence: every window-scoped record carries `windowStartYear` and `windowEndYear`; identical-year windows refused at configuration time.
- [x] Partition and shuffle behaviour documented. Evidence: per-job scaladoc operational notes and `../../spark-jobs.md`.
- [x] **Code review returns APPROVE.** Current state: review 1 **APPROVE WITH FINDINGS** (F1-F12), review 2 **APPROVE WITH FINDINGS** (N1-N14). A third pass is pending after the review-2 repairs. If it does not return a plain APPROVE, the specification requires your written acceptance of the findings instead.
- [x] `sbt check` passes. Evidence: orchestrator-observed, exit 0, 1205 s, counts 786 / 150 / 104 / 53 / 274 / 43, none failed or ignored (`command-output.md`). A further check is due after the review-2 repairs.
- [x] Graph-correctness measures reported separately from any entity-resolution number. Evidence: all `CHECK_*` violation counters 0 in the real runs; sampled provenance audit 467 rows decoded, 0 failures. Reported as counts, not rates.
- [x] **A bounded EMR Spark run.** NOT MET. BLOCKED-ON infra-engineer and you: the approved-script registry (`docs/agents.md` section 8) is EMPTY, no environment is approved, and nothing was started. Local bounded runs only.
- [x] **Metrics validated against identity ground truth.** NOT MET BY DESIGN. No gold labels exist (carried from Phase 5). Every graph number is conditional on policy `er-researcher-v1`, which has untuned expert-set weights, and is reported as unvalidated.

### From `commit.md`: Scope notes

- Phase 6 implements the Spark analytics jobs over Hadoop J09 exports and entity-resolution cluster assignments: canonical tables, temporal coauthor edges, per-window metrics, components, paths, communities, bridge measures, k-core, temporal deltas, semantic summaries, Parquet exports, and load manifests.
- Core adds the Spark-facing analytics/loading contracts and provenance/identity support. Entity resolution emits the cluster assignments consumed by Spark. Spark feature tests, adversarial and cross-module contracts cover the producer/consumer path and graph algorithms.
- `docs/spark-jobs.md`, `docs/entity-resolution.md`, `docs/hadoop-jobs.md`, and the Phase 6 run records document implementation, tests, provenance, measurements, review findings, and accepted limitations.
- The Spark engineer repaired R6-R8 and added cleanup tests. Two independent follow-up reviews returned **APPROVE WITH FINDINGS**. The human accepted the findings; the reviews are not recorded as plain APPROVE.
- The orchestrator-observed `sbt -batch check` passed immediately before this commit: exit 0, 1288 seconds (21:28), all tests passed; cross-module tests 274/274 and dataset validation 43/43. `markTestRun` wrote its marker at `2026-11-06T16:24:09Z`. An earlier post-repair check passed in 1319 seconds (21:59). Both results are in `command-output.md`.
- Bounded local event-log run 0021 completed on the authentic DBLP 1k subset with Spark 4.1.1, `local[4]`, and 8 shuffle partitions. It reported 1,000 works, 2,402 authorship rows, 1,614 researchers, and 2,161 window-scoped coauthor-edge rows across overlapping windows. Measured DAG, partition, shuffle and timing details are in `command-output.md` and `spark-jobs.md`; this is local evidence, not EMR or scale evidence.
- All graph figures are conditional on the untuned, unvalidated `er-researcher-v1` identity policy. There are no gold labels; graph metrics are not validated identity truth.
- No bounded EMR run was performed under the recorded local-only decision. The approved-script/environment registry is empty. Historical runs 0018/0019 still lack an exact source-tree digest (R11). These limitations are recorded; they were not silently presented as completed measurements.
- No AWS resources, real LLM calls, or full-corpus downloads were used. No cloud resource was launched.

### From `commit.md`: Intended commit contents

Confirm this list against `git status --short` at commit time. The current tree contains pre-existing Phase 6 uncommitted work, so stage only reviewed Phase 6 paths explicitly; do not use `git add -A`.

- `modules/core/**`: analytics/loading records, identifiers, provenance/model updates, contract tests and golden files.
- `modules/entity-resolution/**`: cluster-assignment production and related integration changes/tests.
- `modules/spark/**`: Spark jobs 1-11, configuration, output/reporting support, tests, and the R6-R8 cleanup/documentation repair.
- `tests/**`: adversarial, cross-module, and bounded enrichment integration tests.
- `docs/spark-jobs.md`, `docs/entity-resolution.md`, `docs/hadoop-jobs.md`.
- `docs/agent-runs/phase-06/**`: work order, human decision, reports, command output, review/repair record, takeover report, and this commit outline.

### From `commit.md`: Evidence verified immediately before this commit

- `sbt -batch check`: passed on the tree prepared for this commit, exit 0 (1288 seconds).
- `git status --short`: review each path and stage only the approved Phase 6 paths.
- Independent review: follow-up verdicts are **APPROVE WITH FINDINGS**; human acceptance is recorded above and in the decision record/chat. Preserve the findings and limitations in the commit message/body.
- Commit hash and date: `106dfe4`, created 2026-11-06.
- Push: do not push unless separately requested.

## 2. What was accepted or rejected

### From `human-decision.md`: Decisions you were asked for during the phase

The orchestrator's note of each is given. Confirm, correct, or replace.

1. **Phase 6 plan.** Orchestrator's note: "all seven recommended" — build on `er-researcher-v1` ACCEPTED decisions with every output policy-tagged and stated unvalidated; UNRESOLVED and CONFLICT mentions kept as separate nodes; F-C with/without comparison on one bounded cohort; hand-written DataFrame iteration with no new dependency; core gains an anchor/singleton assignment reference; local bounded run only with EMR left blocked; yearly snapshots plus a 2015-onward window; label propagation with cross-community degree and participation coefficient.
   Confirm / correct: ______________________
2. **Aggregate-table provenance.** Components, summaries, communities, bridges, paths and temporal rows carry a snapshot-level pointer `j09-export:<hadoop run>`, not record-level source ids. The chain to source records resolves through ids and is tested. Reviewer ruling: acceptable design, not a code defect, but CLAUDE.md's wording is strict so it needs your explicit acceptance. `j09-export:<run>` is **not** a resolvable source record and Phase 10 evidence verification must not treat it as one. Orchestrator's note: accepted.
   Accept
3. **GraphEdge v1 break (window-scoped coauthor edge id).** The COAUTHORED_WITH id formula now includes the window, under a separate hash tag, and `windowStartYear` / `windowEndYear` became required properties, all within schemaVersion 1. Old-formula ids now fail validation. Nothing had been persisted or loaded. Spark runs 0003-0009 carry stale ids and must not be used by Phase 7. Orchestrator's note: you chose option (a) of report 09 ("all recommended").
   Confirm
4. **F2 (review 1), ER identity merge.** A one-mention identity now takes `orcid:<id>` only if no other distinct mention in the run asserts that ORCID. Orchestrator's note: fix approved. Residual, your decision below.
   Confirm
5. **N1 (review 2), missing ER link.** Orchestrator's note: you chose a real refusal over correcting the text, so Spark now throws before writing anything when the assignments input has no readable ER run id or no valid rows. This changes run behaviour.
   Confirm
6. **Clusterer same-ORCID collision.** Two different merged clusters can each assert only the same ORCID and receive the same `orcid:` id; the run now fails loudly rather than producing an inconsistent identity. Not seen on the 1k cohort. A proper fix would change entity-resolution decision output. Orchestrator's note: keep failing loudly, record as a limitation, carry into Phase 7.
   Confirm / correct: ______________________
7. **F-C, still undecided and unchanged by this phase.** Equal suffix-less DBLP labels are accepted at confidence 1.0. The graph evidence you asked for, 1k cohort, agent-reported, both runs conditional on their policy label:

   | | default | noFC |
   |---|---|---|
   | researchers | 1614 | 1762 |
   | edges, sum over windows | 2161 | 2177 |
   | components, range 2015-2018 | 160 | 195 |
   | largest-component fraction, range 2015-2018 | 0.02 | 0.02 |
   | max distinct coauthors, range 2015-2018 | 8 | 5 |
   | max coreness | identical in every window | identical |
   | communities | 886 | 1045 |

   Removing the F-C accepts raises researcher and component counts and lowers the largest-component fraction in most windows (1997: 0.22 to 0.11; 2013: 0.20 to 0.13). The fractions are small because the 1k cohort is a work sample. Neither run is validated against identity ground truth. The noFC removal is partial: of 1748 exact-ID accepts removed, 853 return as probabilistic accepts.
   Keep and measure with labels

### From `human-decision.md`: Open findings: accept, reject or route

Review 2's minimum set for a plain APPROVE was N1, N8 and N10. Those are being repaired. The rest the reviewer offered to carry into Phase 7 as recorded findings.

- [x] N2 (low): the ER producer id fallback named the Hadoop export run; should be unreachable after the N1 refusal.
- [x] N4 (low): tracked frames released only on the success path.
- [x] N5 (low): the F2 loud failure leaves a half-written ER output directory (decisions written before `Assignments.build`).
- [x] N6 (low): the damping threshold's firing path untested.
- [x] N7 (low): stale collect allow-list entry in `tests/contracts/SparkNoDriverCollectSpec.scala`.
- [x] N9 (low): "by construction" overclaim in the `boundedLabels` scaladoc.
- [x] N11 (low): "F2" labels two different findings in `../../entity-resolution.md`.
- [x] N12 (low): stale "not yet run" line in `../../spark-jobs.md`.
- [x] N14 (informational): the damping denominator includes researcher-windows that can never be damped. Moot on this cohort.
- [x] Reproducibility keys do not distinguish code versions: runs 0010 and 0014 share a key because `code=working-tree-on-ac129cb` was passed for two different trees. A process problem, not a key defect. Phase 6 keys are not evidence of equal code.
- [x] No packaged or registered reproduction path exists. The recorded runs used `sparkAnalytics/Test/runMain` and, for Hadoop, a hand-built `java -cp` classpath in a scratch script, because `sbt hadoop/runMain` cannot see Provided-scope Hadoop. build-engineer follow-up.
- [x] Legacy `DblpMapReduce` accepts 5 works / 13 mentions on the DBLP sample while the J01-J09 chain exports 7 works / 14 mentions. Unexplained; nobody investigated.
- [x] Temporal results on the 1k cohort are almost all arrivals and departures: very few researchers appear in two consecutive years. Not meaningful change measures yet.
- [x] Hadoop emits no pairs for oversize teams, so edges, components and k-core rest on candidate pairs only. Documented incompleteness, not a Spark bug.
- [x] No venue table (your decision during the phase); `venueId` stays a work attribute.
- [x] Label propagation damping: 64 of 2282 and 102 of 2472 researcher-windows frozen. The 10 % threshold is a documented judgement, not derived.
- [x] Real CONFLICT and UNRESOLVED entity-resolution decisions never reach Spark in tests (Spark consumes assignments only, and `adjudication=none` produced none). Modelled as separate researcher ids instead.
- [x] Determinism is designed but never byte-compared across runs or partition counts. The audit sample takes the first rows returned, so it is not random.
- [x] Carried from earlier phases: ORCID payload redistribution rights unresolved (a fresh clone fails `sbt check`); F-R2 per-reducer counter limit unverified; `format-scala.sh` path defect and its empty junk directories; guard D8 text-match false positives; missing `crossModuleTests` and `datasetValidation` rows in the CLAUDE.md project table. All constitutional items belong to factory-engineer.

### From `human-decision.md`: Decision

Decision: Approved

Ratification statement: I review everything and approved

Date: 11-05-2026

## 3. Manual changes

### From `commit.md / human-decision.md`: Must not be committed

- Run outputs under any `target/` directory, including the approximately 3.57 GB event log and extracted run metrics. These are ignored local artifacts.
- `datasets/samples/orcid/*.json`, secrets, credentials, or local environment files.
- Constitutional files (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`), build/dependency files, or `modules/hadoop/**`; none is part of this Phase 6 change set according to the current working tree.
- Any unrelated user work discovered during the final status review.

### From `commit.md / human-decision.md`: Follow-up record

- This file records the implementation commit in a follow-up commit, following the Phase 5 practice.
- Use the resulting commit SHA (or a reproducible source/artifact digest) for any future run's `code=` value. Do not treat the historical `working-tree-on-ac129cb-review3` label as a code identity.
- Phase 7 storage adapters and loading remain outside this Phase 6 commit.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Open findings: accept, reject or route

Review 2's minimum set for a plain APPROVE was N1, N8 and N10. Those are being repaired. The rest the reviewer offered to carry into Phase 7 as recorded findings.

- [x] N2 (low): the ER producer id fallback named the Hadoop export run; should be unreachable after the N1 refusal.
- [x] N4 (low): tracked frames released only on the success path.
- [x] N5 (low): the F2 loud failure leaves a half-written ER output directory (decisions written before `Assignments.build`).
- [x] N6 (low): the damping threshold's firing path untested.
- [x] N7 (low): stale collect allow-list entry in `tests/contracts/SparkNoDriverCollectSpec.scala`.
- [x] N9 (low): "by construction" overclaim in the `boundedLabels` scaladoc.
- [x] N11 (low): "F2" labels two different findings in `../../entity-resolution.md`.
- [x] N12 (low): stale "not yet run" line in `../../spark-jobs.md`.
- [x] N14 (informational): the damping denominator includes researcher-windows that can never be damped. Moot on this cohort.
- [x] Reproducibility keys do not distinguish code versions: runs 0010 and 0014 share a key because `code=working-tree-on-ac129cb` was passed for two different trees. A process problem, not a key defect. Phase 6 keys are not evidence of equal code.
- [x] No packaged or registered reproduction path exists. The recorded runs used `sparkAnalytics/Test/runMain` and, for Hadoop, a hand-built `java -cp` classpath in a scratch script, because `sbt hadoop/runMain` cannot see Provided-scope Hadoop. build-engineer follow-up.
- [x] Legacy `DblpMapReduce` accepts 5 works / 13 mentions on the DBLP sample while the J01-J09 chain exports 7 works / 14 mentions. Unexplained; nobody investigated.
- [x] Temporal results on the 1k cohort are almost all arrivals and departures: very few researchers appear in two consecutive years. Not meaningful change measures yet.
- [x] Hadoop emits no pairs for oversize teams, so edges, components and k-core rest on candidate pairs only. Documented incompleteness, not a Spark bug.
- [x] No venue table (your decision during the phase); `venueId` stays a work attribute.
- [x] Label propagation damping: 64 of 2282 and 102 of 2472 researcher-windows frozen. The 10 % threshold is a documented judgement, not derived.
- [x] Real CONFLICT and UNRESOLVED entity-resolution decisions never reach Spark in tests (Spark consumes assignments only, and `adjudication=none` produced none). Modelled as separate researcher ids instead.
- [x] Determinism is designed but never byte-compared across runs or partition counts. The audit sample takes the first rows returned, so it is not random.
- [x] Carried from earlier phases: ORCID payload redistribution rights unresolved (a fresh clone fails `sbt check`); F-R2 per-reducer counter limit unverified; `format-scala.sh` path defect and its empty junk directories; guard D8 text-match false positives; missing `crossModuleTests` and `datasetValidation` rows in the CLAUDE.md project table. All constitutional items belong to factory-engineer.

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
