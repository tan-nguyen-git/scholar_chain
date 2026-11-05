# Work order 3: Hadoop J05 and J06 (hadoop-engineer), summary assembled by the orchestrator

Agent-reported status: COMPLETE. Nothing committed. Only `modules/hadoop/**` edited.

## Orchestrator-observed
- `sbt -batch check` exit 0 after the agent's edits: core 511, hadoop 143 (was 105), entity-resolution 83, spark 2, cross-module 108, dataset validation 43.

## Agent-reported (not re-run by the orchestrator)
- New: `blocking/{NameKeys,Member,BlockingPolicy,BlockingJobs}.scala`; jobs `blocking`, `reblock` (J05 pass 2), `candidates` (J06) in `JobMain`.
- Policy data only (maxBlockSize, key kinds, oversizePolicy, policyVersion); never calls `MatchPolicy.classify`. Reducer memory bounded by maxBlockSize (+1, +10 audit samples).
- Bounded real input: first 300 records of `dblp-1000.jsonl.gz`, max block 4: 718 mentions, 6 primary oversize blocks, largest block 8, 201 candidates; identical to ER reference.
- Scratch (not repo-reproducible) 50k cohort run with `er-researcher-v1`: largest primary block 708, 19 oversize primary blocks (8,421 members), 14 oversize fallback blocks, 4,801,557 candidates; order-independent digest equal to the ER reference. Local timings are not scaling evidence.
- J04 change: AUTHOR_MENTION owners sharing an ORCID inside one dataset no longer produce SAME_SOURCE_DUPLICATE_KEY conflicts (new counter SAME_SOURCE_MENTION_KEY_GROUPS). Work-owner behaviour unchanged. The before/after effect is an inference from code, not measured.
- Golden vectors for cross-module test: `modules/hadoop/src/test/resources/golden/er-blocking-vectors-v1.jsonl` (408 lines; sha256 9567e9bb...5d0a).

## Risks / open
- F-R2 counter limit UNVERIFIED for the new jobs.
- Core `ConflictKind` docs for SAME_SOURCE_DUPLICATE_KEY should be narrowed to WORK owners.
- `docs/hadoop-jobs.md` needs J05/J06 contracts and counters (documentation-engineer).
- Junk empty directories from the `format-scala.sh` defect remain.
