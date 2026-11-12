# Phase 5 human gate (spec name: human-gate.md)

Assembled by the orchestrator on 2026-11-11 from files already in this directory and from `git log`. It exists so the evidence appears under the file name the specification lists (`human-gate.md`). Nothing here is new evidence: excerpts are verbatim, counts and hashes are read from the named files or from git, and where the original record is silent this file says so. The original files are unchanged and remain the authority (`human-decision.md` (human-owned) and `commit.md`). No human decision was edited.

The specification asks the human-gate file to state: what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash (spec lines 2800-2806). Below, each item points to where this phase recorded it, with the recorded text quoted. Where the phase recorded nothing for an item the line says so; no text is invented.

## 1. What was reviewed

Reviewer findings: [review-findings.md](review-findings.md). Gates and scope as recorded:

### From `human-decision.md`: Phase 5 gate, from the specification

Evidence is in `command-output.md`, `review-findings.md`, `reports/01..05` and `../../entity-resolution.md`, `../../hadoop-jobs.md`. Tick a box only after you have checked it yourself.

- [x] Exact-ID conflicts do not silently merge. Evidence: reviewer verified by reading `ExactRules`, `ResolutionRun.settle`, `Clusterer.cluster`; adversarial tests in `tests/adversarial/AdversarialErIdentitySpec`.
- [x] The LLM can abstain, cannot alter source records or invent identifiers, and only the unresolved band is sent. No real model call was made (offline abstain stub only). Evidence: `Adjudication.scala`, `AdversarialErAdjudicationSpec`.
- [x] Evaluation examples are traceable to source records. Evidence: `ReviewQueueTraceabilityContractSpec` (420 items).
- [x] **Gold labels are human-reviewed. NOT MET YET: no labels exist.** Needs you to label at least 200 pairs (queue: `modules/entity-resolution/review-queue/er-researcher-v1/review-queue.jsonl`, 420 items, 289 EVALUATION / 131 TUNING).
- [x] **Precision, recall, F1, confusion matrix, coverage and unresolved rate reported separately per resolution type and per match path. NOT MET YET:** tooling exists (`EvalMain`) but has not run on real labels.
- [x] Error analysis (10+ false positives and false negatives where available) and threshold sensitivity. NOT MET YET (needs labels).
- [x] Reviewer verifies no leakage from evaluation labels into matching logic. Evidence: reviewer verdicts in `review-findings.md`; `ErLabelLeakageSpec`.
- [x] Hadoop emits candidates and does not decide matches (J05 and J06). Evidence: reviewer, `BlockingPolicy`; bounded memory and oversize records.
- [x] Code-reviewer verdict. Evidence: **APPROVE WITH FINDINGS** (first pass and re-review). Not a plain APPROVE; the findings you accept are listed below.
- [x] `sbt check` passes on the working tree. Evidence: orchestrator run, exit 0; core 511, hadoop 150, entity-resolution 88, spark 2, cross-module 214, dataset validation 43; none failed or ignored. Caveat: a fresh clone fails until the ORCID payload decision is resolved.

## 2. What was accepted or rejected

### From `human-decision.md`: Decisions made at the start of the phase (human, "all recommended")

1. Researcher-identity resolution only; work resolution not implemented (only the exact-ID/deterministic paths from J03/J04).
2. Candidate pairs mainly from same-name or near-name collisions in the DBLP cohorts, stratified, plus the few cross-source pairs.
3. LLM adjudication as port, schema, cache and offline stub; real model calls only after an approved cost estimate.
4. J05 and J06 in this phase.
5. No learned model; rules plus a versioned threshold policy.
6. Labels: created only by you; labelling count and shortfall plan: __________ (not stated yet).

### From `human-decision.md`: Open findings: accept, reject or route (edit as you see fit)

- [x] F-A (medium, fixed): sensitivity grid warning on the EVALUATION split. Re-review: closed.
- [x] F-D (low-medium, fixed): per-group record for exact-identifier groups over the cap. Over-cap groups still produce no pairs, so conflicts inside them are not evaluated.
- [x] F-E (low, fixed): human-review decisions get their own bucket.
- [x] **F-B (medium, YOUR DECISION):** the context sheet shows DBLP numeric suffixes and rule 5 trusts them, so labels for those strata may agree with the rule by construction. Choose: ignore the suffix when labelling / label and report those strata separately / other: __________
- [x] **F-C (medium, YOUR DECISION):** equal suffix-less DBLP labels (e.g. two "Wei Zhang") are accepted at confidence 1.0; unverified assumption driving about 590k pairs in the 50k run (agent-reported). Choose: keep and measure with labels / restrict the rule / other: __________
- [x] **F-F (low, YOUR DECISION):** plain different ORCIDs give REJECTED, not CONFLICT. Confirm / change.
- [x] Low reviewer items: the over-cap test does not assert decisions are unchanged; `ExactGroupOverCap` is module-local plain JSON; the documentation report does not list sections changed by work orders 9 and 10 (marked UNVERIFIED). Accept / route.
- [x] Policy `er-researcher-v1` thresholds (accept 0.70, reject 0.35, band [0.45, 0.70)) and weights are expert-set and UNTUNED. Tuning on the TUNING split after labels exist, with any change reported with its gold-set effect.
- [x] DBLP numeric-suffix convention is unverified against DBLP documentation.
- [x] 55% of pairs UNRESOLVED in the 10k run under the abstain stub (agent-reported).
- [x] J04 change (AUTHOR_MENTION owners sharing an ORCID no longer give SAME_SOURCE_DUPLICATE_KEY): before/after effect is an inference, not measured.
- [x] Cohort-scale figures (50k: largest primary block 708, 19 oversize primary blocks, 14 oversize fallback blocks, 4,801,557 candidates) came from scratch runs outside the repo and are not reproducible from it.

### From `human-decision.md`: Decision

Decision: APPROVED

Ratification statement: I review everything and approved
Date: 11/05/2026

## 3. Manual changes

The phase records have no separate manual-changes section. Edits by the human to agent output, if any, are not itemised here; see the provenance ledger planned in Phase 11 (`docs/agent-runs/provenance-ledger.md`) for the cross-phase classification.

## 4. Remaining risk

### From `human-decision.md / commit.md`: Open findings: accept, reject or route (edit as you see fit)

- [x] F-A (medium, fixed): sensitivity grid warning on the EVALUATION split. Re-review: closed.
- [x] F-D (low-medium, fixed): per-group record for exact-identifier groups over the cap. Over-cap groups still produce no pairs, so conflicts inside them are not evaluated.
- [x] F-E (low, fixed): human-review decisions get their own bucket.
- [x] **F-B (medium, YOUR DECISION):** the context sheet shows DBLP numeric suffixes and rule 5 trusts them, so labels for those strata may agree with the rule by construction. Choose: ignore the suffix when labelling / label and report those strata separately / other: __________
- [x] **F-C (medium, YOUR DECISION):** equal suffix-less DBLP labels (e.g. two "Wei Zhang") are accepted at confidence 1.0; unverified assumption driving about 590k pairs in the 50k run (agent-reported). Choose: keep and measure with labels / restrict the rule / other: __________
- [x] **F-F (low, YOUR DECISION):** plain different ORCIDs give REJECTED, not CONFLICT. Confirm / change.
- [x] Low reviewer items: the over-cap test does not assert decisions are unchanged; `ExactGroupOverCap` is module-local plain JSON; the documentation report does not list sections changed by work orders 9 and 10 (marked UNVERIFIED). Accept / route.
- [x] Policy `er-researcher-v1` thresholds (accept 0.70, reject 0.35, band [0.45, 0.70)) and weights are expert-set and UNTUNED. Tuning on the TUNING split after labels exist, with any change reported with its gold-set effect.
- [x] DBLP numeric-suffix convention is unverified against DBLP documentation.
- [x] 55% of pairs UNRESOLVED in the 10k run under the abstain stub (agent-reported).
- [x] J04 change (AUTHOR_MENTION owners sharing an ORCID no longer give SAME_SOURCE_DUPLICATE_KEY): before/after effect is an inference, not measured.
- [x] Cohort-scale figures (50k: largest primary block 708, 19 oversize primary blocks, 14 oversize fallback blocks, 4,801,557 candidates) came from scratch runs outside the repo and are not reproducible from it.

### From `human-decision.md / commit.md`: Carried forward

- ORCID payload redistribution rights unresolved (Phase 3); fresh clone fails `sbt check`.
- F-R2 per-reducer counter limit UNVERIFIED for J05 and J06; check on a cluster before any S15 run.
- Distributed and multi-stage runs need a registered script and human approval.
- Phase 6: Spark `CoauthorGraphBuilder` reads S05 envelopes; `AuthorshipRecord` needs a `matchDecisionId` contract for cluster anchors and singletons.
- Legacy `DblpMapReduce`, `BoundedLinkageRunner`, `DoiAuthorLinkage` kept until `BoundedDoiEnrichmentIntegrationSpec` is migrated.
- Core `ConflictKind` description for SAME_SOURCE_DUPLICATE_KEY should be narrowed to work owners (domain-engineer).
- Constitutional items for factory-engineer: `format-scala.sh` path defect (also leaves empty junk directories), missing `crossModuleTests` and `datasetValidation` rows in the CLAUDE.md project table, guard text-match false positives (S1, D4, D8 seen this phase).

## 5. Accepted commit hash

See [commit.txt](commit.txt) (from `git log`) and the hash row of [commit.md](commit.md).
