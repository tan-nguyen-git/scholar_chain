# Work order 1: core contracts (domain-engineer), summary assembled by the orchestrator

Status reported by the agent: COMPLETE. Nothing committed. Only `modules/core` touched.

## Files
- New: `modules/core/src/main/scala/scholarchain/core/model/EntityResolution.scala`
- New: `modules/core/src/test/scala/scholarchain/core/EntityResolutionContractSpec.scala`
- New: 8 golden files under `modules/core/src/test/resources/golden/v1/` (MatchCandidate, OversizeBlock, MatchPolicy, ReviewItem, GoldLabel, AdjudicationRequest, AdjudicationModelOutput, AdjudicationResponse)
- Modified: `Enums.scala` (8 SchemaFamily cases), `StableIds.scala` (IdKind Candidate `mc:`, Block `blk:`, ReviewItem `ri:`), test `Fixtures.scala`, `TestSupport.scala`
- Change classification: purely additive; existing golden files unchanged.

## New records (all schemaVersion 1)
MatchCandidate, BlockingKey, OversizeBlock, MatchPolicy (+AdjudicationBand), ReviewItem, GoldLabel, AdjudicationCandidate, AdjudicationRequest, CandidateVerdict, AdjudicationModelOutput, AdjudicationResponse.
Enums: MatchPath, BlockingKeyKind, OversizePolicy, BlockDisposition, SplitTag, GoldVerdict, LabellerRole (humans only), AdjudicationVerdict.

## Agent-reported observations (not yet independently confirmed by the orchestrator)
- `sbt -batch check` exit 0; `core/test` 511 tests (399 + 112), all passed.

## Assumptions to carry forward
- "Unresolved lower bound" = `adjudication.lowerBound`; ordering reject < lowerBound < upperBound <= accept.
- MENTION_TO_RESEARCHER candidates may target a mention; entity-resolution must cluster to a researcher id before emitting a MatchDecision.
- Hadoop must not call `MatchPolicy.classify`.
- Leakage test is structural (field names) only; behavioural leakage review remains for test-engineer and code-reviewer.

## Open
- `format-scala.sh` path error on module writes (factory-engineer, already known).
