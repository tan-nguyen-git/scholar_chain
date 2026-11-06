# Phase 6 review findings

Reviewer: code-reviewer (read-only, independent, no commands). Review 1 of the working tree on `ac129cb`, uncommitted. Recorded by the orchestrator from the reviewer's final report.

## Verdict, review 1: APPROVE WITH FINDINGS

The phase gate needs a plain APPROVE or the human's written acceptance of the findings. Not yet met.

The reviewer found no ownership violation, no floor-invariant weakening, no module-boundary breach, no secret, no complete-graph driver collect. It did not run anything: every `sbt check` result after the baseline is agent-reported, and its approval is conditional on the orchestrator's own final check (F1).

Verified by reading source: module boundaries (spark imports no hadoop or entity-resolution class; build files unmodified); every collect in `modules/spark/src/main` (no graph, edge or iterative-state frame collected); distinct-work pair weights versus raw occurrences; min-label components; h-index k-core; seeded label propagation with total-order tie-break; BFS tie-break and the three path statuses; bridge definitions and limits; explicit windows; `Lineage.cut`; the `asg:` widening; the window-scoped edge id; the ER invariant. Hand-recomputed fixture values (0.375, chain mean 2.0, 0.9 quantile 3.1, Jaccard 2/3 and 0.25) match. Not verifiable without running: any check result, the 1k numbers, determinism across runs, independence of the Python-computed vectors, formatter state.

## Findings

| # | Severity | Finding | Owner | Status |
|---|---|---|---|---|
| F1 | Medium, procedural | Orchestrator's own final `sbt check` not yet recorded | orchestrator | pending |
| F2 | Medium | ER assignment gives `orcid:<id>` to one-mention identities including members of contradicted components, so two mentions with the same ORCID that ER refused to merge get the same researcherId and Spark merges them (`Assignments.scala:72-77`; untested) | entity-resolution-engineer | open |
| F3 | Low/Medium | `AnalyticsRun` scaladoc says all persisted frames are released; `PathJobs`, `Communities`, `GraphTables` frames are never unpersisted | spark-engineer | open |
| F4 | Low/Medium | ER run id is not in the provenance of any Spark row (only the manifest's `AnalyticsInput.producer`) | spark-engineer, human decision | open |
| F5 | Low | Nothing enforces that `graphPolicyVersion` embeds the identity policy | spark-engineer | open |
| F6 | Low/Medium | GraphEdge v1 validation tightened and the COAUTHORED_WITH id formula changed without a schemaVersion change; the human decision is only in an orchestrator summary | orchestrator, domain-engineer | open |
| F7 | Low | Singleton confidence 1.0 surfaced as `resolutionConfidence` with no caveat that it is a policy constant, not a probability | entity-resolution-engineer, documentation-engineer | open |
| F8 | Low | Label propagation reports `converged = true` with damped researchers and no invariant flags it | spark-engineer | open |
| F9 | Low | Three `distinct().collect()` in `AnalyticsRun` (lines 120, 131, 144) are not bounded by construction | spark-engineer | open |
| F10 | Low | Mention dedupe keeps the first occurrence silently even if content differs; noFC policy digest changes only through the label | entity-resolution-engineer | open |
| F11 | Low | Stale scaladoc and one inaccurate manifest string ("eager Dataset.checkpoint", "step 2", "never collected", `docs/spark-jobs.md:253`) | spark-engineer, documentation-engineer | open |
| F12 | Low | `StableIdsSpec.scala:202-203` cannot fail | domain-engineer | open |

## Human decisions pending

1. Aggregate-table provenance is snapshot-level (`j09-export:<hadoop run>`). Reviewer ruling: acceptable design, not a code defect, but CLAUDE.md is strict, so a recorded human acceptance is needed. `j09-export:<run>` is not a resolvable source record.
2. F2 fix or acceptance before Phase 7 loads identities. F-C remains open.
3. The GraphEdge v1 break (F6): the human wrote "all recommended" in this session; the orchestrator applied option (a) of report 09.

## Routing

Fixes routed to owners one at a time (sbt is single-process), then re-review of changed files. See `repairs.md`.

---

# Review 2 (repairs only)

Same reviewer role, fresh context, read-only. Verdict: **APPROVE WITH FINDINGS**. F1 satisfied on the orchestrator's own run (EXIT=0, 786/150/104/53/274/43). No ownership violation, no floor-invariant weakening, no module-boundary breach, no secret, no new correctness defect in the data path.

Status of review-1 findings: **fixed** F1, F2 (for the reported defect), F3 (reviewer enumerated all 16 persist sites itself), F5, F7, F8, F9, F10, F12. **Partially fixed** F4 and F11. **Code fixed, decision record open** F6.

The reviewer could not give a plain APPROVE because the F4 repair publishes a guarantee the code does not provide, and F11 left a self-contradicting sentence.

## New findings

| # | Severity | Finding | Owner |
|---|---|---|---|
| N1 | Medium | The F4 "hard self-check" (`AnalyticsRun.scala:705-714`) tests fields assigned unconditionally 45 lines earlier, so the throw is unreachable; `ER_RUN_LINK_MISSING` is a soft check and every table is written before it. Yet `AnalyticsRun.scala:44-46`, `docs/spark-jobs.md:138` and `:466` all say the run fails. With an unreadable ER run id the manifest records the Hadoop export run as the ER producer. | spark-engineer + documentation-engineer, after a human choice |
| N2 | Low | Fallback `erRuns.headOption.getOrElse(loc.runId)` fabricates a plausible but wrong ER producer id | spark-engineer |
| N3 | Low/Medium | An empty cluster-assignments file does not stop the Spark run; that is exactly the artifact a loudly-failed ER run now leaves (pre-existing, newly reachable via the F2 repair) | spark-engineer, human decision |
| N4 | Low | Tracked frames are released only on the success path, so the F3 scaladoc claim is narrower than it reads | spark-engineer |
| N5 | Low | The new F2 loud failure leaves a half-written ER output directory (decisions written before `Assignments.build`) | entity-resolution-engineer |
| N6 | Low | The F8 threshold's firing path is untested; only the 0-violation case is asserted | spark-engineer |
| N7 | Low | Stale allow-list entry after F9 (`maxCount = 3`, `trusted = true`; now one bounded site) | test-engineer |
| N8 | Low | `PathJobs.scala:158` self-contradicting sentence, residual of F11 | spark-engineer |
| N9 | Low | "by construction" overclaim in the F9 scaladoc (the bound comes from a separate counting pass) | spark-engineer |
| N10 | Low | `docs/spark-jobs.md:128` infers "same key means same code, hence same outputs"; runs 0010 and 0014 share a key and differ, because `code=` was the same literal label | documentation-engineer |
| N11 | Low | "F2" labels two different findings in `docs/entity-resolution.md` (Phase 5 scoring fix vs review-1 researcherId) | documentation-engineer |
| N12 | Low | `docs/spark-jobs.md:636` still says the post-repair check is "Not yet run" | documentation-engineer |
| N13 | Low, procedural | The three human decisions exist only as the orchestrator's note in `repairs.md`; there is no `human-decision.md` | human architect |
| N14 | Informational | The damping denominator includes researcher-windows that can never be damped; moot on this cohort and accurately documented | none required |

## Reviewer rulings requested by the orchestrator

1. `PathJobs.scala:158`: the pair table is never collected; the only collect in the file is the bounded `limit(20)` example read. The first clause of the sentence is false and the parenthetical is right. Low, cosmetic, spark-engineer (N8).
2. Shared `reproducibilityKey` of runs 0010 and 0014: a process/label problem, not a defect in the key's inputs. The key faithfully hashes the caller-supplied `codeVersion`, which is only checked non-blank. Passing one literal label for two different uncommitted trees is operator error. The code-adjacent defect is the published inference (N10). Record for Phase 7: equal Phase 6 reproducibility keys are not evidence of equal code.

## Minimum set for a plain APPROVE on a third pass

N1 (code or text, the human chooses), N8, and N10's one-line caveat. N13 needs the human. N2-N7, N9, N11, N12 may be carried into Phase 7 as recorded findings. N8, N9 and the N1 scaladoc touch `modules/spark`, so they re-arm the test gate and need another `sbt check`.

---

# Review 3 (whole phase, after the review-2 repairs)

Verdict: **APPROVE WITH FINDINGS**. The reviewer verified every code repair by reading, enumerated all 26 persist sites itself, and traced the ER-link refusal through the core validators: no input can reach an output write without the link, the retained throw is honestly labelled rather than dead code, and the double release can neither double-free nor mask an error. Core's reworded reproducibility-key claim is correct and complete, and keeping the Phase 6 counterexample out of core is sound under CLAUDE.md's memory layers. The hardened collect allow-list is genuinely stronger and its new assertions can fail for the right reason.

Status: F1-F12 and N1-N14 all fixed or carried, except that N1's documentation half and N12 were incomplete. N13 was closed by the human's signature.

It withheld a plain APPROVE for one reason: `docs/spark-jobs.md` had been written before the final repair round, so it carried one overclaim about the code and several stale statements. Minimum set named: **R1** (medium, overclaim: the document described the deleted `ER_RUN_LINK_MISSING` soft check as live and the `CHECK_*` population as 68), **R2** (stale: reported the four in-job frames as uncovered and quoted replaced scaladoc), **R3** (stale: reported the core disagreement as open and quoted replaced text), **R4** (stale: said the post-review-2 check had not run), with **R5** (drifted line citations) riding along. All documentation-engineer, no Scala, so no further `sbt check`.

Carried, non-blocking: **R6** (spark-engineer: the "every persisted frame" scaladoc is still broader than the code for nine frames persisted inside non-iterative builders and registered only after the builder returns), **R7** (spark-engineer, one-line defect: `allInputs.foreach(_.release())` sits in the same `finally` as `ctx.releaseTracked()` without the non-fatal guard, so a throwing release would replace the original exception), **R8** (spark-engineer: the scaladoc says the refusal happens before any input is used, but inputs are read and counted first), **R9** (human: `human-decision.md` carries both "Nothing here is ratified" and a signed approval, and ticks "Code review returns APPROVE" while a pass was pending), **R10** (nobody measured stage DAGs, partition counts or shuffle metrics, which the spec's work-order body asks for), **R11** (provenance of the cohort runs).

# Review 4 (narrow: `docs/spark-jobs.md` only)

Verdict on the file: **APPROVE WITH FINDINGS**, four low items, none needing a re-review. On review 3's condition, stated plainly by the reviewer: **yes** — R1-R4 with R5 are closed in the file, so nothing in documentation blocks a plain APPROVE of Phase 6. It declined to issue the phase verdict itself, because it does not rule on another reviewer's verdict and the phase also rests on the human's ratification record.

It verified independently rather than taking the document's word: it counted 208 counters and 67 `CHECK_*` in runs 0018/0019 itself, confirmed `ER_RUN_LINK_MISSING` exists nowhere under `modules/`, spot-checked about forty source citations with no drifted number or misquotation, checked every reproducibility-key digest the document quotes, and confirmed the evidence marks match their basis and that the 0018/0019 attribution is not passed off as the orchestrator's own observation.

It also corrected review 3 on one point, via documentation-engineer: review 3 said no cohort run existed for the reviewed tree, so the counter population was inference. Runs 0018/0019 exist, so it is MANIFEST-READ. R11 survives only on the narrower ground that `codeVersion` is a caller-supplied label identifying no tree.

Its own findings, all conservative in direction and all documentation-engineer's: **F-A** (the codeVersion enumeration omits the third label the current-record runs carry), **F-B** (a residual sentence saying no launch record was available contradicts the new attribution), **F-C** (`ER_RUNS` called "the only surviving ER counter" where two other ER-assignment counters exist; the phrasing came from review 3 itself), **F-D** (the revision log does not record the follow-up edit). Applied in one edit.

Carried code defects re-verified by this pass: R6, R7, R8, all spark-engineer, correctly reported by the document and not claimed fixed.

## Review 5 (evidence-based whole-phase follow-up after R6-R8 repairs)

Fresh S13 reviewer verdict: **APPROVE WITH FINDINGS**. It reviewed the source, regression-test and check excerpts pasted into its work order. It found the supplied evidence supports closing R6-R8 for the reviewed repair:

- **R6:** scaladoc distinguishes iterative frames registered as created from non-iterative results registered after builders return. The reviewer cautioned that its evidence did not independently verify every job's builder-local cleanup path.
- **R7:** `releaseAll` attempts all cleanup actions, suppresses cleanup failures onto an existing run failure, and surfaces cleanup failures after a successful run. The supplied tests cover preservation of a primary failure, continuation through later releases, and cleanup failure after success.
- **R8:** scaladoc now says inputs are read, counted and identity-inspected before refusal, which occurs before output writes. The reviewer noted it did not independently trace every output path.

The reviewer accepted the pasted focused test and full check evidence: `AnalyticsRunSpec` 16/16, final cleanup filter 2/2, and post-change `sbt -batch check` exit 0 with all tests passing and dataset validation 43/43. It also saw the formatter rerun after the first post-change check stopped at scalafmt, and `git diff --check` exit 0. This closes the R6-R8 findings for the reviewed changes; it is not a fresh full re-audit of every Phase 6 behavior.

Phase findings remain open: **R9**, the contradictory human-owned ratification record; **R10**, absent measured Spark stage DAG / per-stage partition / shuffle metrics; **R11**, no historical source-tree digest for runs 0018/0019; and the required EMR run, still unavailable because the approved script/environment registry is empty and approvals are missing. No EMR or cloud resource was used. The reviewer did not newly verify ORCID or other Phase 6 behavior. The phase gate is therefore **not yet satisfied**: it requires a plain APPROVE or the human's written acceptance of the findings, and the separate run/ratification evidence remains outstanding.

## Review 6 (instrumented local run, R10)

Fresh independent S13 follow-up verdict: **APPROVE WITH FINDINGS**. It reviewed the new run summary and event-log evidence. It found the metric counts plausible under the supplied definitions: scheduled task partitions (4,998) equal successful TaskEnd events (4,998); 9,405 reconstructed DAG nodes are distinct from the 3,150 submitted/completed stage attempts; repeated parent references explain 6,523 links versus 6,256 parent IDs. The corrected extraction includes `SparkListenerJobStart.Stage Infos`, has zero unresolved parent IDs and zero non-backward edges.

R10 is now **closed for measurements**: run 0021 records an actual reconstructed stage DAG, partition/task counts, shuffle bytes/records, runtime, executor/GC metrics and spills. This is a bounded **local[4] DBLP 1k** run, not an EMR or cluster-scale run and not a basis to predict larger-scale performance. The output manifest is `COMPLETED` with zero invariant failures; `WORKS=1000`, `AUTHORSHIPS=2402`, `RESEARCHERS=1614`, and `COAUTHOR_EDGES=2161` rows across overlapping windows. The event log and extracted JSONL artifacts remain under ignored `target/` (the raw log is about 3.57 GB).

R11 remains open for historical runs 0018/0019. Run 0021 carries a launch fingerprint from sorted file hashes, but the recipe includes generated `project/target/streams` files and is not a clean Git tree digest. Its separate `build.sbt` hash is recorded in `command-output.md`. No current fingerprint proves the identity of the trees behind 0018/0019. R9 (contradictory human-owned ratification record) and the separate bounded EMR gate also remain open. Phase verdict remains **APPROVE WITH FINDINGS** and is not the phase's required plain APPROVE or a human's written acceptance.
