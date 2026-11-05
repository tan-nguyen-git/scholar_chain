# Work order 2: entity-resolution logic (entity-resolution-engineer), summary assembled by the orchestrator

Agent-reported status: COMPLETE. Nothing committed. Note: the harness later marked the agent task "failed" (previous process exited), but its report had been delivered and the files are on disk.

## Orchestrator-observed
- `sbt -batch check` exit 0. Tests: core 511, hadoop 105, entity-resolution 83 (was 11), spark 2, cross-module 108, dataset validation 43.
- Junk empty directories exist from the `format-scala.sh` path defect (e.g. `modules/rag/modules/core/...`, `modules/*/tests/integration`). Recursive delete is denied to agents; left for the human/factory-engineer.

## Agent-reported (not independently re-run by the orchestrator)
- Policy `er-researcher-v1`, digest sha256:f521e83f...db25: accept >= 0.70, reject <= 0.35, adjudication band [0.45, 0.70), max block 300, primary key SURNAME_INITIAL, fallback SURNAME_COAUTHOR and SURNAME_VENUE_YEAR. Weights and thresholds are expert-set and UNTUNED (no labels exist).
- Review queue `modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl`: 420 label-free ReviewItems (289 EVALUATION, 131 TUNING; EXACT_ID 178, PROBABILISTIC 140, LLM_ADJUDICATED band 80, DETERMINISTIC_BIBLIOGRAPHIC 22; 398 DBLP-DBLP, 22 cross-source). Built from the 50k cohort plus bounded samples.
- Bounded 10k resolution run: 28,967 mentions, 79,189 pairs; 55% UNRESOLVED under the abstain stub. Local timings are not scaling evidence.
- Evaluation tooling exists but has NOT been run for real numbers (no labels).
- Hadoop raw features (policy-free): year_distance, same_venue, same_orcid, relative_position_distance, shared_affiliation_count, same_dataset.
- Blocking keys: SURNAME_INITIAL = surnameKey|firstInitial (NFKD fold, particles, German-expanded variant, swapped variant), SURNAME_COAUTHOR, SURNAME_VENUE_YEAR; reference `Blocking.keysFor`.

## Assumptions flagged by the agent
- DBLP numeric-suffix homonym convention (equal person label => accept; different suffix => reject) is unverified; the queue samples those strata.
- OpenAlex/Crossref sample dataset versions are hard-coded from the legacy runner; verify.

## Routed items
- domain-engineer: no EXACT_IDENTIFIER blocking key kind; MatchDecision hypothesis-target workaround; AuthorshipRecord needs matchDecisionId for anchors/singletons (Phase 6 contract).
- hadoop-engineer: J04 SAME_SOURCE_DUPLICATE_KEY semantics for mention owners; J05/J06 pending.
- test-engineer: migrate BoundedDoiEnrichmentIntegrationSpec off the legacy runner.
- factory-engineer: format-scala.sh path defect; guard false positives (S1, D4, D8).

## Human actions
- Label the 420-item queue as core GoldLabel JSONL (transformationId starting `human.`). Agents created none.
