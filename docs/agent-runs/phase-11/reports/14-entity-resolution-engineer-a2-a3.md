# Report 14: entity-resolution-engineer, repair of A-2 and A-3 (step d6, entity resolution)

Source: verbatim model output of the entity-resolution-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the entity-resolution-engineer agent. You own `modules/entity-resolution/**` only." (brief: `../briefs/14-entity-resolution-engineer-a2-a3.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: entity-resolution-engineer
WORK ORDER: Phase 11 step d6, brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/14-entity-resolution-engineer-a2-a3.md. Repair A-2 and A-3 in modules/entity-resolution only. I did not write the proving tests.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/er-repair.sh (launch script, under target/)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/er-repair.log (run log)

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/modules/entity-resolution/src/main/scala/scholarchain/entityresolution/matching/Decisions.scala (ResearcherCluster gets `disputedOrcid: Option[String] = None`; new module-local `ChainedPairs(notEvaluated, unresolved)`; the Clusterer ORCID rule; `clusterAssignments` takes `chained: Map[String, ChainedPairs] = Map.empty` and adds reason codes and features; three reason-code constants on `Clusterer`; scaladoc)
- /Users/roserobot456/Projects/scholar_chain/modules/entity-resolution/src/main/scala/scholarchain/entityresolution/matching/ResolutionRun.scala (records UNRESOLVED pair keys, works out the per-member chained counts, passes them to clusterAssignments, adds 6 counters)
- /Users/roserobot456/Projects/scholar_chain/modules/entity-resolution/src/main/scala/scholarchain/entityresolution/matching/Assignments.scala (scaladoc only)
- No test file was edited. No core, build, gold-label or policy file was touched.

COMMANDS RUN:
1. `ps -axo pid,command | grep "[j]ava.*sbt" || echo none` printed `none`, before the launch.
2. `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/er-repair.sh`. The script runs `sbt --batch "entityResolution/scalafmtCheck" "entityResolution/Test/scalafmtCheck" "entityResolution/test"` and logs to /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/er-repair.log, ending with an `EXIT=` line.
3. An until-loop poll on `EXIT=`, then a grep and tail of the log.
4. A post-run `ps` check printed `none`. `git status --short -- modules/entity-resolution` shows only the 3 files above as modified.
5. The PostToolUse formatter hook ran after each Edit. No block was seen.

TEST RESULTS (observed, from er-repair.log):
```
[info] scalafmt: Checking 3 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/entity-resolution)...
[success] Total time: 1 s, completed Nov 11, 2026, 9:19:14 PM
[success] Total time: 0 s, completed Nov 11, 2026, 9:19:14 PM
[info] compiling 3 Scala sources to .../entityResolution/scala-3.3.7/classes ...
[info] compiling 2 Scala sources to .../entityResolution/scala-3.3.7/test-classes ...
[info] Total number of tests run: 104
[info] Suites: completed 10, aborted 0
[info] Tests: succeeded 104, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
EXIT=0
```
- No `[error]` line and no "isn't formatted properly" line.
- Observation: 104 is the same count as before the change (the review-1 F2 count), and every existing test passes unchanged. So no existing test exercises the new A-2 or A-3 paths. test-engineer must write the proving tests.

VALIDATION RESULTS:
- No gold-set evaluation was run. No gold labels exist (docs/entity-resolution.md section 1), and the brief allows only entityResolution/test and the two format checks.
- No local bounded run on the 1k cohort was made, so the effect on real data is NOT observed.
- No root `sbt check` was run. I did not write `.claude/.last-test-run`.
- SubagentStop: no stale-marker block text had appeared by the time I wrote this report. Under rule 16.6 I expect one when I stop, and the phase's full check clears it.

A-2 RULE (implemented in `Clusterer.cluster`):
- **Rule.** A merged cluster takes `orcid:<o>` only if its members assert exactly one ORCID o AND every mention in the run that asserts o is inside the cluster.
  - The check uses `orcidHolders`: ORCID to the set of distinct mention ids, built over all mentions, including singletons and members of contradicted components.
- **Disputed case.** If any mention outside the cluster also asserts o, the cluster:
  - takes the existing hypothesis id of its smallest mention (`scr:v1:...`);
  - keeps its members (clusters stay separate, nothing is split or merged differently);
  - records `disputedOrcid = Some(o)`.
- **No throw.** On the reviewer's input ({A,C} and {B,D} both asserting o), both clusters get distinct `scr:` ids, so the `Assignments.build` "shares researcherId" check is not triggered. That check is kept as a safety net. I traced this by reading; it was not executed, and the proving test is test-engineer's.
- **Side effect.** This also removes the abort for same-ORCID mentions split by the exact-identifier group cap.
- **How a downstream consumer can tell an ORCID was disputed:**
  - The researcherId of the mentions is `scr:v1:...` instead of `orcid:<o>`, while the mention still asserts o.
  - Every CLUSTER_ASSIGNMENT decision of a non-anchor member of that cluster carries reason code `CLUSTER_ORCID_DISPUTED`. Every merged cluster has at least one such decision. The anchor row in cluster-assignments.jsonl has no decision.
  - run-summary.json gets two new counters:
    - `clusters_orcid_disputed`: merged clusters denied the ORCID identity.
    - `orcids_split_across_identities`: ORCID values whose asserting mentions ended under two or more researcherIds. This includes the existing F2 singleton case.
- No core change was needed. Reason codes are free strings matching `[A-Z][A-Z0-9_]*` in core.

A-3 DESIGN: option (b). The cluster is kept and chained members are marked. No core change, no threshold or weight change.
- **Why (b) and not (a).**
  - (a) would add new pair evaluations and decisions. It would turn some merged clusters into contradicted components, so ACCEPTED pairs would be downgraded to TRANSITIVE_CONTRADICTION.
  - In effect (a) changes single-link clustering into complete-link clustering. That is a match-policy change on the untuned `er-researcher-v1`, and it would change accept, reject and conflict outcomes on all existing outputs.
  - (b) changes no outcome and makes every chained merge explicit. Whether to refuse such merges is left as a human policy decision.
- **Mechanism.** For each member m of a merged cluster of size n:
  - `unresolved` = pairs of m inside the cluster that were evaluated UNRESOLVED;
  - `notEvaluated` = (n-1) − (ACCEPTED pairs of m inside the cluster) − unresolved. Each pair is evaluated at most once, and a merged cluster holds no REJECTED or CONFLICT pair.
- **Marking.** A member with counts above 0 gets, on its CLUSTER_ASSIGNMENT decision:
  - reason code `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` with feature `cluster_pairs_not_evaluated` = count;
  - and/or reason code `CLUSTER_CHAINED_PAIR_UNRESOLVED` with feature `cluster_pairs_unresolved` = count.
  - Members with zero counts are byte-unchanged, since no keys are added.
- **Visibility.** At most one side of any pair is the anchor, so every chained pair shows in at least one decision.
- **Counters:** `cluster_member_pairs_not_evaluated`, `cluster_member_pairs_unresolved`, `mentions_chained_in_merged_clusters`, `clusters_merged_chained`.
- **Cost bound.** O(mentions + evaluated pairs) time. Memory adds one key per UNRESOLVED pair. No pair enumeration and no cap, so nothing changes above any size.
- **Confidence.** Confidence is still the strongest incident pair, as before. The chain is now shown by the reason code and feature, not by the confidence.
- **Not covered.** I also mark UNRESOLVED-inside-cluster pairs, which is the same chaining effect. Over-merging itself is not prevented.

CHANGES IN OUTCOMES:
- **Unchanged.** No ACCEPTED, REJECTED, UNRESOLVED or CONFLICT outcome of any pair or cluster decision changes. Clustering membership is unchanged.
- **Changed (A-2).** For a merged cluster whose single ORCID is also asserted outside it:
  - its researcherId changes from `orcid:<o>` to `scr:v1:<smallest mention>`;
  - so the CLUSTER_ASSIGNMENT decisions' targetId and decisionId change (decisionId hashes targetId);
  - the smallest member becomes an anchor with no decision, so `assignments_with_decision` and `cluster_assignment_decisions` drop by one per such cluster;
  - `assignments_orcid_identity` drops.
  - Previously the run either aborted (two clusters) or kept `orcid:<o>` (cluster versus singleton).
- **Changed (A-3).** Chained members' CLUSTER_ASSIGNMENT decisions get the extra reason codes and features.
- **Unknown on real data.** Whether any of this happens on the dblp-1000, 10k or 50k cohorts is NOT verified, because no run was made. The committed review-queue artifacts in modules/entity-resolution/review-queue/er-researcher-v1/ were not regenerated. They are built from candidate pairs, not cluster decisions, so I expect no effect, but that is not verified. No gold label was touched.

EXISTING TESTS EDITED: none.

ASSUMPTIONS:
- Each candidate pair is evaluated once. This follows from the exactSet dedupe and the smallest-shared-key rule in Blocking, read from code.
- A mention asserting the cluster's ORCID outside the cluster counts as a dispute even if it sits in a contradicted component or is a singleton, as the brief requires.

RISKS:
- Adversarial or contract tests under tests/** that pin `orcid:` ids or exact counter sets could change. I did not read tests/** (per the brief), and this is not verified.
- Spark consumes researcherId. A disputed cluster now appears under an `scr:` id. That is intended, but downstream outputs from earlier ER runs are not regenerated here.
- A-3 is made explicit, not prevented. F-C accepts still feed chains. The policy decision on complete-link versus single-link stays open for the human architect.

MANUAL ACTION REQUIRED:
- The human architect decides whether chained merges (A-3) should later be refused, using option (a) under a new policyVersion.
- documentation-engineer updates docs/entity-resolution.md:
  - **Section 7, clustering paragraph:** the new A-2 ORCID rule (orcid id only when no outside mention asserts it; otherwise the hypothesis id plus `CLUSTER_ORCID_DISPUTED`). Also the A-3 limit text: single-link union-find can merge mentions that were never compared or were UNRESOLVED, especially in fallback-reblocked common-name blocks. Such members are flagged with `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` / `CLUSTER_CHAINED_PAIR_UNRESOLVED` and the `cluster_pairs_not_evaluated` / `cluster_pairs_unresolved` features. They are not prevented, and confidence does not reflect them.
  - **Section 9:**
    - the researcherId rule for merged clusters;
    - replace the "Residual open case ... fail loudly" paragraph, since that case no longer aborts;
    - the new reason codes on CLUSTER_ASSIGNMENT decisions;
    - the new run-summary counters: `clusters_orcid_disputed`, `orcids_split_across_identities`, `cluster_member_pairs_not_evaluated`, `cluster_member_pairs_unresolved`, `mentions_chained_in_merged_clusters`, `clusters_merged_chained`;
    - the confidence caveat (it ignores chained pairs).
  - **Section 13 or 14:** list A-3 as a known limit (flagged, not prevented).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:
- test-engineer writes the proving tests: the reviewer's exact A-2 input (no throw, two distinct `scr:` ids, `CLUSTER_ORCID_DISPUTED`, counters), and a chained common-name A-3 case (fallback blocks, M2 and M3 flagged, counters).
- Then code-reviewer reviews this diff, documentation-engineer updates the docs, and the phase's one full `sbt check` runs.
