# ScholarChain final report

Stage S19, documentation-engineer, written 2026-11-23 for the 2026-11-25 deadline. Repository HEAD when written: `7c7e0b5b59b93519def624a00c9556a135b1b7b4`; the Phase 17 documents were committed afterwards as `8589c15528a2d759dfa1d5fd22b6d4583d286c32` (update 2026-11-28, docs-only diff, see [`release-manifest.md`](release-manifest.md) section 1; no tag existed then). Update 2026-11-29: later commits `7c3b067` (docs only) and `d4040740d0c3ee084a7c2b0541c70c29c454298a` (one test file changed) exist; the clean-clone full check failed on both (section 11). Update 2026-11-29 (later): `e9dc17c` and `7d9ef05` (docs only) and `1ea04e3aa6def473ac6e5bac16d4362fa2dad725` (a second test fix, the tested commit) followed; the third clean-clone full check, at `1ea04e3`, PASSED with caveats (sections 10 and 11). History: the tag was first local and pointed at `7d9ef05`, and the Phase 16 decision record said the branch was local only and never pushed. Update 2026-11-29 (OBSERVED by the orchestrator): `git push origin phase-13 refs/tags/phase-17-final` succeeded; `phase-13` moved `50c94ec` to `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`; tag `phase-17-final` is on origin and `git rev-parse phase-17-final^{commit}` and `git ls-remote origin` show `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`; the GitHub repository was PRIVATE when first pushed. Update 2026-11-29 (later): the repository is now PUBLIC (OBSERVED by the orchestrator, `gh repo view tan-nguyen-git/scholar_chain --json visibility`); the human changed the visibility as the way to give the instructor access (RELAYED; no collaborator invite, no instructor username recorded). The instructor has NOT confirmed access. A public repository is world-readable; the documented secrets policy says no secret values are in it (policy, not a verified scan). Update 2026-11-29 (OBSERVED by the orchestrator, `git ls-remote origin`): the human force-moved the tag from `7acdbf8` to `6f1571869450cea64f4d478f7d8ab28b7c6e0f63` (commit "phase-17: record the push of phase-13 and phase-17-final, fix tag target wording"), locally and on origin; branch `phase-13` on origin is at the same hash. The human performed the force update; force-push is denied to agents. Tag history: `7d9ef05`, `7acdbf8`, `6f15718`. The tag target contains the repair-round documentation edits. This documentation edit commit follows the tag, so the tag will sit one docs-only commit behind the branch head; read the final commit hash with `git rev-parse phase-13`. This file lives under `docs/` by human decision 1 of Phase 17 (`docs/agent-runs/phase-17/work-order.md`), not at the spec path `reports/final-report.md`, because `reports/**` (other) has no owner in `docs/agents.md` section 3.

How to read it. Every claim names its source. Words used: OBSERVED (an output was seen and is quoted in the source), RELAYED (told by the human, not read in a file), COMPUTED (arithmetic from stated values), ASSUMED or INFERRED (reasoning, not seen), UNVERIFIED, NOT RUN. Observed output and assumptions are kept apart on purpose. Results that did not happen are listed as not happened (section 11). I made no new measurement for this report and ran no cloud command.

Student identity: the repository README records the GitHub handle `tan-nguyen-git` as the identity, by the human's decision of 2026-11-11; no name or university e-mail is recorded in the repository files I read. The human adds them if the course requires them.

## 1. Problem and motivation

Researchers appear in publication records under many name variants, and the collaboration structure is spread across millions of records. ScholarChain turns raw publication records into a temporal coauthorship graph with resolved researcher identities, then answers collaboration questions where each answer carries an auditable evidence path back to source records and to the pipeline run that produced it (`CLAUDE.md` and the README, section 1).

Motivation, as the course project defines it: exercise Hadoop MapReduce, Spark, AWS storage services and a Graph-RAG runtime in one pipeline, under a USD 25 total spend cap and a 2026-11-25 deadline, with the whole system built by a constrained team of Claude Code subagents under human-ratified rules.

## 2. Architecture

From `CLAUDE.md` (quoted, not restated as a rule): Hadoop MapReduce on Amazon EMR parses and normalizes scholarly publication records. Entity resolution links researcher name variants to canonical identities. Spark on EMR builds a temporal coauthorship graph and its analytics. Storage adapters load Amazon S3, Neptune, DynamoDB and S3 Vectors. A Graph-RAG runtime answers collaboration questions with auditable evidence paths, exposed as independently scalable RESTful microservices.

Module boundaries are the table in `CLAUDE.md`: `core` depends on nothing; `hadoop`, `entityResolution`, `sparkAnalytics`, `storage` and `rag` depend on `core` only; `services` is the only composition root (core, storage, rag); `crossModuleTests` and `datasetValidation` are test-only. Spark consumes Hadoop outputs as files under contracts in `core`. `rag` reaches storage only through ports in `core`.

Data flow, as documented in the module guides ([`hadoop-jobs.md`](hadoop-jobs.md), [`entity-resolution.md`](entity-resolution.md), [`spark-jobs.md`](spark-jobs.md), [`storage.md`](storage.md), [`embeddings.md`](embeddings.md), [`runtime-agents.md`](runtime-agents.md), [`services.md`](services.md)): DBLP records (plus bounded DOI-driven subsets of OpenAlex, Crossref and ORCID) go through MapReduce normalization, entity resolution, Spark graph construction and analytics, then loaders write S3, DynamoDB and S3 Vectors, and the runtime plans a query, retrieves from graph and vector stores, fuses evidence, synthesizes and verifies claims. Build-time and runtime diagrams, data lineage, the threat model and the service limits are in [`architecture.md`](architecture.md), [`data-lineage.md`](data-lineage.md), [`threat-model.md`](threat-model.md) and [`service-limits.md`](service-limits.md), written in the same Phase 17 by other documentation tasks (existence checked, content not reviewed by this report).

Infrastructure is Terraform under `infra/terraform` (one approved environment, `course`, Region us-east-2); see [`infrastructure.md`](infrastructure.md) and the runbook [`runbook.md`](runbook.md).

## 3. Implementation

What exists, with sources.

- Phases 0 to 16 are committed as local commits on branch `phase-13` (`git log` subjects `phase-NN: ...`). Phase 16 work is `ecbbedb`, its records `c5d9437` and `7c7e0b5`. Phase 15 is a series ending in `c7e5dc2`, records in `2f268b0`.
- Services: ten routes (`/healthz`, `/readyz`, `/metrics`, `POST /v1/query`, job status and result, evidence, graph node, graph neighbors, explain), bearer-token scopes, idempotency, job lifecycle ([`services.md`](services.md) sections 2 to 13).
- Real data: DBLP release 2026-11-01 cohorts of 1,000, 10,000 and 50,000 works (`datasets/scale-cohorts/dblp-2026-11-01/`). The cloud service of 2026-11-18 served a baked export, single replica, without Neptune or DynamoDB adapters in the service (project memory note, route a; `cloud-run-2026-11-18.md` shows the service reading an export). It answered one real query (section 6).
- Hosted providers: Anthropic `claude-haiku-5-5` and Voyage `voyage-4-lite` (dimension 256) instead of Bedrock, by human decision (project memory, ledger rows).
- Neptune: the adapter and its openCypher statements exist, but no Neptune cluster is recorded as running in Phase 15 (a read-only check on 2026-11-16 found none; the cost ledger), and the openCypher test "never run on a real engine" is a documented residual accepted by the human (`agent-runs/phase-15/human-decision.md`). So Neptune loading is NOT demonstrated against a real engine.
- Optional OpenSearch: NOT implemented, by human decision 6 ("not justified by a measured need", [`storage.md`](storage.md) section 1.2).
- Hadoop MapReduce on EMR: I found no record of a MapReduce job completing on EMR. The cloud windows were Spark. A real-data local pipeline run is recorded by commit `8326c05`. UNVERIFIED whether any cloud MapReduce run exists beyond the files I read.
- Work (publication) resolution beyond exact identifiers: NOT IMPLEMENTED ([`phase-16-evaluation.md`](phase-16-evaluation.md) section 1.2).
- Latest full check (2026-11-29, test-engineer, logs read by documentation-engineer): fresh clone at `1ea04e3`, `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=1ea04e3aa6def473ac6e5bac16d4362fa2dad725 tree=clean`; nine `Tests:` lines 1236, 149, 108, 76, 438, 335, 231, 711, 44 = 3328 succeeded (my sum), 0 failed, 64 canceled; script tests `passed=95 failed=0 skipped=1`; tfsec 0 high, 17 results; sbt `Total time: 1043 s`. A human-authorized override of rule 1 of `docs/agents.md` section 16 (RELAYED). The 64 cancels include the 8 ORCID-dependent `datasetValidation` tests, so ORCID sample content and the ORCID DOI enrichment path are not verified by this run ([`release-manifest.md`](release-manifest.md) section 12).
- Test counts of the earlier dirty-tree run (caveat, 2026-11-29: this is the only green DIRTY-TREE full check, at `7c7e0b5`; two earlier clean-clone runs at `7c3b067` and `d404074` FAILED, exit 5, and the third at `1ea04e3` passed as described in the previous bullet; see [`release-manifest.md`](release-manifest.md) section 12; the green count depends on git-ignored sample data): the dirty-tree `scripts/check.sh` is the Phase 17 run by test-engineer, 2026-11-23: `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=7c7e0b5b59b93519def624a00c9556a135b1b7b4 tree=dirty`, nine `Tests:` lines succeeded 1236, 150, 108, 76, 456, 335, 237, 738, 52 (sum 3388), 0 failed, 4 canceled, script tests passed=96 failed=0, tfsec 0 high and 17 non-high ([`release-manifest.md`](release-manifest.md) section 8). Superseded: the Phase 16 second run (same per-project totals, `sha=2f268b0...`) and the Phase 15 run (3379 succeeded, [`evaluation.md`](evaluation.md) section 7). Of the clean-checkout runs, the first two failed and the third passed (see the previous bullet).

## 4. Agentic workflow

The main Claude Code session is the orchestrator; 18 subagents (`.claude/agents/`, 18 files counted by `ls`) each own one artifact class, mapped to stages S00 to S21 in `docs/agents.md` sections 3 and 6. The rules (one writer per artifact, reviewers never write, hooks, ratification and session restart, one full `sbt check` per phase, escalation, floor invariants) are in [`../CLAUDE.md`](../CLAUDE.md) and [`agents.md`](agents.md); this report does not restate them. Phase evidence is under [`agent-runs/`](agent-runs/) (phases 00 to 17), with the format in [`agent-runs/README.md`](agent-runs/README.md).

Measured over the records ([`evaluation.md`](evaluation.md) section 6, from [`phase-16-factory-metrics-v1.md`](../reports/experiments/phase-16-factory-metrics-v1.md)): 204 saved agent reports (self-reported STATUS: COMPLETE 147, PASS 1, BLOCKED-ON 18, FAILED 3, UNPARSED 35; sum 204); 54 code-reviewer reports with a verdict line parsed (the raw run's `reviewer_reports: 59` counts 54 such reports plus 5 `review-findings.md` fallback files, see [`phase-16-evaluation.md`](phase-16-evaluation.md) section 6.1) (APPROVE 10, APPROVE WITH FINDINGS 18, REJECT 11, REQUEST_CHANGES 14); 448 reviewer findings parsed, including 2 blocker or critical (one finding counted in two reports); 36 curated hook events of which 29 are false positives and 0 are organic events that stopped a demonstrably unsafe action. First-pass acceptance by agent is UNKNOWN as a rate; the proxies are 60.9 percent and 45.3 percent. All 78 commits at the time of measurement were authored by one person, so authorship cannot separate agent from human work. The factory-metrics report names the safety-relevant items the reviews caught: an ORCID data-rights blocker (Phase 3), the ClaimVerifier passing unsupported claims as verified (Phase 9), a major permission loosening in `.claude/settings.local.json` (Phase 11) and two major IAM findings (Phase 12) (`reports/experiments/phase-16-factory-metrics-v1.md` line 113; the report's own conclusion at line 134 is that the reviewer was the control that caught the serious items).

What did not work well, from the same sources: hook text matching refused harmless commands (section 14 of `docs/agents.md` lists the observed cases), the sbt `runMain` printed success after an out-of-memory error, and several records are missing (Phase 4 and Phase 15 reports, Phase 15 review text).

Two sessions used non-roster takeovers (Phase 3 and Phase 6 were partly done by non-roster takeover sessions, per the factory-metrics report).

## 5. Experiments

Experiment manifests are in [`../experiments/manifests/`](../experiments/manifests/); results in [`../reports/experiments/`](../reports/experiments/); raw data in [`../experiments/raw/`](../experiments/raw/). Full tables, uncertainty and threats are in [`evaluation.md`](evaluation.md).

| Experiment | Status | Result file |
|---|---|---|
| exp-b Stage 0 smoke (EMR Spark, 10k) | Run: 3 attempts across 3 windows, C succeeded | [`exp-b-stage0-smoke-results-v1.md`](../reports/experiments/exp-b-stage0-smoke-results-v1.md) |
| exp-b scaled window (managed scaling 1 to 3) | Run: no scale-out observed | [`exp-b-scaled-window-results-v1.md`](../reports/experiments/exp-b-scaled-window-results-v1.md) |
| exp-b concurrent window (3 concurrent 10k jobs) | Run: scale-out and scale-in observed, n = 1 | [`exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) |
| exp-c local scalability | Run: 13 valid runs | [`exp-c-local-scalability-results-v1.md`](../reports/experiments/exp-c-local-scalability-results-v1.md) |
| Phase 16 groups 1, 2, 6, 7 | Run offline | `phase-16-er-gold-results-v1.md`, `phase-16-er-graph-results-v1.md`, `phase-16-factory-metrics-v1.md` in the same directory |
| exp-a baseline, exp-d query load (cloud and local), exp-f failure recovery | NOT RUN (`authored_not_approved_not_run`) | none |
| Phase 16 groups 3, 4 (retrieval, answer quality) | NOT RUN | benchmark only |

## 6. Results

All figures are copied from the sources in section 5. Interpretation is labelled.

- Entity resolution (OBSERVED, with limits): on 165 evaluated pairs, tp 59, fp 0, fn 15, tn 42, precision 1.0, recall 0.7973, F1 0.8872, coverage 0.6121. The 168 labels are model-suggested and human-reviewed, not independent; the sample is stratified and below the spec minimum of 200; adjudication was a stub that abstains. Do not read precision 1.0 as an accuracy claim.
- Graph correctness (OBSERVED on fixtures): 190 graph-related tests passed; known-graph benchmark 39 of 39, DBLP 1,000-work benchmark 14 of 14; all violation counters 0 on a 27-mention fixture. No real-data duplicate, orphan or edge-support rate was measured.
- Elasticity (OBSERVED, n = 1): in the concurrent window core nodes went from 1 to 3 (added nodes Ready 01:17:44 and 01:18:14 on 2026-11-21 UTC) and back to 1 after the last step; all three jobs COMPLETED; outputs equal apart from float rounding (max relative difference 2.17E-15). The scaled window with the same policy showed no scale-out. The cause of the scale-out is not shown (INFERRED only).
- Local scalability (OBSERVED): the 10k Spark job's wall time fell from 660.5 s at N=1 to 420.5 s at N=4 and did not improve beyond that (435.0 s at N=8, 473.5 s at N=14), on one laptop, 1 to 2 runs per cell.
- Deployed service (OBSERVED once, 2026-11-18): a single task answered `POST /v1/query` ("How many coauthors does Jiawei Han 0001 have?") with outcome ANSWERED, 3 claims VERIFIED, 9 distinct coauthors in window 2015 to 2025, 13,813 ms for that request ([`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md)). The correctness of the 9 against DBLP was not checked. The task ran about 5 minutes (computed).
- Real embedding and retrieval (OBSERVED, human-run): 2,241 vectors in total after the capped run, 5 hits for one query, relevance not evaluated.
- Latency distribution, throughput under load, retrieval quality and answer quality: NOT MEASURED.

## 7. Costs

Cap: USD 25 total, counting usage covered by credits (professor's reply, [`agent-runs/phase-15/cost-ledger.md`](agent-runs/phase-15/cost-ledger.md), "Rule that applies"). No agent observed a billing page. Computed and billed figures are kept separate.

Billed or console readings (RELAYED by the human from screenshots, 2026-11-23; before-or-after credits UNCONFIRMED):

| Item | Reading |
|---|---|
| AWS month to date | USD 5.62: EC2 Compute 2.85, S3 0.83, Elastic MapReduce 0.61, VPC 0.38, Secrets Manager 0.28, Others 0.67 (the lines add to 5.62) |
| Anthropic this month | USD 0.02 |
| Voyage | free (usage page 2026-11-17: 455,632 tokens of a 200,000,000 free allowance) |
| Combined | USD 5.64 against the cap of USD 25. The human states this is the final total since the first deploy and that all spend was in November (RELAYED). Reconciling any earlier month remains open (human decision file, pending item a) |

Computed from ASSUMED list prices, not bills ([`exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) section 9 and the other result files):

| Experiment | Computed cost |
|---|---|
| Concurrent window | about USD 1.58 to 1.85 (1.68 to 1.95 with the 0.10 allowance), against stop 2.80 and ceiling 3.50 |
| Scaled window | about USD 0.58 to 0.61 before allowance, up to about 0.76, against stop 1.70 and ceiling 2.00 |
| Stage 0 smoke windows, cumulative from the first apply of 2026-11-19 | about USD 2.0. WEAK SOURCE: this figure comes from an orchestrator brief, not from a ledger line, bill or result file, and I found no computation for it in the files I read. Treat it as an unverified estimate; the window B share of about 0.5 is the arithmetic of the cited source only |
| First Anthropic call | USD 0.000087 computed from 184 input and 137 output tokens at list prices of USD 0.10 and 0.50 per MTok |

Largest cost drivers: by the console breakdown, EC2 compute (2.85) and S3 (0.83) lead; EMR itself is listed at 0.61. The concurrent window's computed cost of about 1.58 to 1.85 and the console difference since 2026-11-21 (about 2.13) are close; the remaining about 0.3 is INFERRED to be ordinary daily charges (ledger, not verified). Note that the sum of the computed windows is not a reconciled project total: the two baselines in the concurrent report cannot be reconciled (RELAYED, [`phase-16-evaluation.md`](phase-16-evaluation.md) section 5.2). The EMR interface endpoint kept billing until the human removed it in teardown (`run-bounded-pipeline.sh` cost reminder; runbook section 8). Phase 16 spend was USD 0 per the orchestrator brief, not ledger-confirmed.

## 8. Failures

Kept, not hidden. Full detail: [`emr-elasticity-attempt-2026-11.md`](emr-elasticity-attempt-2026-11.md) and [`runbook.md`](runbook.md) section 5.

- Six Terraform-created EMR clusters ended `TERMINATED_WITH_ERRORS` within about 30 to 50 s before the cluster tag required by the v2 managed policy was added. No node ever existed in those attempts. Cause strongly supported, not proven.
- Further launch failures: invalid application `Hadoop` for `emr-spark-8.1.0`; missing security group egress rules; managed scaling with max equal to min; a non-existent `aws emr list-instance-groups` call in the bounded-pipeline script.
- Spark windows 1 and 2 failed: no logs reached S3 in the first, and a driver out-of-memory from unbounded plan growth in the second. A code fix and a local reproduction followed; window 3 completed. One run.
- Phase 16 group 1: v1 and v2 runs failed with out-of-memory while sbt printed success, three times. Kept as superseded results.
- First Phase 16 full check failed (1 of 738 cross-module tests, intermittent); second passed after a test-side repair. The race is not diagnosed.
- An earlier claim that an AWS Organizations policy denied EMR was RETRACTED on 2026-11-20 (the policy simulator had been run without the Region context, `docs/agents.md` section 8).
- Hook false positives: 29 of 36 curated hook events. Two agents' steps had to be run by the human.
- Not an agent failure but a data point: the human had to re-export credentials in new terminal tabs, and two runs stopped at preflight.
- Control gap disclosed in `docs/agents.md` section 14: a recursive grep under `infra/terraform` once displayed an account number; not reproduced.

## 9. Lessons

From the sources, labelled as their authors' lessons:

1. Read the vendor documentation of managed policies at the first "insufficient permissions" error before CloudTrail and simulator work (EMR attempt report, section 16).
2. Cluster logs must reach S3 and the first run must confirm it. A run that leaves no logs cannot be diagnosed.
3. Cut lineage on iterative Spark jobs and add a plan-size test. Event logging and plan strings are a driver hazard.
4. Reproduce locally when possible; the local reproduction found a cause two cloud windows did not.
5. A simulator result without the real call's context proves nothing.
6. Check every CLI command a script calls.
7. A long `runMain` must be judged by its log and output file, not `EXIT=0`.
8. Labels written by the system's own model are circular; independent annotation is needed for an accuracy claim (Phase 16).
9. Pre-register manifests before running; the one manifest written after its runs carries a disclosure.
10. A hook block is evidence to report, not to rephrase (`docs/agents.md` section 16 rule 4).

## 10. Limitations

- All cloud results are n = 1 windows. No repetition, no variance.
- No latency percentiles and no load test. Service and elasticity of the request path are untested.
- ER labels are model-suggested, human-reviewed; n = 165 below the spec minimum; stub adjudication.
- No retrieval or answer-quality evaluation. The benchmark labels are rule-derived and not independently reviewed.
- Neptune never ran on a real engine; OpenSearch not implemented; work resolution not implemented.
- The deployed service of 2026-11-18 served a baked export from one task with HTTP on a non-loopback address, no TLS, and was torn down after about 5 minutes. It is not a deployed, standing service now (`services_desired_count` returned to 0).
- Costs are computed from assumed prices; the billed figure's credit status is unconfirmed.
- The scripts were checked offline plus use evidence; their cloud behaviour has no independent review (`docs/agents.md` section 8 risks R2 and R9).
- Phase 16 evidence was produced on a dirty tree. The Phase 17 clean-checkout results are two FAILED runs (a fresh clone did not pass the full check without git-ignored sample data) and then a third run that PASSED at `1ea04e3` after the 8 ORCID-dependent `datasetValidation` tests were changed to cancel when the data are absent ([`release-manifest.md`](release-manifest.md) section 12). The pass depends on 64 canceled tests, so the tracked repository is still not self-sufficient for full test coverage.
- No demonstration video exists ([`demo-script.md`](demo-script.md)). Update 2026-11-30: a video now exists, "ScholarChain demo final", at https://www.youtube.com/watch?v=dB-O5cd6D6s (OBSERVED by the orchestrator: the oEmbed endpoint returned the title; link only; audio and narration UNVERIFIED by any agent).

## 11. Spec gates and deliverables not met in this scope

Phase 17 scope was offline only (human decision 2). The following spec items are NOT MET or NOT RUN and are not claimed anywhere in this report:

| Spec item | Status |
|---|---|
| `sbt clean check` from a clean checkout | MET WITH CAVEATS (updated 2026-11-29). The third fresh-clone run of `scripts/check.sh` PASSED at `1ea04e3`: `OK exit=0`, tree clean, 3328 succeeded, 0 failed, 64 canceled, script tests 95/0/1. The pass rests on 8 ORCID-dependent `datasetValidation` tests, the ORCID DOI enrichment test and other data-dependent tests canceling in a clone: ORCID sample content and the ORCID enrichment path are verified only where the git-ignored files exist. It ran as `scripts/check.sh` (one `sbt --batch check` inside), as a human-authorized override of rule 1 (RELAYED). History kept below: before that, two fresh-clone runs of `scripts/check.sh` FAILED (2026-11-29 UTC): at `7c3b067` `FAIL exit=5 failed_gates=1` (1 test failed, 55 canceled), at `d4040740d0c3ee084a7c2b0541c70c29c454298a` `FAIL exit=5 failed_gates=1` (8 tests failed in `datasetValidation`, 56 canceled). Both rest on git-ignored input data (ORCID payloads, `.gitignore` line 28; the Phase 6 to 8 exports) that a clone lacks. The only green full check (exit 0, 3388 succeeded, 0 failed, 4 canceled) ran on a dirty tree at `7c7e0b5`; tests changed afterwards at `d404074`. Human decision (RELAYED 2026-11-29): accept and document, then (RELAYED, later) a test-side repair and a third run. Details and how to reproduce the green check: [`release-manifest.md`](release-manifest.md) section 12 |
| Archived Terraform plan matches the deployed environment | NOT VERIFIED in Phase 17 (no successful `plan.sh` run; one refused non-executor invocation, `./scripts/plan.sh --help`, exit 2, argument-parse refusal, no cloud effect visible in the output, see [`runbook.md`](runbook.md) section 1.1) |
| README commands replayed | PARTIAL: offline commands replayed, sbt, Docker, cloud and network commands NOT REPLAYED ([`../README.md`](../README.md) section 5) |
| Bounded pipeline rerun | NOT RUN (offline scope) |
| Cleanup script rehearsed in a safe environment | NOT RUN |
| D15 experiment package | Deliverable PARTIAL. Sub-items NOT MET: derived plots, load generators and raw load metrics (no plots, no load-test results); exp-d and exp-f never executed ([`deliverable-index.md`](deliverable-index.md) D15) |
| D19 demonstration video | NOT MET, no video exists (the human's emulator video and D19 questions are pending, `agent-runs/phase-15/human-decision.md` item b). Update 2026-11-30: a video exists, link only: https://www.youtube.com/watch?v=dB-O5cd6D6s ; about 9 min 41 s; audio and narration UNVERIFIED by any agent; the earlier cell is kept as written |
| D20 resource inventory before and after cleanup | PARTIAL (update 2026-11-30): a before-state inventory exists in [`d20-cleanup-inventory.md`](d20-cleanup-inventory.md); no cleanup was run and no after-state inventory exists. Earlier text: NOT MET, no such record exists in the files I read |
| Final reviewer APPROVE | NOT MET: second pass APPROVE WITH FINDINGS (findings 1-3 repaired in round 2, repairs not re-reviewed); no unqualified APPROVE |
| Release manifest | WRITTEN with gaps: [`release-manifest.md`](release-manifest.md). Several fields are NOT AVAILABLE or UNVERIFIED there, so "complete" is not claimed |

## 12. Sources

[`evaluation.md`](evaluation.md), [`phase-16-evaluation.md`](phase-16-evaluation.md), [`runbook.md`](runbook.md), [`infrastructure.md`](infrastructure.md), [`emr-elasticity-attempt-2026-11.md`](emr-elasticity-attempt-2026-11.md), [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md), [`agent-runs/phase-15/cost-ledger.md`](agent-runs/phase-15/cost-ledger.md), [`agent-runs/phase-15/human-decision.md`](agent-runs/phase-15/human-decision.md), [`agent-runs/phase-16/human-decision.md`](agent-runs/phase-16/human-decision.md), [`agents.md`](agents.md), the result reports under [`../reports/experiments/`](../reports/experiments/), and the deployment plan records under [`../reports/deployments/`](../reports/deployments/).
