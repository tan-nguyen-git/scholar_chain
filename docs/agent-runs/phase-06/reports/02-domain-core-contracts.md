# Report 02: domain-engineer, Spark-facing core contracts

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE, nothing committed. Only `modules/core/**` touched.

## Contract for the matchDecisionId gap

- New record `ClusterAssignment` (one per mention): assignmentId, mentionId, researcherId, clusterSize, decisionId (Option), confidence, identityPolicyVersion, provenance. `referenceId` = decisionId if present, else assignmentId.
- New stable id `asg:` from (policy, mention, researcher).
- `AuthorshipRecord.matchDecisionId` now accepts `md:` or `asg:`; an `asg:` value is recomputed and rejected on mismatch. No schemaVersion bump (a widening: consumers must be rebuilt before anyone emits `asg:`).

## Added

`Analytics.scala`: ClusterAssignment, TimeWindow, AlgorithmSpec (limitations required), ConnectedComponent, ComponentSummary, CommunityMembership, CommunitySummary, CrossCommunityEdge, BridgeMeasure, KCoreSummary, PathEvidence (FOUND / NO_PATH_WITHIN_BOUND / DIFFERENT_COMPONENTS), PathLengthEstimate, SemanticSummary, InvariantFailure, SparkRunManifest.
`Loading.scala`: 20 OutputTables, Neptune, DynamoDB, S3 Vectors and S3 load manifests, `SparkOutput` path functions.
Tests: `AnalyticsContractSpec` (36), 18 new golden files. Existing goldens unchanged.

## Observed by the agent

`sbt -batch check` exit 0, core 745 (was 511), hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43. IDs cross-checked with an independent Python computation. Module-to-count mapping inferred from log order.

## Open

- `ResearcherMetrics` has no row-level windowId or identityPolicyVersion (would be a v2 change); window is explicit by years and partition path.
- ER must emit `cluster-assignments.jsonl`; spark must implement against these records.
- `format-scala.sh` passes a relative path to every subproject (constitutional, for factory-engineer).
- Orchestrator note: not yet independently verified by the orchestrator; code review of core still to do.
