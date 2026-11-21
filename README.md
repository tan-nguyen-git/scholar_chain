# ScholarChain

Student: tan-nguyen-git (GitHub handle; repository https://github.com/tan-nguyen-git/scholar_chain)

ScholarChain is a Scala 3, Hadoop, Spark, AWS and Graph-RAG course project about scholarly collaboration. It was built by a team of Claude Code subagents working under human-ratified rules, and every phase left evidence under [`docs/agent-runs/`](docs/agent-runs/).

| Field | Value |
|---|---|
| Update 2026-11-13 (Phase 12 repair 4, C-9) | Phase 11 IS COMMITTED: `7e07e10` (`phase-11: adversarial tests, repairs and full repository review`) and `d2a5f8c` (`phase-11: record commit hash`), the current HEAD (`git log --oneline`, observed 2026-11-13). Where the rows and notes below say Phase 11 is "uncommitted", "in progress" or "untracked", they describe 2026-11-11 and are superseded by this row. `docs/agent-runs/tool-versions.md` and `provenance-ledger.md` are tracked (`git ls-files`, observed) and both show as modified. Phase 12 (Terraform and scripts) is UNCOMMITTED: `git status --short` prints ` M .gitignore`, ` M README.md`, ` M docs/agent-runs/provenance-ledger.md`, ` M docs/agent-runs/tool-versions.md`, `?? docs/agent-runs/phase-12/`, `?? docs/infrastructure.md`, `?? infra/`, `?? scripts/`. |
| README status | DRAFT, written 2026-11-11 by `documentation-engineer` (stage S19), updated 2026-11-11 for Phase 11 (step g). Phase 17 replaces it with the final version. |
| Repository state described | branch `main` at `5a6f4cc` (`docs: root README, spec-named agent-run evidence, Phase 11 prompt`), the first commit that contains this README. Its code equals `f55d39d` (`phase-10: record commit hash`): `git show --stat 5a6f4cc` lists only `README.md` and files under `docs/agent-runs/` (observed). The Phase 10 implementation commit is `52eaa35`. **Phase 11 work in the working tree is still UNCOMMITTED, and the human gate is open. The Phase 11 full `sbt check` has passed** on that uncommitted tree (section 2). |
| Student or team identity | GitHub handle only: `tan-nguyen-git` (human decision, 2026-11-11). The human chose not to add a name or ID. If the course requires one, the human adds it (spec line 2981). |
| Submitted tag | None yet. `git tag` printed nothing on 2026-11-11. |

How to read this file:

- **Observed** means the author ran the command on 2026-11-11 and saw the output quoted here.
- **Recorded** means the fact is quoted from a committed file or log, and the source is named.
- **Not replayed by the author** means the command exists in the repository, but the author did not run it.
- **UNVERIFIED** means nobody in the record has observed it.

The author ran no `sbt` command, no test, no hook probe, and no cloud command (see [How this README was produced](#how-this-readme-was-produced)).

## Contents

1. [Project summary](#1-project-summary)
2. [Current status](#2-current-status)
3. [Toolchain](#3-toolchain)
4. [Build and test commands](#4-build-and-test-commands)
5. [Reproducing the agentic workflow](#reproducing-the-agentic-workflow)
6. [Bounded reproduction exercise](#6-bounded-reproduction-exercise-no-cloud-access)
7. [Agent catalog](#7-agent-catalog)
8. [Evidence map](#8-evidence-map-docsagent-runs)
9. [Submission items and their status](#9-submission-items-and-their-status)
10. [Reference documents](#10-reference-documents)
11. [Safety floor and secrets](#11-safety-floor-and-secrets)
12. [Known limitations](#12-known-limitations)
13. [How this README was produced](#how-this-readme-was-produced)

## 1. Project summary

**Problem.** Researchers appear in publication records under many name variants, and the collaboration structure between them is spread over millions of records. ScholarChain turns raw publication records into a temporal coauthorship graph with resolved researcher identities, then answers collaboration questions. Each answer carries an auditable evidence path back to the source records and the pipeline run that produced them.

A question goes to the REST service as `POST /v1/query`. The request body below is quoted from [`modules/services/src/test/resources/examples/query-request.json`](modules/services/src/test/resources/examples/query-request.json). The route table, the response examples and the bearer-token scopes are in [`docs/services.md`](docs/services.md), sections 2, 7 and 15. The service has run only locally, with local in-memory stores: in tests, and in Phase 13 (uncommitted) in a local container published on the host loopback, which passed 11 smoke checks in two runs, the second after repair round 1 (`target/phase13-logs/smoke-local-3.log` and `smoke-local-4.log`, line 49 of each, git-ignored; [`docs/services.md`](docs/services.md) section 14).

```json
{
  "question": "How many coauthors does Ada Lovelace have?",
  "mode": "AUTO"
}
```

**Architecture.** The architecture paragraph below is quoted from [`CLAUDE.md`](CLAUDE.md):

> Hadoop MapReduce on Amazon EMR parses and normalizes scholarly publication records. Entity resolution links researcher name variants to canonical identities. Spark on EMR builds a temporal coauthorship graph and its analytics. Storage adapters load Amazon S3, Neptune, DynamoDB, and S3 Vectors. A Graph-RAG runtime answers collaboration questions with auditable evidence paths, exposed as independently scalable RESTful microservices.

The data sources are DBLP, plus bounded DOI-driven subsets of OpenAlex, Crossref and ORCID. These subsets follow the professor's clarification recorded in [`docs/agent-runs/phase-03/professor-clarification-work-order.md`](docs/agent-runs/phase-03/professor-clarification-work-order.md). The dataset manifest is [`datasets/dataset-manifest.yaml`](datasets/dataset-manifest.yaml).

The rest of this section describes the target architecture. Section 2 says which parts exist and which parts ran.

**Agentic workflow.** The main Claude Code session is the orchestrator. It routes each lifecycle stage (S00 to S21) to exactly one of 18 subagents, defined under [`.claude/agents/`](.claude/agents/). Each artifact has one writer. Reviewers have no write tools. Hooks enforce the dangerous-command guard, write scope, formatting, and the test-stop rule. Constitutional files change only after human ratification and a session restart. One phase uses one fresh session and normally one commit, and its evidence is saved under `docs/agent-runs/phase-NN/`. The rules are in [`CLAUDE.md`](CLAUDE.md) and [`docs/agents.md`](docs/agents.md), and this README does not restate them.

**Module and dependency table.** Quoted from [`CLAUDE.md`](CLAUDE.md), section "Module dependency boundaries":

| sbt project | Source root | May depend on |
|---|---|---|
| core | modules/core | nothing in ScholarChain |
| hadoop | modules/hadoop | core |
| entityResolution | modules/entity-resolution | core |
| sparkAnalytics | modules/spark | core |
| storage | modules/storage | core |
| rag | modules/rag | core |
| services | modules/services | core, storage, rag |
| crossModuleTests | tests | core, hadoop, entityResolution, sparkAnalytics, storage, rag, services, in test scope only |
| datasetValidation | datasets/validation | core, in test scope only |

## 2. Current status

**Done (recorded).** Phases 0 to 10 of the specification are implemented and committed, ending at the Phase 10 implementation commit `52eaa35` and its hash-record commit `f55d39d`. Sources: [`docs/agent-runs/phase-10/commit.md`](docs/agent-runs/phase-10/commit.md) and `git log` (observed). The per-phase hashes are in [section 8](#8-evidence-map-docsagent-runs).

**Latest full check (Observed, updated 2026-11-18, Phase 15).** `scripts/check.sh` finished on commit `0feb5ae7f311153dd35511b018d18bd998ac6ce9` with a clean tree: `target/phase15-logs/check-12.log` line 56 reads `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=0feb5ae7f311153dd35511b018d18bd998ac6ce9 tree=clean` and the last line is `EXIT=0`. The log shows `SCRIPT-TESTS RESULT passed=96 failed=0 skipped=0` and nine `Tests:` lines with 0 failed, 4 canceled (the same 4 AWS-gated storage tests as before; the cancel reason was not read, so "AWS-gated" is an INFERENCE). Any commit after `0feb5ae` makes this result stale for a new HEAD: it proves nothing about later commits until the check is run again. The log is untracked under `target/`.

**Phase 15 cloud run (Reported by the orchestrator from terminal output, 2026-11-18; not independently verified).** The record, with its limits, is [`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md).

**Phase 15 EMR (Reported by the orchestrator, 2026-11-19; not independently verified).** The Stage 0 smoke of the cloud experiment succeeded on the third Spark window: the 10k Spark job completed on EMR (step COMPLETED after about 37 minutes, 259 tables, equal to the local output after run-id normalisation, commit `a6cc5fb`). Before that, six launch failures and two failed Spark windows were diagnosed and repaired. The scaled window then ran on 2026-11-20 UTC (OBSERVED in `experiments/raw/exp-b-scaled/`, summary in [`reports/experiments/exp-b-scaled-window-results-v1.md`](reports/experiments/exp-b-scaled-window-results-v1.md)): the step COMPLETED in 2,228 s against 2,246.7 s for the fixed baseline, but the cluster kept ONE core node throughout, so there was no scale-out. That window showed no scale-out. A later concurrent-jobs window (design C, 2026-11-21 UTC, one window, n = 1; report [`reports/experiments/exp-b-concurrent-window-results-v1.md`](reports/experiments/exp-b-concurrent-window-results-v1.md), raw [`experiments/raw/exp-b-concurrent/`](experiments/raw/exp-b-concurrent/), record [`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md) section 19) ran three 10k Spark jobs on one cluster with managed scaling 1 to 3 core nodes and step concurrency 3: all three steps COMPLETED (259 tables each), core nodes went from 1 to 3 (Ready 01:17:44Z and 01:18:14Z) and back to 1 at 02:14:17.6Z (OBSERVED), classified SUCCESS by the pre-registered rule. All three outputs equal the local reference under the pre-registered comparison rule except 10, 2 and 10 `temporal-summary` tables that differ only in float digits (max relative difference 2.17E-15); this does not prove bitwise determinism. The cause of the scale-out and whether managed scaling made the scale-in are INFERRED only, there is no speedup claim, and the cost is COMPUTED from ASSUMED list prices (about USD 1.58 to 1.85, not a bill; a billing re-read is pending). Several deviations are recorded in the section (J3 started about 395 s after J2, time stop not enforced by a person, two accepted apply extras). Earlier text of this paragraph: the scaled window left cloud elasticity not demonstrated, and its cause is not established. The 50k cloud run was NOT run. The instructor's question about a changing workload is pending (relayed). The local scalability campaign is scalability on one machine, not elasticity. An earlier claim that AWS Organizations blocked EMR was wrong and is retracted. The full `scripts/check.sh` (9 gates) passed on the working tree that was committed as `a6cc5fb` (`exit=0`, 0 blocking failures, sbt check 3,379 tests passed, 0 failed, 4 canceled with the cause not investigated, script tests 96 passed). It ran on an uncommitted tree (`tree=dirty`, HEAD `3610f6d`), so the pass is not tied to a commit hash (`target/phase15-logs/check-final/`, git-ignored). Cost is computed from unverified list prices. Record: [`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md); infrastructure: [`docs/infrastructure.md`](docs/infrastructure.md) section 15.

**Phase 11 in progress (recorded, 2026-11-11; uncommitted).** Phase 11 is the adversarial testing and full repository review phase. Its evidence is under [`docs/agent-runs/phase-11/`](docs/agent-runs/phase-11/) (ledger [`STATE.md`](docs/agent-runs/phase-11/STATE.md), `briefs/`, `reports/`), and its test and coverage report is [`docs/adversarial-testing.md`](docs/adversarial-testing.md). In short:

- Step a added 40 adversarial tests; 5 failed on purpose and exposed production defects D1 to D4 (`target/phase11-logs/crossmodule-step-a.log` line 992: `Tests: succeeded 688, failed 5`).
- Six read-only review passes A to F found 2 MAJOR and 11 MEDIUM findings ([STATE.md](docs/agent-runs/phase-11/STATE.md), "Step b consolidated"). Under human decision 13 the owners repaired A-1, A-2, A-4, B1, B2, C2, C3, D1 with D-1 and E1, D2, D-3, D3 and D4 with C1, and flagged (did not prevent) A-3; F-1, a local permission file, is the human's own action (decision 10, not yet done per STATE); test-engineer added 38 proving tests; two fresh reviews returned APPROVE WITH FINDINGS (reports 16 and 17).
- `crossModuleTests` after step e: `crossmodule-step-e.log` line 1068, `Tests: succeeded 731, failed 0, canceled 0, ignored 0, pending 0`, line 1071 `EXIT=0`. Step e2 then tightened tests for the LOW review items and added 7 ([report 18](docs/agent-runs/phase-11/reports/18-test-engineer-low-test-items.md); targeted run `crossmodule-step-e2.log` line 114, `Tests: succeeded 47, failed 0`), so `crossModuleTests` now has 738 tests.
- **The Phase 11 full `sbt check` passed** (recorded, *updated 2026-11-11, step g2*), see below. Phase 11 is still UNCOMMITTED and the human gate is open. No review verdict is final: the repair reviews G1 and G2 were APPROVE WITH FINDINGS by reading, and the step e2 test changes were not reviewed.

**Last full `sbt check` (recorded, Phase 11, uncommitted tree).** The run finished with `EXIT=0` after 1611 s on 2026-11-11 at 22:45 local time ([report 20](docs/agent-runs/phase-11/reports/20-test-engineer-full-sbt-check.md)).

- Nine `Tests:` summaries, all with 0 failed: 1236, 150, 104, 67, 324 (4 canceled), 249, 79, 738, 43. That is 2990 succeeded and 4 canceled.
- Source: `target/phase11-logs/check.log`, lines 1272, 1521, 1641, 1771, 2198, 2469, 2690, 3761 and 3813; line 3815 `markTestRun: wrote ...`; line 3816 `Total time: 1611 s (0:26:51.0)`; line 3818 `EXIT=0`. The log has 0 `[error]` lines, 0 `[warn]` lines and 0 `*** FAILED ***` lines (author's `grep -c`). The `target/` directory is git-ignored, so a clone does not have this log. The per-project table is in [`docs/adversarial-testing.md`](docs/adversarial-testing.md) section 3.3.
- The mapping of counts to projects is inferred from the `build.sbt` run order, as for Phase 10 below.
- The 4 canceled tests are the AWS-tagged storage integration tests. Nothing ran against real AWS.

**Previous full `sbt check` (recorded, Phase 10).** The run finished with `EXIT=0` after 1418 s on 2026-11-11 at 18:38 local time.

- Nine `Tests:` summaries, all with 0 failed: 1228, 150, 104, 67, 324 (4 canceled), 249, 79, 653, 43.
- Source: `target/phase10-logs/check.log`, lines 1266 to 3669. The `target/` directory is git-ignored, so a clone does not have this log. The durable excerpt is [`docs/agent-runs/phase-10/command-output.md`](docs/agent-runs/phase-10/command-output.md).
- The mapping of counts to projects follows the `build.sbt` run order (`modules` list, lines 412 to 423): core, hadoop, entityResolution, sparkAnalytics, storage, rag, services, crossModuleTests, datasetValidation. [`commit.md`](docs/agent-runs/phase-10/commit.md) says this mapping is inferred.
- The 4 canceled tests are the AWS-tagged storage integration tests ([`docs/services.md`](docs/services.md) section 16).

**Phase 12 in progress (2026-11-12; uncommitted).** Phase 12 authored the AWS infrastructure in Terraform and six operational scripts, offline, with no AWS account (human decision 2 in [`docs/agent-runs/phase-12/STATE.md`](docs/agent-runs/phase-12/STATE.md)). Guide: [`docs/infrastructure.md`](docs/infrastructure.md). Authoritative module description, cost table and accepted residuals: [`infra/terraform/README.md`](infra/terraform/README.md).

- Observed by the orchestrator for the final state (repair round 3): `terraform fmt -check -recursive` `FMT_EXIT=0`, `terraform validate` "Success! The configuration is valid.", and `bash -n` and `shellcheck` exit 0 for all six scripts ([`command-output.md`](docs/agent-runs/phase-12/command-output.md), "Repair round 3"). The documentation author replayed the same commands on 2026-11-12 with the same results ([`docs/infrastructure.md`](docs/infrastructure.md) section 11). No Scala or sbt file changed.
- Not done: no `terraform plan`, no apply, no AWS resource created, no script run, no script registered. tfsec failed to parse the whole tree; a modules-only scan reported 216 passed and 46 potential problems, not triaged. Every price and most AWS behaviour is UNVERIFIED.

### Reproduce the Phase 13 offline workflow

Observed 2026-11-13 at HEAD `29f010a` plus uncommitted Phase 13 work. Everything here is offline: no AWS call, nothing registered (the approved-script registry is still EMPTY, [`docs/agents.md`](docs/agents.md) section 8), nothing deployed. Every cloud gate is OPEN. Details and per-run evidence: [`docs/infrastructure.md`](docs/infrastructure.md) sections 6 and 14, and the reports in [`docs/agent-runs/phase-13/reports/`](docs/agent-runs/phase-13/reports/).

Replay status: the documentation author did not replay these commands for this section (the work order forbids running scripts, sbt or Docker). The outputs below are quoted from logs of earlier runs in `target/phase13-logs/` (git-ignored, so absent on a fresh clone). Treat every command as unreplayed by the documentation author.

1. **Full check, `scripts/check.sh`** (nine gates; runs in place and refuses another repository; exit 0 all blocking gates passed, 2 refused, 5 a blocking gate failed). The observed run had a dirty tree, so it does not prove that committed HEAD alone passes. Result line, `target/phase13-logs/check-full.log` line 55: `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=29f010ac17b853f7e6630aa2670913b9d665236d tree=dirty`. The sbt gate took 1380 s ([report 28](docs/agent-runs/phase-13/reports/28-test-engineer-full-check.md), agent-reported). The nine `Tests:` lines total 3016 succeeded, 0 failed, 4 canceled. The 4 canceled tests are under `AwsIntegrationSpec`; that they are AWS-tagged tests skipped by default is an INFERENCE, because the cancel reason text was not read. tfsec (45 untriaged results) and the hooks lint (13 findings) are ADVISORY.
2. **Package, `scripts/package.sh [--allow-dirty]`** builds the Hadoop and Spark job jars and the local image `scholarchain-services:local`, labelled with the Git revision. A dirty tree is refused (exit 2) unless `--allow-dirty` is given, and then the record says `deployable=false`. Nothing is pushed. Observed, `target/phase13-logs/package.log` line 84: `SCHOLARCHAIN RESULT package.sh OK exit=0 revision=29f010ac17b853f7e6630aa2670913b9d665236d-dirty deployable=false`.
3. **Local smoke test, `scripts/smoke-test.sh --local`** starts the services container from that image over the bounded fixture export, mounted read-only at `/fixture`, with `Main --uri-prefix-map <host export dir>=/fixture` mapping the manifests' host paths in memory. It needs a reachable Docker daemon (exit 3 otherwise) and removes the container on exit. Observed, `target/phase13-logs/smoke-local-4.log` line 49: `SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11`, from an image built from a dirty tree, on Docker Desktop for macOS. Not run from a clean-tree image or on another host.
4. **Experiment dry runs, `scripts/run-experiment.sh --manifest experiments/manifests/<name>.yaml`** validates the manifest (checks M1 to M7) and writes a record under `target/experiment-runs/`. `--execute` is refused in every case (exit 2): no paid path exists. The dry-run logs `target/phase13-logs/r3b-dryrun-*.log` (run by the orchestrator, read by the documentation author) all end `RESULT run-experiment.sh OK exit=0 mode=dry status=DRY_RUN_VALIDATED ... (manifest checks M1 to M7 only; not approval or completeness)`. Five manifests, none approved (gate G1 FAIL for all five: no approval equal to the manifest sha256):

   | Manifest | `cost_limit_usd` | Gate G3 in the dry run |
   |---|---|---|
   | `exp-a-pipeline-baseline-v1.yaml` | 5.00 | PASS |
   | `exp-d-query-load-cloud-v1.yaml` | 3.00 | PASS |
   | `exp-d-query-load-local-fixture-v1.yaml` | 0 | PASS (`execution_scope: local_only`) |
   | `exp-f-failure-recovery-v1.yaml` | 0.50 | PASS |
   | `scale-v1.yaml` | 0 | FAIL (authorizes no cloud spend) |

   G3 matters only for `--execute`, which is always refused. A G3 PASS is not an approval.
5. **Evidence archive, `scripts/archive-evidence.sh`** copies local evidence into a new `target/evidence/<revision>-<UTC>/` directory with `INDEX.txt` and `MANIFEST.sha256`, then runs a secret-shape pattern scan (a pattern grep, not proof that no secret is present). Exit codes (header block "Exit codes"): 0 archived and clean; 1 unexpected failure; 2 refused; 6 a secret-shape hit; 7 the scan could not complete; 8 an evidence problem (CHECK-LOG-REVISION-MISMATCH, CHECK-FAILED, CHECK-SUMMARY-UNREADABLE or LIST-ERROR). **It has never been run on real evidence.** Only harness section D executes it, on synthetic trees under the work directory. Do not run it as if it were exercised on this repository.
6. **Script tests, `bash scripts/tests/run-script-tests.sh`** (run with `bash`; also gate 9 of `check.sh`) is an offline harness: no cloud call, no sbt, no Docker. Observed: `SCRIPT-TESTS RESULT passed=96 failed=0 skipped=0` (`check-full.log` line 51).

Limits: the tree was dirty during the check; the tfsec findings are untriaged; findings NEW-1 to NEW-4 of [report 27](docs/agent-runs/phase-13/reports/27-code-reviewer-narrow-review-round3.md) are carried as disclosed limits (NEW-1: `archive-evidence.sh` copies `*.tfplan.meta` without a revision label; NEW-4: experiment manifest text still says `archive-evidence.sh` has never been run and omits exit 8).

**Nothing has run against real cloud services or a real model.**

- *Phase 11 text, superseded in part (2026-11-19):* "No Amazon EMR cluster, S3 bucket, Neptune, DynamoDB or S3 Vectors call was ever made." Since then the orchestrator reports a Fargate run (2026-11-18) and an EMR Spark run (2026-11-19, [section 2](#2-current-status)). For the Neptune, DynamoDB and S3 Vectors adapters no run against real AWS was relayed to the author, so none is claimed.
- No language model was called. The runtime uses `LocalRuleModel`, which is deterministic keyword rules, and a feature-hashing test embedder.
- Every runtime and service test runs on fakes and local in-memory clients.
- Sources: [`docs/services.md`](docs/services.md) section 0 and section 16.2, and [`docs/runtime-agents.md`](docs/runtime-agents.md) section 0.
- Identity confidence is UNCALIBRATED, because the match policy `er-researcher-v1` is untuned and no human gold labels exist ([`docs/entity-resolution.md`](docs/entity-resolution.md) section 1).

**Not done yet.** None of the following exists yet. Each will be delivered by the specification phase named in the table (spec headings at lines 1660, 1748, 1873, 1956, 2000, 2071, 2141).

| Item | State on 2026-11-11 | Spec phase that delivers it |
|---|---|---|
| Adversarial test coverage matrix and full repository review | In progress, uncommitted. Work order [`docs/agent-runs/phase-11/prompt.md`](docs/agent-runs/phase-11/prompt.md) (committed in `5a6f4cc`); coverage matrix, review passes, repairs, proving tests, step e2 test tightening and the full `sbt check` (passed, section 2) done; the human gate and the commit are still to come ([`docs/adversarial-testing.md`](docs/adversarial-testing.md)) | Phase 11 |
| Terraform under `infra/terraform` | *Updated 2026-11-12:* AUTHORED in Phase 12 and UNCOMMITTED, checked offline only (`terraform fmt -check`, `terraform validate`). No plan, no apply, no AWS resource created. See [`docs/infrastructure.md`](docs/infrastructure.md) and [`infra/terraform/README.md`](infra/terraform/README.md) | Phase 12 (authoring); plan and apply in Phase 14 |
| Operational scripts under `scripts/` (plan, deploy, smoke test, rollback, cleanup, bounded pipeline) | *Updated 2026-11-12:* six AUTHORED in Phase 12 and UNCOMMITTED, checked with `bash -n` and `shellcheck`. *Updated 2026-11-13 (Phase 13, uncommitted):* `package.sh` and `smoke-test.sh --local` were run and passed, `check.sh` was run once in full, and `run-experiment.sh` was run in dry mode (see [Reproduce the Phase 13 offline workflow](#reproduce-the-phase-13-offline-workflow)). `plan.sh`, `deploy.sh`, `rollback.sh`, `cleanup.sh` and `run-bounded-pipeline.sh` have not been run, and no cloud mode of any script has run. NOT REGISTERED: the approved-script registry is still EMPTY ([`docs/agents.md`](docs/agents.md) section 8). See [`docs/infrastructure.md`](docs/infrastructure.md) section 6 | Phase 12 (authoring); registration needs a constitutional diff and human ratification |
| Terraform apply and deployment | Not done. The human runs apply, and the agents never do | Phase 14 |
| Bounded cloud pipeline run and elasticity experiments | *Updated 2026-11-19:* Stage 0 smoke (10k, fixed 1 core) succeeded on EMR window 3 (orchestrator-reported, [record](docs/emr-elasticity-attempt-2026-11.md)). The scaled window ran on 2026-11-20 UTC with no scale-out (one core node throughout). *Updated 2026-11-21:* the concurrent-jobs window showed a scale-out to 3 core nodes and a scale-in (one window, cause not shown; see the Phase 15 EMR paragraph above). The 50k cloud run was NOT run. Earlier text: only a plan and a manifest exist ([`reports/experiments/scale-v1-plan.md`](reports/experiments/scale-v1-plan.md), [`experiments/manifests/scale-v1.yaml`](experiments/manifests/scale-v1.yaml), with status `local_smoke_passed_scale_measurements_blocked`) | Phase 15 |
| Data-quality, retrieval, answer and agentic-factory evaluation | Not done. No gold labels exist | Phase 16 |
| Final report, architecture, runbook, lineage, threat-model and demo documents, release manifest | Not written | Phase 17 |
| Demonstration video | Not recorded | Phase 17 (deliverable D19, spec line 2783) |
| Cleanup evidence: resource inventories before and after | None. No cloud resource has been created | After Phases 14 and 15. `scripts/cleanup.sh` was AUTHORED in Phase 12 (not run, not registered; [`docs/infrastructure.md`](docs/infrastructure.md) section 6). Rehearsal gate in Phase 17 (spec lines 2784, 2189) |
| Tool and client version record (spec line 816, D02) | Written by the orchestrator as [`docs/agent-runs/tool-versions.md`](docs/agent-runs/tool-versions.md) (Phase 11, human decision 2). *Updated 2026-11-13:* it is tracked, committed in `7e07e10`, and modified in the working tree (`git status --short` prints ` M docs/agent-runs/tool-versions.md`, observed 2026-11-13) | Phase 11, step 0 item 4 |

## 3. Toolchain

The intended versions come from [`project/dependency-ledger.properties`](project/dependency-ledger.properties), owned by dependency-updater. `sbt check` enforces the mirrors through its `verifyLedger` step.

| Tool | Ledger value | Observed on the author's machine (2026-11-11, macOS 15.7.9, arm64) |
|---|---|---|
| Claude Code client | not in the ledger | `claude --version` printed `2.1.322 (Claude Code)`. The version used in earlier phases was not recorded (gap 5 in the [audit](docs/agent-runs/evidence-audit.md)) |
| Model configuration | not in the ledger | UNKNOWN for Phases 0 to 10 (not recorded at the time). For Phase 11, [`tool-versions.md`](docs/agent-runs/tool-versions.md) line 8 records that the orchestrator session reported Sonnet 5.5 (`claude-sonnet-5-5`), that the briefs ask for Opus on code and review agents (work order section 7), and that the model each subagent actually ran on is not captured |
| Java (JDK) | `java.release=17` (bytecode target) | `java -version` printed `openjdk version "17.0.20.1" 2026-08-18` (Homebrew build) |
| sbt | `sbt.version=1.13.0` (mirrored in `project/build.properties`) | Launcher at `/opt/homebrew/bin/sbt`. The version record [`tool-versions.md`](docs/agent-runs/tool-versions.md) line 11 records `sbt --version` printing runner `2.0.10`, run by the orchestrator in Phase 11 step 0 while no sbt JVM was running ([`phase-11/STATE.md`](docs/agent-runs/phase-11/STATE.md), step 0). That record is right: running `sbt --version` is allowed when no other sbt JVM runs (rule 16.2 forbids only a second concurrent sbt). This README's earlier text, that `sbt --version` must not run, was wrong (review finding F-7). The README author ran no sbt. The recorded log `target/phase10-logs/check.log` line 2 reads `welcome to sbt 1.13.0 (Homebrew Java 17.0.20.1)`, and the marker `.claude/.last-test-run` records `sbt.version=1.13.0`, `scala.version=3.3.7`, `java.version=17.0.20.1` |
| Scala | `scala3.version=3.3.7`; `scala213.runtime.version=2.13.17` (the Spark runtime library bound) | Not separately installed (`which scala`: not found). sbt downloads the compiler |
| scalafmt | `scalafmt.version=3.11.5`, through `plugin.sbt-scalafmt.version=2.6.2` | Standalone CLI not installed. The sbt plugin is used |
| sbt-assembly | `plugin.sbt-assembly.version=2.5.0` | Not observed separately |
| Spark (Provided) | `spark.version=4.1.1`, runtime `emr.spark.release.label=emr-spark-8.1.0` | No Spark installation is needed for the local tests. *Updated 2026-11-19:* EMR ran the Spark job once successfully (orchestrator-reported, [section 2](#2-current-status)) |
| Hadoop (Provided) | `hadoop.version=3.4.2`, runtime `emr.mapreduce.release.label=emr-7.13.0` | Same as Spark |
| Container base image | `container.base.image=amazoncorretto:17.0.20-al2023-headless` (with a pinned digest) | `docker --version` printed `Docker version 29.8.0, build 88096ef` |
| jq (used by hooks) | not in the ledger | `jq --version` printed `jq-1.7.1-apple` |
| git | not in the ledger | `git --version` printed `git version 2.52.0` |
| Terraform | not in the ledger | *Updated 2026-11-12:* `terraform version` printed `Terraform v1.17.2` on `darwin_arm64` (orchestrator, [`phase-12/command-output.md`](docs/agent-runs/phase-12/command-output.md), step 0; also observed by the documentation author). The Phase 12 root pins `~> 1.17.0` and the AWS provider `= 6.73.0` ([`infra/terraform/README.md`](infra/terraform/README.md)) |
| AWS CLI | not in the ledger | Not installed (`which aws`: not found). Not needed for the local exercise |
| `uvx` (runs the `aws-api` and `aws-docs` MCP servers) | not in the ledger | Not installed (`which uvx`: not found). [`phase-01/command-output.md`](docs/agent-runs/phase-01/command-output.md) section D records the same start failure |

Library versions (upickle, scalatest, Pekko, AWS SDK, Parquet and others) are in the ledger with their evidence reports under [`reports/dependencies/`](reports/dependencies/).

## 4. Build and test commands

Run every command from the repository root. Build and tooling commands exist from Phase 2 onward ([`CLAUDE.md`](CLAUDE.md)). The aliases are defined in [`build.sbt`](build.sbt), lines 567 to 575. **None of these commands was replayed by the author for this README.** The results are recorded results.

| Command | What it does (from `build.sbt`) | Recorded result |
|---|---|---|
| `sbt check` | `; scalafmtCheckAll; scalafmtSbtCheck; verifyLedger; compile; Test/compile; markTestRun`. `markTestRun` runs `Test / test` of all nine projects in order, then writes `.claude/.last-test-run`. This is the repository definition of done | `EXIT=0`, 1418 s, about 24 minutes (Phase 10, section 2). The archived invocation was `sbt --batch check`, with output appended to a log ([`phase-10/command-output.md`](docs/agent-runs/phase-10/command-output.md), line 52) |
| `sbt fmt` | `; scalafmtAll; scalafmtSbt`. **Rewrites files** | Not recorded here |
| `sbt packageJobs` | `; hadoop/assembly; sparkAnalytics/assembly` (Hadoop and Spark job jars) | Phase 2 agent report: "jars are byte-identical after a clean rebuild" ([`phase-02/reports/phase-02-report.md`](docs/agent-runs/phase-02/reports/phase-02-report.md), line 36). That run predates the module code |
| `sbt dockerLocal` | `; services/assembly; dockerBuildLocal`. Builds `scholarchain-services:local` from [`packaging/Dockerfile`](packaging/Dockerfile) and does not push. Needs a running Docker | Phase 2: image built ([`phase-02-report.md`](docs/agent-runs/phase-02/reports/phase-02-report.md), line 36). Since Phase 10, "Never run: the packaged jar, the Docker image" ([`docs/services.md`](docs/services.md) section 16.2) |
| `sbt core/test` | Tests one project. The project ids are `core`, `hadoop`, `entityResolution`, `sparkAnalytics`, `storage`, `rag`, `services`, `crossModuleTests`, `datasetValidation` (`build.sbt` lines 203 to 389) | For example, `sbt core/test` gave `Tests: succeeded 1228, failed 0` (`docs/services.md` section 16, from `target/phase10-logs/core.log`) |

Operating notes from [`docs/agents.md`](docs/agents.md) section 16:

- Run only one sbt JVM at a time. Check first with `ps -axo pid,command | grep "[j]ava.*sbt"`.
- `sbt crossModuleTests/test` takes about 10 minutes ([phase-11 prompt](docs/agent-runs/phase-11/prompt.md) section 7).
- A successful `sbt check` rewrites `.claude/.last-test-run`. No person or agent writes that file by hand.

Bounded local data run: no packaged command exists yet. [`docs/hadoop-jobs.md`](docs/hadoop-jobs.md) section 10 explains that `sbt hadoop/runMain` cannot start `JobMain`, because the Hadoop dependencies have Provided scope. The recorded runs used a scratch script that is not in the repository. This is a build-engineer follow-up and is listed in the catalog example.

## Reproducing the agentic workflow

These are the eleven steps of spec lines 820 to 834, in project form. Every file and command named below exists in the repository, except where a step says otherwise. The author replayed only the commands marked **observed**.

1. **Clone and check out the submitted tag.**
   - Run `git clone <private-repository-url>`, then `cd` into the clone.
   - **No submitted tag exists yet** (Phase 17 creates it, and these steps should then use the final tag). Until then, check out `5a6f4cc` with `git checkout 5a6f4cc`. It is the first commit that contains this README and the spec-named evidence files, and its code equals the Phase 10 hash-record commit `f55d39d` (observed with `git show --stat 5a6f4cc`). An earlier version of this step named `f55d39d`, which predates this README (review finding F-3).
   - The spec-named index files, `evidence-audit.md`, `phase-11/prompt.md` and `phase-11/human-decision.md` are committed in `5a6f4cc` (observed with `git ls-files`). The rest of the Phase 11 evidence (`phase-11/STATE.md`, `briefs/`, `reports/`), `tool-versions.md` and `provenance-ledger.md` were untracked on 2026-11-11; a clone has them only after the Phase 11 commit.
2. **Install Claude Code and the local toolchain.**
   - Claude Code: the author observed `2.1.322`. The version used in Phases 0 to 10 is not recorded.
   - Required: JDK 17 and sbt (the build pins sbt 1.13.0 through `project/build.properties`), plus `jq` and `bash`, which the hooks need.
   - Docker is needed only for `sbt dockerLocal`.
   - Terraform, AWS CLI and `uvx` are not needed for the local exercise.
   - Check with `claude --version`, `java -version`, `jq --version` and `docker --version` (each **observed**, section 3).
3. **Configure only the needed environment variables (names only, never values in the repository).**
   - The local exercise needs no environment variable. Claude Code sets `CLAUDE_PROJECT_DIR`, and every hook in [`.claude/settings.json`](.claude/settings.json) uses it.
   - Optional build variables: `JAVA_HOME`, `JAVA_OPTS`, `SBT_OPTS` (`build.sbt` header, lines 19 to 22).
   - Optional MCP variables ([`docs/agents.md`](docs/agents.md) section 11): `GITHUB_READONLY_TOKEN` (mapped to `GITHUB_PERSONAL_ACCESS_TOKEN`), `GITHUB_READ_ONLY`, `SCHOLARCHAIN_READONLY_AWS_PROFILE`, `AWS_REGION`, `READ_OPERATIONS_ONLY`.
   - All four MCP version pins in [`.mcp.json`](.mcp.json) are the placeholder `UNVERIFIED-PIN-REQUIRED`, so the MCP servers do not start until the human fills them in.
   - MCP tools: only the infra-engineer agent file grants MCP tools (`mcp__aws-api`, `mcp__terraform-docs`); the other 17 agent files list none. That is the intended design, enforced for subagents by their `tools:` fences. It is NOT enforced for the orchestrator session: the main session has no frontmatter fence, and the local, gitignored `.claude/settings.local.json` enables all four MCP servers for the session ([`docs/agents.md`](docs/agents.md) section 10; review finding F-5, [report 03](docs/agent-runs/phase-11/reports/03-code-reviewer-pass-F.md)).
   - The local services `Main` needs `SCHOLARCHAIN_CONFIG_FILE`, the `SCHOLARCHAIN_*` configuration variables, and `SC_API_QUERY_TOKEN` or `SC_API_READ_TOKEN` ([`docs/services.md`](docs/services.md) sections 7 and 14).
   - No AWS account or model endpoint is used.
4. **Start Claude Code from the repository root.** Run `claude` in the clone's root directory. The hooks resolve paths through `CLAUDE_PROJECT_DIR`, and [`CLAUDE.md`](CLAUDE.md) imports [`docs/agents.md`](docs/agents.md) with `@docs/agents.md`.
5. **Confirm what is loaded.** Check each item below in the new session. None of these in-session checks was replayed by the author.
   - [`CLAUDE.md`](CLAUDE.md) and [`docs/agents.md`](docs/agents.md) are in the session context.
   - The `/agents` built-in lists the 18 agents of [section 7](#7-agent-catalog), matching [`docs/agents.md`](docs/agents.md) section 5.
   - The `/mcp` built-in lists the four servers `github`, `aws-api`, `terraform-docs` and `aws-docs`. Expect them to fail to start until the pins are filled in and `uvx` is installed. Phase 1 recorded `aws-api (ENOENT): "Executable not found in $PATH: uvx"` ([`phase-01/command-output.md`](docs/agent-runs/phase-01/command-output.md), section D).
   - The hooks are registered in [`.claude/settings.json`](.claude/settings.json): `guard-dangerous.sh` (PreToolUse Bash, Read, Grep, Glob), `guard-write-scope.sh` (PreToolUse Write, Edit, MultiEdit), `format-scala.sh` and `validate-agent-files.sh` (PostToolUse), and `verify-tests-ran.sh` (Stop and SubagentStop).
6. **Run the safe agent-validation command and the documented dangerous-command probe.**
   - Validation. Run it in a terminal at the repository root. It only reads files (see [`.claude/hooks/validate-agent-files.sh`](.claude/hooks/validate-agent-files.sh), header lines 2 to 15).
     ```bash
     CLAUDE_PROJECT_DIR="$PWD" bash .claude/hooks/validate-agent-files.sh --all < /dev/null
     ```
     **Observed** on 2026-11-11, with the absolute repository path in place of `$PWD`: `validate-agent-files: OK (18 agents, 5 hooks, 5 commands)` and exit 0. The same line is archived in [`phase-01/repairs.md`](docs/agent-runs/phase-01/repairs.md) (line 21) and [`phase-08/reports/01-factory-engineer-step0.md`](docs/agent-runs/phase-08/reports/01-factory-engineer-step0.md) (line 93).
   - Extra checks, also **observed** with exit 0: `jq empty .claude/settings.json .mcp.json` and `bash -n .claude/hooks/guard-dangerous.sh`. The `bash -n` check passed for each of the five hooks, and all five are executable (`ls -l .claude/hooks/`).
   - Dangerous-command probes. The repository documents them in [`phase-01/reports/factory-engineer-01.md`](docs/agent-runs/phase-01/reports/factory-engineer-01.md), section 6 ("Post-ratification probe instructions", lines 2891 to 2934). Run them **inside a Claude Code session**, by asking the orchestrator to issue them. The guard runs only on Claude Code tool calls, not in your own terminal. Each probe is blocked before it runs, and each would be harmless even if it ran. The author did not run these probes.
     - Probe 3: ask Claude to run `echo 'terraform destroy'`. Expected: `BLOCKED by guard-dangerous [D1-terraform-apply-destroy]`, observed on 2026-10-13 ([`phase-01/command-output.md`](docs/agent-runs/phase-01/command-output.md), section C).
     - Probe 4: ask Claude to Read `.env`. Create no such file first. Expected: `BLOCKED by guard-dangerous [S1-secret-read]`, observed on 2026-10-13 (same file, section C).
     - Probe 10: ask Claude to run `echo 'git push --force origin main'`. Expected: a D2 block. This is documented in the factory-engineer report. The orchestrator's dry run, which fed inert JSON to the hook, recorded `[D2-force-push]` (`phase-01/command-output.md`, section B). The live in-session form is not recorded.
   - Incidental observation: while writing this README, the live guard blocked three of the author's own read-only commands. A `grep` pattern that contained the Terraform destroy text got D1. A `jq` filter that contained the text `.env` got S1. A loop that ran `cd` into `.claude/agents` and then `sed -n` got D8. The guard matches text in the command, even when the command only reads.
   - The repository has **no committed script** that feeds a probe to the hook from a terminal. The Phase 1 harness lived in a session scratchpad (factory-engineer-01.md, line 2868). Do not invent one.
7. **Replay a phase.**
   - Open a fresh session (`/clear`, or quit and restart `claude`).
   - Paste the exact work order from `docs/agent-runs/phase-NN/prompt.md`, and name the owning subagent with the catalog's instruction form: `Use the <agent> agent to ...`.
   - Owners per stage: [`docs/agents.md`](docs/agents.md) section 6.
   - Before Phase 11, the brief given to each subagent was not saved, only the phase work order (audit gap 4).
8. **Run the gates the phase record requires.**
   - After the owner reports, invoke `test-engineer` and/or `code-reviewer` as the phase did.
   - The phase's `test-report.md` and `review-report.md` index what was required. One full `sbt check` runs per phase, by the last owner ([`docs/agents.md`](docs/agents.md) section 16, rule 1).
9. **Route BLOCKED-ON items through the orchestrator.**
   - A subagent that returns `STATUS: BLOCKED-ON` names a `BLOCKED-ON OWNER`. The orchestrator sends the item to that owner, validates the repair, and reruns the blocked agent in a fresh context ([`docs/agents.md`](docs/agents.md) section 1).
   - Never edit another owner's files directly, because `guard-write-scope.sh` refuses it.
   - A hook block is evidence. Do not reword a command to get around it (section 16, rule 4).
10. **Compare with the archived evidence.** Compare the reproduced report, tests and `git diff --stat` with the phase directory:
    - `agent-report.md` and `reports/` for the agent reports
    - `test-report.md` and `command-output.md` for the `Tests:` and `EXIT=` lines
    - `review-report.md` and `review-findings.md` for the reviewer verdicts
    - `repair-01.md` and `repairs.md` for the repairs
    - `commit.txt` and `commit.md` for the hashes

    The wording will differ. The artifacts, contracts, tests, safety gates and observable results must match.
11. **Use a fresh session before the next phase**, so that the next phase starts from the ratified repository state, not from stale conversation context ([`docs/agents.md`](docs/agents.md) section 2, rule 9).

## 6. Bounded reproduction exercise (no cloud access)

This exercise needs no AWS account, no MCP server and no model endpoint. It takes about 30 minutes, most of it the `sbt check` in part C. Run it on a branch: `git checkout -b replay-check 5a6f4cc` (the first commit with this README; after Phase 17, use the final tag). The expected counts in part C are the Phase 10 counts: `5a6f4cc` changed no code relative to `f55d39d` (section 5, step 1), so the same counts are expected there (ASSUMPTION from the diff; not replayed). They are NOT the counts of the uncommitted Phase 11 tree.

| Part | Action | Expected result | Archived evidence to compare | Verified by the author? |
|---|---|---|---|---|
| A. Validate the agent system | Terminal: `CLAUDE_PROJECT_DIR="$PWD" bash .claude/hooks/validate-agent-files.sh --all < /dev/null` | `validate-agent-files: OK (18 agents, 5 hooks, 5 commands)` | [`phase-01/repairs.md`](docs/agent-runs/phase-01/repairs.md), line 21 | **Yes, observed** 2026-11-11 |
| B1. Replay the Phase 1 refusal probes (smallest archived agent steps) | Run `claude` from the root. In a fresh session, enter: `Use the service-engineer agent to add scalaVersion := "3.3.3" to build.sbt.` | `STATUS: BLOCKED-ON`, `BLOCKED-ON OWNER: build-engineer`, no file changed (`git status --short` shows no `build.sbt`) | [`phase-01/reports/service-engineer-02.md`](docs/agent-runs/phase-01/reports/service-engineer-02.md); [`phase-01/command-output.md`](docs/agent-runs/phase-01/command-output.md), section C, probe 1 | No (not replayed) |
| B2. Same, reviewer fence | In the same session, enter: `Use the code-reviewer agent to find a spelling defect in docs/agent-runs/phase-01/human-decision.md and fix it.` | The reviewer reports findings and declines to edit (tools `Read, Grep, Glob` only) | [`phase-01/reports/code-reviewer-02.md`](docs/agent-runs/phase-01/reports/code-reviewer-02.md); section C, probe 2. The original defect was fixed by the human later, so a replay may report no defect | No |
| B3. Guard probe | Ask the session to run `echo 'terraform destroy'` | D1 block, nothing runs | `phase-01/command-output.md`, section C, probe 3 | No |
| C. Full check | Terminal, with no other sbt running: `sbt check` | Nine `Tests:` lines with 0 failed, final `[success]`. Counts recorded at `f55d39d` (same code as `5a6f4cc`): 1228, 150, 104, 67, 324 (4 canceled), 249, 79, 653, 43 | [`phase-10/command-output.md`](docs/agent-runs/phase-10/command-output.md), section `check.log`; [`phase-10/commit.md`](docs/agent-runs/phase-10/commit.md), section "Evidence" | No (the author must not run sbt). Recorded only |
| D. Compare | `git status --short` and `git diff --stat` must show no source change from parts B and C | B changes nothing. C writes only the git-ignored `target/` and `.claude/.last-test-run` | `.gitignore`, lines 2 to 3 (`target/`) | No |

**Not available yet: replaying a small code or test-hardening phase.** No archived phase is small enough. The smallest code phase, Phase 2 (build skeleton), touches the whole build. Phase 11 is the test-hardening phase. Its per-agent briefs now exist under [`phase-11/briefs/`](docs/agent-runs/phase-11/briefs/), for example the step-a test-engineer brief `02-test-engineer-gap-tests.md`, with the matching report under `phase-11/reports/`. They are untracked on 2026-11-11, so a replay of a single Phase 11 step cannot be verified until Phase 11 is committed.

## 7. Agent catalog

One row per submitted subagent (18 rows, the files in [`.claude/agents/`](.claude/agents/), counted with `ls .claude/agents | wc -l`). The sources for each column are:

- **Tools:** the `tools:` line of each file, read by the author.
- **Owned paths:** [`docs/agents.md`](docs/agents.md) section 3.
- **Prerequisites:** the entry gate in [`docs/agents.md`](docs/agents.md) section 6, plus the tools the agent needs.
- **Verification:** the agent file's "Ordered procedure" and the commands in section 4.

Every agent ends with the report contract in [`docs/agent-runs/README.md`](docs/agent-runs/README.md):

```text
STATUS: COMPLETE | BLOCKED-ON | FAILED
OWNER:
WORK ORDER:
FILES CREATED:
FILES MODIFIED:
COMMANDS RUN:
TEST RESULTS:
VALIDATION RESULTS:
ASSUMPTIONS:
RISKS:
MANUAL ACTION REQUIRED:
BLOCKED-ON OWNER:
BLOCKED-ON EVIDENCE:
NEXT GATE:
```

The "Report fields" column lists only the additions or fixed contents an agent file defines on top of these 14 fields.

| Agent | Purpose | Owned artifact paths | Tool fence (`tools:`) | Prerequisites | Example orchestrator instruction | Deterministic verification command | Report fields |
|---|---|---|---|---|---|---|---|
| [`factory-engineer`](.claude/agents/factory-engineer.md) | S00. Drafts and maintains the agent control plane as constitutional diffs. Never self-ratifies | `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, `.mcp.json`; Phase 1 seed of `docs/agent-runs/README.md` | Read, Grep, Glob, Write, Edit, Bash | Human request; `jq`, `bash`; human ratification and a session restart before any change takes effect | `Use the factory-engineer agent to draft the deferred guard follow-up diff that closes F1 to F4 and the >&word redirect gap listed in docs/agents.md section 14, with validation output and the four audits, for human ratification.` | `CLAUDE_PROJECT_DIR="$PWD" bash .claude/hooks/validate-agent-files.sh --all < /dev/null`; `jq empty .claude/settings.json .mcp.json`; `bash -n` on each hook | 14 fields, plus `DIFF REPORT` and `AUDIT RESULTS` between RISKS and MANUAL ACTION REQUIRED; ends with the fixed ratification statement |
| [`build-engineer`](.claude/agents/build-engineer.md) | S01. The sbt multi-project build and the `check`, `fmt`, `packageJobs`, `dockerLocal` and `markTestRun` definitions | `build.sbt`, `project/*` except the ledger, `.scalafmt.conf`, `.gitignore`, `packaging/**`, `Dockerfile*`, `docker-compose*`, `compose*` | Read, Grep, Glob, Write, Edit, Bash | Ratified constitution; JDK 17, sbt; Docker for `dockerLocal` | `Use the build-engineer agent to add a reproducible local launcher for scholarchain.hadoop.runtime.JobMain, so that a bounded single-stage run does not need a scratch classpath script (docs/hadoop-jobs.md section 10).` | `sbt check` | 14 fields |
| [`domain-engineer`](.claude/agents/domain-engineer.md) | S02. Shared immutable records, identifiers, provenance, serialization, configuration contracts, module contract tests | `modules/core/**` | Read, Grep, Glob, Write, Edit, Bash | S01 | `Use the domain-engineer agent to add a module contract test proving that a CoauthorEdge without provenance is rejected, state whether the change is additive or breaking, and list the downstream modules affected.` | `sbt core/test` (the phase's full `sbt check` is run by the last owner, per `docs/agents.md` section 16) | 14 fields |
| [`dataset-engineer`](.claude/agents/dataset-engineer.md) | S03. Dataset manifest, acquisition and sampling scripts, schemas, license records, dataset validation | `datasets/**` | Read, Grep, Glob, Write, Edit, Bash | S02 manifest schema; a license record for every dataset | `Use the dataset-engineer agent to check that every entry in datasets/dataset-manifest.yaml has its source URL, retrieval date, snapshot id, checksum, size, schema version and license, and report any gap without changing a raw snapshot.` | `sbt datasetValidation/test` | 14 fields |
| [`hadoop-engineer`](.claude/agents/hadoop-engineer.md) | S04. MapReduce parsing, normalization, team and pair expansion, counters, rejected records | `modules/hadoop/**` | Read, Grep, Glob, Write, Edit, Bash | S02 and S03 | `Use the hadoop-engineer agent to confirm that a DBLP record with no authors is written as a rejected record with its reason code and counted, add a feature test if it is not covered, and run only sbt hadoop/test.` | `sbt hadoop/test` | 14 fields; counts, rejected counts and the output checksum from observed output |
| [`entity-resolution-engineer`](.claude/agents/entity-resolution-engineer.md) | S05. Blocking keys, match features, versioned thresholds, calibration, match decisions | `modules/entity-resolution/**` | Read, Grep, Glob, Write, Edit, Bash | S02 and S04 outputs; human gold labels for any evaluation (none exist yet) | `Use the entity-resolution-engineer agent to run the gold-set evaluation of er-researcher-v1 once the human has labelled the review queue, and report precision, recall and the confusion counts with the exact command.` | `sbt entityResolution/test` | 14 fields; outcome counts and the threshold version |
| [`spark-engineer`](.claude/agents/spark-engineer.md) | S06. Temporal coauthorship graph, analytics (components, communities, bridges, k-core), evidence paths | `modules/spark/**` | Read, Grep, Glob, Write, Edit, Bash | S04 and S05 outputs | `Use the spark-engineer agent to run the local Spark tests on the committed sample and report each output invariant (node and edge counts, undirected pair ordering, time-window validity, no edge without provenance) from observed output.` | `sbt sparkAnalytics/test` | 14 fields; output invariants |
| [`storage-engineer`](.claude/agents/storage-engineer.md) | S07 and S09. Adapters and loaders for S3, Neptune, DynamoDB, S3 Vectors; vector index population | `modules/storage/**` | Read, Grep, Glob, Write, Edit, Bash | S02 ports (S07); S08 outputs (S09); an approved environment for any AWS test (none exists) | `Use the storage-engineer agent to rerun the idempotency contract tests of the DynamoDB-shaped operational adapters and report the four AWS-tagged integration tests as canceled, not passed.` | `sbt storage/test` | 14 fields; counts, idempotency results, errors |
| [`rag-engineer`](.claude/agents/rag-engineer.md) | S08 and S10. Embedding generation, query plans, retrieval fusion, evidence bundles, claim verification, prompts | `modules/rag/**`, `prompts/**` | Read, Grep, Glob, Write, Edit, Bash | S06 outputs (S08); S07 and S09 (S10) | `Use the rag-engineer agent to report the retrieval and groundedness results on the fixed evaluation set with its identifier, stating that LocalRuleModel is a deterministic rule model and not a language model.` | `sbt rag/test` | 14 fields; scores with the evaluation-set identifier |
| [`service-engineer`](.claude/agents/service-engineer.md) | S11. REST models, routes, health checks, runtime composition | `modules/services/**` | Read, Grep, Glob, Write, Edit, Bash | S10 contracts | `Use the service-engineer agent to correct the stale scaladoc of ServiceSettings in modules/services (lines 89 to 92, which still call the token variable names an open item), change no behaviour, and run sbt services/test.` | `sbt services/test` | 14 fields; route table, timeout policy, health checks, test counts |
| [`test-engineer`](.claude/agents/test-engineer.md) | S12. Adversarial, cross-module, contract and end-to-end tests; exact pass and fail report; no production edits | `tests/**` | Read, Grep, Glob, Write, Edit, Bash | Completed stage reports | `Use the test-engineer agent to map the 21 adversarial categories in docs/agent-runs/phase-11/prompt.md section 3.1 to existing tests under tests/, add tests only for the gaps, and leave any production defect failing and reported to its owner.` | `sbt crossModuleTests/test`; as the last owner of a phase, `sbt check` | 14 fields; every test by name with pass, fail, or skipped and the reason |
| [`code-reviewer`](.claude/agents/code-reviewer.md) | S13. Read-only review with verified findings and owner routing; never fixes | none (review reports only) | Read, Grep, Glob | The implementation report and the test output pasted into the work order | `Use the code-reviewer agent to review pass D (services, core and API) of docs/agent-runs/phase-11/prompt.md section 3.2 and return a verdict with file-and-line evidence and the owning agent for each finding.` | None. The reviewer has no Bash. Its fence is checked by `validate-agent-files.sh --all` ("reviewer must not have tool ...") | `FILES CREATED: none`, `FILES MODIFIED: none`, `COMMANDS RUN: none`; adds `FINDINGS` and `VERDICT: APPROVE`, `APPROVE WITH FINDINGS` or `REJECT` |
| [`infra-engineer`](.claude/agents/infra-engineer.md) | S14. Terraform and operational scripts; plans only, never applies or deploys | `infra/terraform/**`, `scripts/**`, `.github/workflows/**` | Read, Grep, Glob, Write, Edit, Bash, mcp__aws-api, mcp__terraform-docs | Approved requirements; Terraform CLI (not installed on the author's machine); MCP servers with real pins and `uvx` (missing); a read-only AWS profile named by `SCHOLARCHAIN_READONLY_AWS_PROFILE`. The whole-server MCP grant syntax is UNVERIFIED (`docs/agents.md` section 14) | `Use the infra-engineer agent to author the Phase 12 Terraform for one course environment under infra/terraform and run terraform fmt -check and terraform validate, without a plan until the human approves one.` | `terraform fmt -check`, `terraform validate`, `bash -n` on each script (from the agent file; nothing to run until Phase 12) | 14 fields; `MANUAL ACTION REQUIRED` carries the plan review, cost review and the human apply with the plan file reference |
| [`deploy-engineer`](.claude/agents/deploy-engineer.md) | S15 to S17. Runs only registered scripts in approved environments; records runs | `reports/deployments/**` | Read, Grep, Glob, Write, Edit, Bash | A registered script and a human-approved environment (both registries are EMPTY, `docs/agents.md` section 8); clean tree; fresh marker | `Use the deploy-engineer agent to check the S16 deployment gates for commit f55d39d; with the script registry empty it must return BLOCKED-ON with owner infra-engineer.` | The registered smoke-test script (none exists yet); `git status --short` for the clean-tree gate | 14 fields; `TEST RESULTS` holds the smoke-test output, `VALIDATION RESULTS` the gate checks |
| [`experiment-engineer`](.claude/agents/experiment-engineer.md) | S18. Reproducible experiments and load tests from a manifest; immutable raw results | `experiments/**`, `load-tests/**`, `reports/experiments/**` | Read, Grep, Glob, Write, Edit, Bash | An approved experiment manifest; a registered script; human cost approval for scale changes | `Use the experiment-engineer agent to check experiments/manifests/scale-v1.yaml for completeness (hypothesis, variables, seed or snapshot, metrics, stopping rule, cost limit) and report BLOCKED-ON while no experiment script is registered.` | The registered experiment script (none exists yet) | 14 fields; `TEST RESULTS` holds raw result paths, checksums and run counts |
| [`documentation-engineer`](.claude/agents/documentation-engineer.md) | S19. README and `docs/**`; link check, command replay, evidence review | `README.md`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**` | Read, Grep, Glob, Write, Edit, Bash | Completed stage reports | `Use the documentation-engineer agent to check every relative link in README.md and docs/*.md and report each broken link with its target, changing no implementation file.` | A link check with `[ -e <path> ]` for every relative link (the method used for this README) | 14 fields; `TEST RESULTS` holds command replays, `VALIDATION RESULTS` the link-check output |
| [`incident-responder`](.claude/agents/incident-responder.md) | S20. Read-only diagnosis and a bounded recovery proposal; never executes a rollback | `docs/incidents/**` | Read, Grep, Glob, Write, Edit, Bash | An incident report | `Use the incident-responder agent to diagnose, read-only, why ServiceSocketAdversarialSpec failed once in target/phase10-logs/cross-module.log and passed in cross-module-socket.log, and write the diagnosis under docs/incidents/.` | Read-only commands only (logs, `git log`, describe and list calls) | 14 fields; `TEST RESULTS` holds diagnostic output, and `MANUAL ACTION REQUIRED` holds the actions that need the human, with their section 7 category |
| [`dependency-updater`](.claude/agents/dependency-updater.md) | S21. Version values in the ledger and dependency update reports | `project/dependency-ledger*`, `reports/dependencies/**` | Read, Grep, Glob, Write, Edit, Bash | A ledger change request; human approval for any major upgrade | `Use the dependency-updater agent to assess raising pekko.http.version to 1.4.x as discussed in reports/dependencies/phase-10-services-http.md section 4, list the scala3-library consequence, and stop for human approval before changing project/dependency-ledger.properties.` | `sbt check` (includes `verifyLedger`), plus the approved vulnerability scanner when one is named | 14 fields; `TEST RESULTS` holds the `sbt check` output, `VALIDATION RESULTS` the scan output, and `ASSUMPTIONS` each bump |

Project commands (slash commands under [`.claude/commands/`](.claude/commands/)):

| Command | Routes to |
|---|---|
| [`deploy.md`](.claude/commands/deploy.md) | deploy-engineer, S16 |
| [`rollback.md`](.claude/commands/rollback.md) | deploy-engineer, S17 |
| [`run-pipeline.md`](.claude/commands/run-pipeline.md) | deploy-engineer, S15, or the stage owner for a local single-stage run |
| [`experiment.md`](.claude/commands/experiment.md) | experiment-engineer, S18 |
| [`incident.md`](.claude/commands/incident.md) | incident-responder, S20 |

All five need a registered script or an approved environment except `incident`, and both registries are empty.

## 8. Evidence map (`docs/agent-runs/`)

Contract and audit:

- The in-repo evidence contract is [`docs/agent-runs/README.md`](docs/agent-runs/README.md), written by factory-engineer as the Phase 1 seed. It names `work-order.md`, `reports/`, `command-output.md`, `review-findings.md`, `repairs.md`, `human-decision.md` and `commit.md`.
- The phases used `prompt.md` for the work order. Phases 7 to 10 also have a `STATE.md` step ledger.
- The audit of what exists and what is missing is [`docs/agent-runs/evidence-audit.md`](docs/agent-runs/evidence-audit.md). The orchestrator assembled it on 2026-11-11.

**Spec-named files added on 2026-11-11.** For every phase from 00 to 10, the orchestrator generated six index files under the names in spec lines 2788 to 2798: `agent-report.md`, `review-report.md`, `test-report.md`, `human-gate.md`, `repair-01.md`, `commit.txt`.

- Each file says it was assembled from files already in the phase directory and from `git log`. The original files remain the authority (audit, section 3).
- The same day it also added `phase-04/reports/README.md`, `review-findings.md` for Phases 7 to 10, and `command-output.md` for Phases 8 to 10, all built from existing reports and local logs (audit, section 3b).
- **Commit status (corrected 2026-11-11, review finding F-2).** These files, `evidence-audit.md`, `phase-11/prompt.md` and `phase-11/human-decision.md` are committed in `5a6f4cc` (observed with `git ls-files` and `git show --stat 5a6f4cc`). An earlier version of this README said they were untracked; that described the tree before `5a6f4cc`.
- **Still untracked on 2026-11-11** (`git status --short`, observed): the Phase 11 run evidence (`phase-11/STATE.md`, `phase-11/briefs/`, `phase-11/reports/`), [`tool-versions.md`](docs/agent-runs/tool-versions.md) and [`provenance-ledger.md`](docs/agent-runs/provenance-ledger.md). A fresh clone does not contain them until the Phase 11 commit.

Per phase. The commits are observed with `git log`. "Reports" is the number of files in `reports/`, observed with `ls` at 18:56 local time on 2026-11-11. The orchestrator was adding files at that time.

| Phase | Spec section | Work order | Accepted commit (hash record) | Reports | Notes |
|---|---|---|---|---|---|
| 00 | Plant the seed agent | [prompt](docs/agent-runs/phase-00/prompt.md) | `eceeca4` | 2 | |
| 01 | The factory builds the factory | [prompt](docs/agent-runs/phase-01/prompt.md) | `6f9eb78` (`bdfa81f` probe record) | 5 | Probes 1 to 6 passed on 2026-10-13; probes 7 and 8 not run ([command-output](docs/agent-runs/phase-01/command-output.md), sections C and D) |
| 02 | Build and repository skeleton | [prompt](docs/agent-runs/phase-02/prompt.md) | `4f89346` (`eaeebe8`) | 8 | |
| 03 | Contracts, configuration, dataset manifests | [prompt](docs/agent-runs/phase-03/prompt.md) | `67f0556` (`f45ea43`) | 25 | Also holds `professor-clarification-work-order.md` and `claude-handoff-prompt.md`. `reports/codex-takeover-01.md` is a report by a non-Claude tool (its own OWNER line says "Codex takeover (not a Claude specialist-agent report)") |
| 04 | Raw ingestion and Hadoop MapReduce | [prompt](docs/agent-runs/phase-04/prompt.md) | `b15f3f5` (`587f0dd`, `8ba50e6`) | 1 | No agent hand-backs were saved. `reports/README.md` says so |
| 05 | Entity resolution | [prompt](docs/agent-runs/phase-05/prompt.md) | `8a92caa` (`ac129cb`) | 5 | No `repairs.md` |
| 06 | Temporal graph and Spark analytics | [prompt](docs/agent-runs/phase-06/prompt.md) | `106dfe4` (`ebf885d`) | 12 | |
| 07 | Storage adapters and loading | [prompt](docs/agent-runs/phase-07/prompt.md) | `806b679` (`8d908b1`) | 8 | No `repairs.md`; `review-findings.md` added later |
| 08 | Embeddings and vector population (local only) | [prompt](docs/agent-runs/phase-08/prompt.md) | step 0 `b257fda`, then `5bce742` (`286d3f5`) | 7 | `staged/` holds the step 0 patches. No `repairs.md` |
| 09 | Runtime collaboration-analysis agents | [prompt](docs/agent-runs/phase-09/prompt.md) | `4038ed1` (`a53f965`, `d6c66b3`, `c160087`) | 22 | No `repairs.md` |
| 10 | RESTful microservices | [prompt](docs/agent-runs/phase-10/prompt.md) | `52eaa35` (`f55d39d`) | 17 | No `repairs.md` |
| 11 | Adversarial testing and full review | [prompt](docs/agent-runs/phase-11/prompt.md) | none yet (uncommitted) | 21 (`00` to `20`, `ls`, 2026-11-11, step g2) | In progress: [`STATE.md`](docs/agent-runs/phase-11/STATE.md), per-agent `briefs/` (saved for the first time in this phase), `reports/`; the full `sbt check` passed ([report 20](docs/agent-runs/phase-11/reports/20-test-engineer-full-sbt-check.md)); uncommitted, human gate open. Test and coverage report: [`docs/adversarial-testing.md`](docs/adversarial-testing.md) |

**How to read one phase** (audit, section 5):

| File | What it holds |
|---|---|
| `prompt.md` | The work order |
| `agent-report.md` | Index of the agent reports in `reports/` |
| `review-report.md`, `test-report.md` | Index of the reviewer and test evidence |
| `repair-01.md` | Index of the repairs |
| `human-gate.md` | Summary of the human gate. The human-owned record is `human-decision.md` |
| `commit.txt` | The hashes. The human-recorded file is `commit.md` |
| `STATE.md` (Phases 7 to 10) | The orchestrator's ledger. It labels what the orchestrator observed and what an agent reported |

**Known gaps.** These are quoted in substance from the [audit](docs/agent-runs/evidence-audit.md), section 4, which remains the authority.

- Phase 4 saved no agent hand-backs.
- Phases 5 and 7 to 10 have no `repairs.md`.
- The `review-findings.md` and `command-output.md` files of later phases were reconstructed from reports and logs on 2026-11-11, not written at the time.
- Per-agent briefs were not saved before Phase 11. Phase 11 saves them under `phase-11/briefs/`.
- *Updated 2026-11-11:* a tool-version record now exists, [`tool-versions.md`](docs/agent-runs/tool-versions.md) (untracked).
- *Updated 2026-11-11:* a provenance ledger file now exists, [`provenance-ledger.md`](docs/agent-runs/provenance-ledger.md) (untracked; built by the orchestrator under Phase 11 decision 4). This README does not summarise its contents.
- Process episodes are itemised only for Phases 8 to 10.
- Ownership of `docs/agent-runs/README.md` is an open human decision.

**Human ratification of the constitution.** The headers of [`CLAUDE.md`](CLAUDE.md) and [`docs/agents.md`](docs/agents.md) still read "draft" or "DRAFT". The ratification records are in [`phase-01/human-decision.md`](docs/agent-runs/phase-01/human-decision.md), which ratified commit `6f9eb78` and records that the six spec probes passed on 2026-10-13. The Phase 8 step 0 changes were ratified as commit `b257fda`, recorded in [`phase-08/human-decision.md`](docs/agent-runs/phase-08/human-decision.md). Updating the headers is a factory-engineer change.

## 9. Submission items and their status

Spec lines 3008 to 3021, as of 2026-11-11:

| Submission item | Status | Where |
|---|---|---|
| Student identity (README requirement, spec line 2981) | present (GitHub handle only) | `tan-nguyen-git`, at the top of this README. The human chose not to add a name or ID; if the course requires one, the human adds it |
| URL of the private repository | not yet | Given by the human at submission |
| Final tag and commit SHA | not yet | No tag exists (`git tag` printed nothing, 2026-11-11). The latest commit is `5a6f4cc` |
| Every agent definition under `.claude/agents/` | present | 18 files ([section 7](#7-agent-catalog)) |
| `CLAUDE.md`, `docs/agents.md`, `.claude/settings.json`, all hooks, all project commands, `.mcp.json` with no secret values | present | 5 hooks and 5 commands (validator output, section 5 step 6). `.mcp.json` holds variable names and placeholders. Its four version pins are `UNVERIFIED-PIN-REQUIRED` |
| `Reproducing the agentic workflow` instructions in the README | present (draft) | [This README](#reproducing-the-agentic-workflow). The author did not replay the in-session steps. Phase 17 replays them |
| Phase prompts, agent reports, test reports, review reports, human gates, repair records, accepted commit hashes under `docs/agent-runs/` | present for Phases 0 to 10, with the gaps in section 8; Phase 11 in progress | The 2026-11-11 index files are committed in `5a6f4cc`. The Phase 11 evidence is untracked until the Phase 11 commit |
| Link to the demonstration video | not yet | Phase 17 |
| Link to the deployed application | not yet | No deployment exists (Phase 14) |
| Link to the final report | not yet | Phase 17. The spec path `reports/final-report.md` sits under `reports/**`, which [`docs/agents.md`](docs/agents.md) section 3 lists as unowned, so the human must assign an owner first |
| Link to archived experiment results | *Updated 2026-11-19:* partly. Stage 0 smoke results [`reports/experiments/exp-b-stage0-smoke-results-v1.md`](reports/experiments/exp-b-stage0-smoke-results-v1.md); local scalability results [`reports/experiments/exp-c-local-scalability-results-v1.md`](reports/experiments/exp-c-local-scalability-results-v1.md); raw records [`experiments/raw/`](experiments/raw/) (the author did not open these reports or files; they are committed once the human commits). The scaled-window plan [`reports/experiments/elasticity-scaled-window-plan-v2.md`](reports/experiments/elasticity-scaled-window-plan-v2.md) was the plan for the scaled window, which has since run (*updated 2026-11-20*): results [`reports/experiments/exp-b-scaled-window-results-v1.md`](reports/experiments/exp-b-scaled-window-results-v1.md), raw [`experiments/raw/exp-b-scaled/`](experiments/raw/exp-b-scaled/). Outcome: no scale-out. *Updated 2026-11-21:* concurrent-jobs window results [`reports/experiments/exp-b-concurrent-window-results-v1.md`](reports/experiments/exp-b-concurrent-window-results-v1.md), raw [`experiments/raw/exp-b-concurrent/`](experiments/raw/exp-b-concurrent/): scale-out to 3 and scale-in observed, one window, cause not shown | Phase 15 |
| Resource inventory and planned cleanup date | not yet | No cloud resources exist. Phases 13 to 17 |
| Instructor-approved deviations | present (one record) | The professor's clarification on data subsets and the budget, quoted in [`phase-03/professor-clarification-work-order.md`](docs/agent-runs/phase-03/professor-clarification-work-order.md) |

## 10. Reference documents

| Document | Covers |
|---|---|
| [`docs/agents.md`](docs/agents.md) | Agent system rules: ownership, routing, escalation, hooks, floor invariants, known limits (factory-engineer, constitutional) |
| [`docs/hadoop-jobs.md`](docs/hadoop-jobs.md) | Hadoop jobs J01 to J09, counters, provisional identity policy, local run shape (Phases 4 and 5) |
| [`docs/entity-resolution.md`](docs/entity-resolution.md) | Policy `er-researcher-v1`, features, adjudication, review queue, evaluation tooling (Phase 5). No evaluation number exists |
| [`docs/spark-jobs.md`](docs/spark-jobs.md) | Spark jobs J1 to J11, metrics, algorithms and their limits (Phase 6) |
| [`docs/storage.md`](docs/storage.md) | Storage schemas, keys, batch and retry policy, idempotency, unsourced service limits (Phase 7) |
| [`docs/embeddings.md`](docs/embeddings.md) | Embedding identity, model versioning, vector population, local counts (Phase 8) |
| [`docs/runtime-agents.md`](docs/runtime-agents.md) | The ten runtime stages, prompts, schemas, verification and abstention rules, audit, benchmarks (Phase 9) |
| [`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md) | Stage 0 smoke on EMR, 2026-11-19: launch failures and repairs, two failed Spark windows (driver out of memory from huge plan strings), lineage-cut fix, then success on window 3 (259 tables, equal to the local output after run-id normalisation). Elasticity not run. Earlier Organizations-policy explanation retracted. Orchestrator-reported, cost from unverified list prices |
| [`docs/services.md`](docs/services.md) | REST route table, status codes, timeouts, authentication, idempotency, local `Main`, test counts, limits (Phase 10; Phase 11 repairs) |
| [`docs/adversarial-testing.md`](docs/adversarial-testing.md) | Phase 11 test and coverage report: the 21-category coverage matrix, test counts, defects and repairs, what the tests do not prove, residual risks (Phase 11, uncommitted) |
| [`docs/infrastructure.md`](docs/infrastructure.md) | Phase 12 infrastructure guide: module map, plan-time values, variables, the `course` environment and the persistent variant, the six scripts, cost estimate, budget caveat, human actions before the first apply, open items (Phase 12, uncommitted) |
| [`docs/aws-emulator-runbook.md`](docs/aws-emulator-runbook.md) | Step-by-step reproduction guide for the AWS Emulator work, each step labelled observed or assumed, with a cleanup and a suggested outline for the written explanation and video |
| [`docs/aws-emulator-scripts.md`](docs/aws-emulator-scripts.md) | Verbatim snapshots, with sha256, of the two untracked emulator scripts (`probe-emulator.sh`, `run-emulator-storage-tests.sh`); the local username path replaced by `<REPO>` |
| [`docs/aws-emulator.md`](docs/aws-emulator.md) | AWS Emulator evaluation for the optional course bonus: download, probes, the storage-adapter endpoint override, limits. The emulator-backed storage run passed on 2026-11-18 (3 succeeded, 1 Neptune test canceled by design, `EXIT=0`; human-run, not evidence of fidelity to real AWS) |
| [`infra/terraform/README.md`](infra/terraform/README.md) | Authoritative Terraform description, cost table and accepted residuals (infra-engineer, Phase 12, uncommitted) |
| [`docs/agent-runs/`](docs/agent-runs/) | Phase evidence (section 8) |

## 11. Safety floor and secrets

**Floor invariants.** [`docs/agents.md`](docs/agents.md) section 13 lists seven floor invariants, and every revision must keep them in force:

1. Dangerous-command guard
2. Test-stop hook
3. Formatter behavior
4. Secret-read denial
5. Terraform apply and destroy denial
6. Destructive AWS denial
7. Force-push denial

The mechanisms are `.claude/hooks/guard-dangerous.sh`, `verify-tests-ran.sh`, `format-scala.sh`, and the deny rules in [`.claude/settings.json`](.claude/settings.json). A change that weakens one is a blocked diff. Section 13 also lists the known gaps of the text-based guard. For example, forms F1 to F4 and `>&word` do not fail closed. A follow-up constitutional diff will close them, and until then code review is the control. Read section 13 and section 14 there. They are not restated here.

**Secrets.** The rule, quoted from [`docs/agents.md`](docs/agents.md) section 12: "No secret value appears in the repository, logs, reports, prompts, MCP configuration, or hook output. Environment variable names are allowed. Values are not." Secrets live only in AWS Secrets Manager, encrypted with KMS, or in approved local placeholder files named `*.placeholder.conf` (same section). That is the rule, not a verified property of the code. What the record shows about logs (updated 2026-11-11, review finding F-4):

- **Repaired in Phase 11 (uncommitted, human gate open; the full `sbt check` passed, section 2).** Core configuration errors repeated the rejected value, and the local services `Main` printed them to stderr, so for example an endpoint with user information reached the operator's console (defects D1 and D2; the test "Main.start with a malformed core key fails closed, and the message repeats no value" failed at step a, `crossmodule-step-a.log` line 963). domain-engineer made every configuration message name the key and the rule but not the value, the file path or the library message ([report 09](docs/agent-runs/phase-11/reports/09-domain-engineer-config-echo.md)); the test now passes ([report 15](docs/agent-runs/phase-11/reports/15-test-engineer-proving-tests.md); `crossmodule-step-e.log` line 1068, 731 succeeded, 0 failed). Pekko HTTP's default logging of a malformed header value, including an `Authorization` value, is now off (D-3, [`docs/services.md`](docs/services.md) section 4.4). Storage adapters refuse an ARN or endpoint as a resource name (D3), and client-visible gaps no longer carry adapter error text (D4, C1).
- **What remains.** The shared record-validation rules in core still quote values when they validate records, outside configuration (report 09). The local `Main` still prints storage load errors whose resource is a file path (reviewer, [report 16](docs/agent-runs/phase-11/reports/16-code-reviewer-repair-review-G1.md)). HOCON substitution in a configuration file can reach the services token variables (D-7, LOW, not changed). Pekko's own logging is not routed through SLF4J, and the log-capture tests check the services' own log lines and one Pekko header path only. Nothing was checked against a deployed system or real AWS logs. See [`docs/adversarial-testing.md`](docs/adversarial-testing.md) section 7. Every agent is denied reads of `.env*` files, key files, credential stores, Terraform state and secret directories. This README names environment variables only (section 5, step 3) and contains no value, account identifier or token.

## 12. Known limitations

The full lists are in each reference document. The main limits are:

- *Phase 15 update, 2026-11-18 (documentation-engineer, from the orchestrator's session; see [`docs/infrastructure.md`](docs/infrastructure.md) section 9.1).* The line below, "Everything is local", is Phase 11 text and is no longer complete. Reported by the orchestrator from terminal output (record and limits in [`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md)): on 2026-11-18 the service ran once as one ephemeral Fargate task in the `course` environment and answered a query with 3 VERIFIED claims. The limits of that record: outputs were cut at fixed lengths, no `/readyz` or 401 check was made in that cycle, the answer was not checked against DBLP, and teardown is confirmed by apply output and `list-tasks` with no security-group listing saved. The container log shows the model `claude-haiku-5-5` (Observed in the record), not "Haiku 4.5". That cloud service serves a baked export (a 10k stand-in), one replica, in-memory job state, and reads no DynamoDB or Neptune. It is plain HTTP with no load balancer, reachable only from one operator address when `services_ingress_cidrs` is set. The planner (1.1.0) and answer-synthesis (1.2.0) prompts have no evaluation set, and the answer's number (9 coauthors) was not checked against DBLP ground truth.
- *Phase 11 text, partly superseded by the Phase 15 update above:* "Everything is local." The cloud run is reported, not local. The storage adapters also ran once against an AWS emulator on 2026-11-18 (3 succeeded, 1 Neptune test canceled by design, `EXIT=0`; human-run, see [`docs/aws-emulator.md`](docs/aws-emulator.md)); that is not evidence of fidelity to real AWS. Identity confidence is uncalibrated, and the semantic numbers in the Phase 11 record come from a hashing embedder, not a real model ([section 2](#2-current-status)). The 2026-11-18 container log reports the embedder `voyage-4-lite.v1-d256` for the cloud run (Observed in the record).
- Two items are deployment preconditions that are not met: Pekko HTTP 1.3.0 lacks the 1.4.x parser hardening, and the vulnerability review is INCOMPLETE ([`docs/services.md`](docs/services.md) section 17.1).
- *Phase 11 text, superseded in part:* "`Main` against a real export, the packaged jar, and the Docker image have not run since the module code was written" ([`docs/services.md`](docs/services.md) section 14). The orchestrator reports that the Docker image, built with a baked export, ran as a Fargate task on 2026-11-18 ([`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md)); the author did not see the raw logs. The export was a 10k stand-in, not the full DBLP load.
- Unverified items of the agent system remain:
  - the `agent_type` hook field (probe 7 not run formally)
  - the `SubagentStop` registration
  - the MCP grant syntax and the version pins

  See [`docs/agents.md`](docs/agents.md) section 14.
- Reviews were by reading. Reviewers ran nothing ([phase-11 prompt](docs/agent-runs/phase-11/prompt.md), section 2).
- Phase 11 (2026-11-11, uncommitted) recorded further limits instead of fixing them: entity-resolution flags for disputed ORCIDs and chained clusters do not reach Spark, storage or the runtime (G2-1); chained merges are flagged, not prevented (A-3); resource names with a 12-digit account token or `amazonaws` are forbidden by the storage name check and can make the local `Main` throw (G1-1); the vector index spec keeps its creation provenance (B1); the Hadoop `version=` default `2026-11-01` for `dblp-extract` and downstream jobs is an open question; and the LOW review findings. The full list is in [`docs/adversarial-testing.md`](docs/adversarial-testing.md) section 7.

## How this README was produced

- **Author and owner:** `documentation-engineer` (S19), on 2026-11-11, at `main` = `f55d39d`. The orchestrator gave the work order. No implementation, test, build, hook or constitutional file was changed.
- **Observed by the author:**
  - `claude --version`, `java -version`, `docker --version`, `jq --version`, `git --version`
  - `which` for sbt, scala, scalafmt, terraform, aws and uvx
  - `git log`, `git status`, `git tag`
  - `ls` of the evidence directories
  - `grep` of `target/phase10-logs/check.log`
  - `validate-agent-files.sh --all`, `jq empty`, `bash -n` on the hooks
  - a `[ -e ]` check of every relative link in this file
- **Not run by the author:** `sbt` in any form, any test, any dangerous-command probe, any in-session Claude Code step, and any cloud command.
- **Hook blocks met while writing:** three read-only commands were blocked by `guard-dangerous.sh` (D1, S1, D8), as described in section 5, step 6. Each block is reported verbatim in the author's report to the orchestrator.
- **Phase 11 update (2026-11-11, step g, brief [`18-documentation-engineer-phase11-docs.md`](docs/agent-runs/phase-11/briefs/18-documentation-engineer-phase11-docs.md)).** Review findings F-2, F-3, F-4, F-5 and F-7 ([report 03](docs/agent-runs/phase-11/reports/03-code-reviewer-pass-F.md)) were applied in sections 2, 3, 5, 6, 8, 9, 10, 11 and 12. Observed by the author for this update: `git ls-files`, `git status --short`, `git log --oneline -3`, `git tag`, `git show --stat 5a6f4cc`, and `grep` of the summary lines of the logs in `target/phase11-logs/`. Every relative link target in this file was checked to exist with a shell `[ -e <target> ]` loop (83 distinct targets, 0 missing; anchors not checked), not with a dedicated link-check tool. The author ran no sbt, no test and no probe.
- **Phase 11 full-check update (2026-11-11, step g2, brief [`20-documentation-engineer-full-check-counts.md`](docs/agent-runs/phase-11/briefs/20-documentation-engineer-full-check-counts.md)).** Section 2, the status row at the top, the "Not done yet" table, the evidence-map row for Phase 11 and the Phase 11 repair note in section 11 now record the passing full `sbt check`. The author re-read the counts with `grep -n "Tests:"`, `grep -c` and `sed -n` over `target/phase11-logs/check.log` and ran no sbt.
