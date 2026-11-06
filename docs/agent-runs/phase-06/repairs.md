# Phase 6 repairs

Records each repair routed after review 1 (`review-findings.md`). Written by the orchestrator from the owners' reports. Agent-reported unless marked orchestrator-observed.

## Human decision, session message "all recommended" (recorded by the orchestrator, not a ratification)

Given for three pending items: (1) accept snapshot-level provenance on the aggregate Spark tables; (2) fix F2; (3) keep the window-scoped COAUTHORED_WITH edge id (option (a), report 09). The human has not yet written these into `human-decision.md`.

## F2, F7, F10: entity-resolution-engineer (done, agent-reported)

- Rule: a merged cluster keeps the Clusterer's own id. A one-mention identity (singleton or member of a contradicted component) gets `orcid:<id>` only if it asserts exactly one ORCID and no other distinct mention in the run asserts it; otherwise its own hypothesis id. `Assignments.build` now throws `IllegalStateException` if a researcherId is shared while some clusterSize differs from the number of mentions assigned to it.
- Tests written first: 4 of 16 `ClusterAssignmentSpec` tests failed on the old code (same-ORCID contradicted component reproduced the bug); a clean pre-fix failure list for the rewritten same-work test was not captured. After the fix `entityResolution/test`: 104 passed, 0 failed.
- 1k reruns (run ids 0012 default, 0013 noFC, output dirs `...-F2`): assignments and decisions compared on semantic fields, 0 differences (2402 assignments, 207 / 195 `orcid:` ids; 3455 / 3306 decisions). Spark inputs 0010/0011 therefore need no regeneration for ER reasons.
- F10: counted, not failed: new counter `mentions_duplicate_inputs_conflicting` (first occurrence still kept).
- F7: scaladoc added; docs text handed to documentation-engineer.
- Residual risk (human decision): the Clusterer can give two different merged clusters the same `orcid:<id>` when each asserts only that ORCID and they are not in one component. Before the fix this silently produced an inconsistent researcherId; now the run fails loudly. Not seen in the 1k cohort. Whether the Clusterer should handle it is a decision-output change.
- Not covered: a REJECTED pair between two same-ORCID mentions (no such path found; the exact-identifier path accepts first).
- Format hook (`format-scala.sh`) again reported "NOT confirmed"; the agent ran `entityResolution/scalafmtAll`. The full-check format gate is confirmed only by the orchestrator's later check.

## F12, F6 scaladoc: domain-engineer (done, agent-reported)

- F12: the weak assertion is replaced. The test now recomputes the OLD formula in-test (tag `scholarchain/graph-edge/v1`, no window), asserts it equals the pre-change golden id `ge:54a7a5df...`, asserts it differs from the new windowed id for three windows, and asserts validation of an old-formula id fails with exactly `ErrorCode.IdMismatch`.
- F6: scaladoc in `Graph.scala` (GraphEdge) and `StableIds.scala` (windowed tag) states that the id-formula change and the newly required `windowStartYear` / `windowEndYear` are a deliberate breaking change within schemaVersion 1, made before anything was persisted or loaded; earlier output must be regenerated; Phase 7 must treat ids as window-scoped; the human approved in session.
- `sbt -batch fmt core/test`: core 786 passed, 0 failed (one intermediate compile failure from a missing import, fixed). Targeted run only.

## F3, F4, F5, F8, F9, F11: spark-engineer (done, agent-reported)

An earlier attempt was cut off by an API rate limit before any edit; the work order was resent unchanged.

- F3: `RunContext.track` / `releaseTracked`; the six PathJobs frames, Communities `e2` and GraphTables `comps` are unpersisted after all writes and manifests. The scaladoc claim is now true for those frames.
- F4: row provenance unchanged. New invariant `ER_RUN_LINK_MISSING` plus a hard self-check that the manifest's `cluster-assignment` input carries the configured identity policy and the ER run id. Scaladoc states the manifest is the row-to-ER-run link.
- F5: `AnalyticsConfig.validatePolicies()` requires `graphPolicyVersion` to equal `graph-v1-<identity>` or end with `-<identity>`; called at the start of `run` and in the CLI, NOT in the constructor, because `tests/contracts/SparkNoDriverCollectSpec.scala` builds a config positionally with graph `"g"` and identity `"p"` (never run). A constructor-level refusal would need test-engineer to change that first.
- F8: documented threshold `Communities.MaxDampedFraction = 0.10`. Above it the run reports `COMMUNITY_DAMPING_EXCEEDS_THRESHOLD`; below it the run stays COMPLETED and reports `COMMUNITY_CONVERGED_WITH_DAMPING = 1` plus `convergence`, `dampedResearchers`, `dampingThreshold` in the Communities AlgorithmSpec. The threshold is a judgement, not derived.
- F9: the three `distinct().collect()` go through `boundedLabels`, which counts first and throws above `MaxLabels = 8`. The agent kept the call shape deliberately so the allow-list spec stays green; it reasoned from that spec's source and did not run it. Optional tidy-up for test-engineer: lower that entry's `maxCount` from 3 to 1 and drop its `trusted` flag.
- F11: stale scaladoc and the run-manifest AlgorithmSpec lineage string now describe `Lineage.cut`; "step 2" and the PathJobs "never collected" contradiction fixed.
- `sbt -batch sparkAnalytics/test`: exit 0, 53 passed (was 50; 3 new). Targeted run only.
- Real 1k reruns 0014 (default) and 0015 (noFC), output `target/phase6-spark/dblp-1000-s6/`: both COMPLETED, no invariant failures; damping 64 of 2282 (2.8 %) and 102 of 2472 (4.1 %), below the threshold; `CHECK_ER_RUN_LINK_MISSING_VIOLATIONS` 0. All counters equal runs 0010/0011 apart from the three new ones, so the F-C table is unchanged. 0014/0015 supersede 0010/0011 for the record (the older manifests carry the inaccurate lineage text and no convergence field). Runs 0003-0011 kept.

## Pending

Doc text from entity-resolution-engineer (F7 confidence caveat) and spark-engineer (F3, F4, F5, F8, F9, F11 and the BFS "never a collect" line at `docs/spark-jobs.md:253`) not yet applied by documentation-engineer. Then the orchestrator's full check and re-review.
