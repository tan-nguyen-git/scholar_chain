# Report 03: entity-resolution-engineer, cluster assignment emission

Summarised by the orchestrator from the agent's final report. STATUS COMPLETE, nothing committed. Only `modules/entity-resolution/**` touched.

## Delivered

- `ResolveMain` writes `cluster-assignments.jsonl`, one core `ClusterAssignment` per distinct mention. Run-summary counters with a fail-loudly invariant. 11 new tests (`ClusterAssignmentSpec`). New `variant=default|noFC` option (policy label `er-researcher-v1-noFC`, skips only the equal suffix-less DBLP label rule, F-C). Default thresholds, weights and policy JSON unchanged.
- Agent-reported `sbt check`: first run exit 1 (a tests/ adversarial duplicate-mention test hit the new invariant), fixed, final run exit 0; core 745, hadoop 150, entity-resolution 99, spark 2, cross-module 214, dataset validation 43.

## Launch commands (recorded by the agent, both exit 0)

Cohort `datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz`, `decided=2026-11-05T00:00:00Z`, `code=working-tree-on-ac129cb`, stub-abstain adjudication.

- Default: `sbt -batch "entityResolution/runMain scholarchain.entityresolution.ResolveMain cohort=... decided=... code=working-tree-on-ac129cb out=modules/entity-resolution/target/phase6-runs/dblp-1000/er-researcher-v1 run=run-6a1b2c3d-0001-4000-8000-000000000001"`
- noFC: same with `out=.../er-researcher-v1-noFC variant=noFC run=run-6a1b2c3d-0002-4000-8000-000000000002`

Output is under gitignored `target/`; reproducible from the working tree plus the command, not from a commit.

## Observed (DBLP 1k, 2402 mentions, agent-reported)

| | default | noFC |
|---|---|---|
| assignments | 2402 | 2402 |
| with decision | 819 | 670 |
| anchors | 347 | 322 |
| singletons | 1236 | 1410 |
| clusters merged | 378 | 352 |
| mentions in merged clusters | 1166 | 992 |
| pair ACCEPTED EXACT_ID | 2239 | 491 |
| pair ACCEPTED PROBABILISTIC | 4 | 857 |
| pair UNRESOLVED | 313 | 1208 |
| pair REJECTED | 80 | 80 |

noFC removes 1748 EXACT_ID accepts, of which 853 return as probabilistic accepts, so it is a partial removal. Join the two runs on mentionId, not researcherId or decisionId.

## Flagged

1. Behaviour change outside the literal order: ResolutionRun de-duplicates input mention ids (first kept, counted in `mentions_duplicate_inputs`). Real inputs had 0 duplicates. Needs confirmation.
2. A rejected or contradicted pair sharing an ORCID would give both mentions the same `orcid:` id; untested on real data.
3. Not observed: byte-identity of default decisions against Phase 5 HEAD output.
4. Docs text for documentation-engineer is in the agent's report (entity-resolution.md sections 2, 9, 12).
5. All outputs conditional on `er-researcher-v1`, unvalidated; F-B, F-C, F-F open.
