# ScholarChain release manifest

Stage S19, documentation-engineer, 2026-11-23, Phase 17. Placed under `docs/` by human decision 1 ([work order](agent-runs/phase-17/work-order.md)); the spec path would be `reports/`.

This manifest is a record, not a release approval. It describes a working tree that is NOT a release: branch `phase-13`, HEAD `7c7e0b5b59b93519def624a00c9556a135b1b7b4` (observed with `git rev-parse HEAD`), no git tag (`git tag` printed nothing, re-observed 2026-11-28), and, at the time of writing, uncommitted Phase 17 documents. Update 2026-11-28: they were committed as `8589c15528a2d759dfa1d5fd22b6d4583d286c32` (section 1). The wording of this file below that still says HEAD `7c7e0b5` describes the state of 2026-11-23.

Status words: OBSERVED (I ran the command or read the file on 2026-11-23, output quoted), RECORDED (quoted from a committed or on-disk record I read; I did not re-measure), RELAYED (reported by the human or the orchestrator, not seen by an agent), UNVERIFIED (nobody in the record observed it), NOT AVAILABLE (no value exists, reason given). Nothing is invented. No account number, token, or secret value appears here.

## 1. Commit SHA

| Field | Value | Source | Status |
|---|---|---|---|
| HEAD at manifest time | `7c7e0b5b59b93519def624a00c9556a135b1b7b4` | `git rev-parse HEAD` | OBSERVED |
| Branch | `phase-13` | git status snapshot of the session | OBSERVED |
| Tag | none | `git tag` printed nothing ([README](../README.md) line 9 records `git tag \| wc -l` = 0) | OBSERVED |
| Documentation and review commit (includes the Phase 17 files) | `8589c15528a2d759dfa1d5fd22b6d4583d286c32`, subject "phase-17: final documentation, release manifest, review records" | `git rev-parse 8589c15` and `git log -1 --format='%H %s'`, 2026-11-28 | OBSERVED. It is a documentation commit, not an approved release |
| Parent-side comparison | `7c7e0b5` to `8589c15` changes only `README.md` and `docs/**` | `git diff --stat 7c7e0b5 8589c15` listed 14 files: `README.md`, `docs/agent-runs/phase-17/repairs.md`, `docs/agent-runs/phase-17/work-order.md`, `docs/api-reference.md`, `docs/architecture.md`, `docs/data-lineage.md`, `docs/deliverable-index.md`, `docs/demo-script.md`, `docs/evaluation.md`, `docs/final-report.md`, `docs/release-manifest.md`, `docs/runbook.md`, `docs/service-limits.md`, `docs/threat-model.md` (2263 insertions, 422 deletions). Every path is `README.md` or under `docs/`; no code, script, build, infra or prompt file differs | OBSERVED |
| Tree state during the Phase 17 full check | the check ran on HEAD `7c7e0b5` plus the then-uncommitted Phase 17 documents (`tree=dirty`) | `tree=dirty` in the check result line (section 8) | RELAYED (test-engineer report) |
| Later commit | A later commit will add the human decision and commit records (`docs/agent-runs/phase-17/human-decision.md` is untracked at 2026-11-28) and the edits of this closing step | git status snapshot | OBSERVED (untracked file), the later commit is not yet made |

The release commit proper is not decided: the human has not tagged anything, and the later commit above is not yet made. The check result line names `7c7e0b5`, not `8589c15`; the equivalence of code between them rests on the docs-only diff above (the check did not run on `8589c15`).

## 2. Image digests

Image repository `scholarchain-course-services` (one tagged image per release; tag equals the git SHA). Source for every row: `target/releases/release-*.txt` (git-ignored, absent on a fresh clone), read on 2026-11-23, fields `git_sha`, `image_digest`, `revision`.

| Release git SHA | Image digest | Task definition revision | Status |
|---|---|---|---|
| `b0107b54406217de8a3f2dd7011b48b22548dcab` | `sha256:1eae309a68458c5546668559bba4129fb3f6f2c04e4971bbb75bbc5d1822fc6a` | `scholarchain-course-services:1` | RECORDED |
| `f963eeffebb82b325e7ed6f368a591a81de74c4f` | `sha256:af513913189a86b223ab268fc0aa3bdaf8ed9740820848dc465607825f243e1a` | `:2` | RECORDED |
| `9d11fbb1e0de43a831fc3ad17a339a528847680d` | `sha256:269589d31467ca0dfe706411468c85945af18d094677452dcd53b067a53cff21` | `:3` | RECORDED |
| `222e17adb9b82c618338561fcf90bcd3e4e6e6c0` | `sha256:daed02a7558957126963b5605db5c17a627de55bac5e4333af1449eb406a2fea` | `:4` | RECORDED (also quoted in [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) line 20) |

- Newest release record read: the `222e17a` release, revision 4. Its rollback target is `9d11fbb1e0de43a831fc3ad17a339a528847680d` (release record `previous_release_sha`; [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) line 22). The first release recorded `previous_release_sha=UNKNOWN`. No rollback was ever run.
- Image of the environment now: NOT AVAILABLE. The 2026-11-21 window plan replaced the ECS task definition (the image tag follows the git SHA, `docs/agents.md` section 8 dated note, RELAYED by the human), but no release record or digest for that tag exists under `target/releases/` (8 files, none after 2026-11-19). The services scale is documented as desired count 0 after teardown ([`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) lines 50 to 53); the present account state was not read in Phase 17.
- Digest for `7c7e0b5` or any Phase 17 commit: NOT AVAILABLE. No image was built in Phase 17 (offline scope).
- ECR also holds two untagged by-product entries for the first release (an attestation manifest `sha256:661a0efc...` and `sha256:7d06282d...`), recorded in [`reports/deployments/2026-11-16-plan-course-b0107b5.md`](../reports/deployments/2026-11-16-plan-course-b0107b5.md) line 66 (ASSUMED buildx by-products, not verified).

## 3. Terraform plan checksum

The spec asks for the plan checksum of the deployed environment. No plan was produced in Phase 17 (no successful `plan.sh`, human decision 2), so no plan checksum of the present state exists. Recorded plan checksums, newest first:

| Plan | sha256 | Source | Status |
|---|---|---|---|
| 2026-11-21 window, last saved plan `course-7912187...-20261121T034212Z.tfplan`: "0 to add, 1 to change, 13 to destroy", `plan_exit_code=2` | `1c2b914af2f7256eb592086861ffefde319390871c18ebbf90cf8ddb491fe54c` | `.tfplan.meta` and `.tfplan.log` under `target/terraform-plans/` (git-ignored) | RECORDED. Whether this plan was the one applied is NOT RECORDED in what I read (UNVERIFIED) |
| 2026-11-21 window plan `...20261121T005044Z`: "15 to add, 2 to change, 1 to destroy" | `aeae333d7a4a9d65f393879f5d7b57b8a615c51aab24a373ba9800d3c68ca0d0` | `.meta`; `shasum -a 256` on the `.tfplan` file gave the same value | OBSERVED (file hash), applied-or-not UNVERIFIED |
| 2026-11-21 window plan `...20261121T004937Z` | `48b21dada96d86635879e78402083e8763d2ea4917817e60314ad23420caa097` | `.meta`; `shasum -a 256` on the `.tfplan` file gave the same value | OBSERVED (file hash), applied-or-not UNVERIFIED |
| 2026-11-21 window plan `...20261121T004859Z` | `736d682412d0395b14a270a4b030964291e678732e7a4e967a0f6d5f989b0cc2` | `shasum -a 256` on the `.tfplan` file (Phase 17 round 2) | OBSERVED (file hash), applied-or-not UNVERIFIED |

All four 2026-11-21 plans (`004859Z`, `004937Z`, `005044Z`, `034212Z`) are git SHA `79121877...` files under `target/terraform-plans/`. Which of them was applied is UNVERIFIED: no record I read names it.
| Cloud service run plans A, B, C (2026-11-18/19) | `667b16ce...37c4`, `cc1d0559...38c1`, `6dcb6efc...5d22` (full values in [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) lines 17, 23, 51) | that file | RECORDED; each applied by the human (RELAYED) |
| EMR teardown plan, 2026-11-19 | `f04ff24e3b1becf13cd7629abae77f01f8e4d4dd8758328d318dde89ac16322c` | [`emr-elasticity-attempt-2026-11.md`](emr-elasticity-attempt-2026-11.md) line 112 | RECORDED |
| First deployed plan, 2026-11-16 (commit `b0107b5`) | `acedd2c035c3eb52195da2ab03e411088e196f9980cef9590820696f9ecab64a` | [`reports/deployments/2026-11-16-plan-course-b0107b5.md`](../reports/deployments/2026-11-16-plan-course-b0107b5.md) line 18 | RECORDED |
| First reviewed plan, 2026-11-15 (commit `b338593`) | `17871a99a4b48c6fbde5ad90b584eecfabbd5c7c6f18aaedbff7983c2d84ed3d` | [`reports/deployments/2026-11-15-plan-course-b338593.md`](../reports/deployments/2026-11-15-plan-course-b338593.md) line 19 | RECORDED |

- Plan files live in `target/terraform-plans/` (git-ignored, absent on a clone). Only two plan records are tracked in `reports/deployments/`.
- Match of an archived plan to the deployed environment: NOT RUN (see section 9).
- Offline validation observed on 2026-11-23 (recorded in [`deliverable-index.md`](deliverable-index.md) D12): `terraform fmt -check -recursive infra/terraform` exit 0; `terraform validate` in `environments/course`: `Success! The configuration is valid.`

## 4. Dataset snapshots

Source: [`datasets/dataset-manifest.yaml`](../datasets/dataset-manifest.yaml), sha256 `44745d905ebf6655373f86a09132ddb01bd4451f67a6df8a3d1a79cdc2aa8afd` (computed now, OBSERVED). The manifest header says no full snapshot was downloaded: every full-snapshot sha256 is `NOT_YET_OBSERVED`.

| Source | Snapshot `dataset_version` | Full-snapshot sha256 | Sample or other checksum | Status |
|---|---|---|---|---|
| dblp | `2026-11-01` (line 78) | NOT AVAILABLE (`NOT_YET_OBSERVED`, line 104; the 1116142729-byte release was not downloaded) | `sample_range_sha256` `6b6615c81b9839dab446e0f16ae82128bd740e3760820e34fe931a3efe19c678` (line 107). `datasets/samples/dblp/checksums.sha256` verified: `dblp-2023-06-28.dtd: OK`, `dblp-2026-11-01-sample.xml: OK` | RECORDED, sample checksums OBSERVED |
| openalex | `2026-10-14` (line 173), samples `api-2026-11-04` | NOT AVAILABLE (`NOT_YET_OBSERVED`, line 199) | `manifest_sha256` `2b3d611b3ec93912b7b655ee139310936048a689c0f3508052a73af03a6c453f` (line 196) | RECORDED |
| orcid | `2026-10` (line 269), snapshot date 2026-10-22 | NOT AVAILABLE (`NOT_YET_OBSERVED`, line 305) | none read | RECORDED |
| crossref | `2026-03` (line 371), snapshot date `NOT_YET_OBSERVED` | NOT AVAILABLE (`NOT_YET_OBSERVED`, line 396) | none read | RECORDED |
| DBLP scale cohort (Phase 16 benchmark input) | `2026-11-01` | `datasets/scale-cohorts/dblp-2026-11-01/dblp-10000.jsonl.gz` `9fd61f95ddc2b15c0504b4eef5ecab8cbf1a935f43f36785449e0f386c5438f1` (manifest line 456) | none | RECORDED |

Only bounded samples and cohorts were used; no full dataset snapshot was ingested.

## 5. Run IDs

Pipeline run identifiers appear in these records. Each is quoted from its source; none was re-run in Phase 17. Status is RECORDED unless stated.

| Run | Identifier | Source |
|---|---|---|
| Embedding stage C test run | `run-f15a0000-000a-4000-8000-000000000101` | [`cost-ledger.md`](agent-runs/phase-15/cost-ledger.md) line 25 |
| Embedding stage C capped run | `run-f15a0000-000b-4000-8000-000000000102` | same file, line 27 |
| Spark export source in the answered query | `identity:spark-export:run-f15a0000-0610-4000-8000-000000000610` (as `sourceVersion`) | [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) line 44 |
| Query answer pipeline run (2026-11-19 03:35Z) | `run-57730a4b-3321-44a9-9992-4c96b40b5b1d`; query `qry-5d6f43e6-bf5c-44da-9fc7-c1c307f14afc` (as printed in the record), job `job-424785ab-cd46-43f9-b985-1183507296b3` | same file, lines 37 and 42 |
| Spark stage-0 smoke windows | `run-0f9efa89-d342-4de4-9650-45b52b58b6c8` (failed), `run-3eebc980-3ca8-420b-a67a-d1d085d6072f` (failed), `run-05975a28-ccf7-475d-b915-054d499298c6` (window 3, completed) | [`reports/experiments/exp-b-stage0-smoke-results-v1.md`](../reports/experiments/exp-b-stage0-smoke-results-v1.md) lines 37 to 39 |
| Scaled window | `run-ab9f209b-09f7-4383-abf9-47d4af360146` | [`reports/experiments/exp-b-scaled-window-results-v1.md`](../reports/experiments/exp-b-scaled-window-results-v1.md) line 27 |
| Concurrent window (three runs) | `run-e91f1118-bac4-40f2-b621-3b61484317ed`, `run-e4440528-8cb8-4946-819a-055295754645`, `run-9a8629a0-1398-4cb8-b6c9-43b8dbcb1276` | [`reports/experiments/exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) lines 26 to 28 |
| EMR cluster of the concurrent window | `j-04669483T1DVOL1CUP2P` | [`docs/agents.md`](agents.md) section 8 dated note 2026-11-21 (OBSERVED there) |
| Phase 16 evaluation runs | see the raw directories `experiments/raw/phase-16-er-gold-v1`, `-v2`, `-v3`, `phase-16-er-graph-v1`, `phase-16-factory-metrics-v1` to `-v3` | [`phase-16-evaluation.md`](phase-16-evaluation.md); individual run ids not extracted here |

The Phase 17 documentation work has no pipeline run id (no pipeline ran).

## 6. Prompt versions

Source: [`prompts/registry.json`](../prompts/registry.json), `registryVersion` `1`, file sha256 `a47c37c553ddd6cd1dcd39dc5397c76d16ee14cfffafa4ebc06dc0a76e57712a` (OBSERVED). The in-file hashes are RECORDED; byte-for-byte checking against the compiled text is done by `PromptRegistrySpec` in the test suite (that spec is part of the passing full check, section 8; I did not isolate its result).

| Prompt | Version | Hash (from registry) | Schema | State |
|---|---|---|---|---|
| query-planner | 1.1.0 | `sha256:ede8ac100de771284ab1ba3313f507db3bd559cfae39fa597cc5319d70971f28` | `query-plan-draft` 1.0.0, `sha256:054333d8654a57e345a3ad91dbab7779621287b8c0eecec3e968e9c4da8eb8c9` | active |
| answer-synthesis | 1.2.0 | `sha256:55917ce2cebd7b5dc2963e08f7658056e3d3573cd1a01c5d17ac65d9b90f20d5` | `answer-draft` 1.0.0 | active |
| answer-synthesis | 1.1.0 | `sha256:36aee684b507fa4bd3f07467bd1089b5a0f3115d3bf4bce2b520757d473a57ce` | | retired by 1.2.0 |
| query-planner | 1.0.0 | `sha256:4187ecd517cab2b67b8609762fac17873896e548201f56ec9073412b1155839b` | | retired by 1.1.0 |
| answer-synthesis | 1.0.0 | `sha256:a2fc43b8b05da653c75fcf3423edf2a532a4ac93667c54912519cfa08bfdd0bc` | | retired by 1.1.0 |

`prompts/registry.json` is the authority for every hash above (values copied from it by me; compared with `grep` for the answer-synthesis 1.2.0 row). The planner version in the cloud answer was `rag-planner-v1.p1.1.0` ([`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) line 47) and the verifier `rag-verify-v3` (line 43), RECORDED.

## 7. Model versions

| Role | Model | Source | Status |
|---|---|---|---|
| LLM (planner and answer synthesis) | `claude-haiku-5-5` | container log line, [`cloud-run-2026-11-18.md`](cloud-run-2026-11-18.md) line 31; id confirmed by the human, [`cost-ledger.md`](agent-runs/phase-15/cost-ledger.md) line 17 | RECORDED (container log pasted by the human; the id was typed by the human) |
| Embedder | `voyage-4-lite`, dimension 256 (`voyage-4-lite.v1-d256`) | same cloud-run line 31; [`cost-ledger.md`](agent-runs/phase-15/cost-ledger.md) lines 19 and 29 | RECORDED |
| Model provider version pins (API versions, snapshots) | NOT AVAILABLE | no record of a dated model snapshot id beyond the names above | NOT AVAILABLE |
| Agent-system model used to build the repository | see [`agent-runs/tool-versions.md`](agent-runs/tool-versions.md) (written 2026-11-11, not re-read for currency) | | UNVERIFIED for later phases |

Phase 16 retrieval and answer-quality evaluation was NOT RUN, so no model-quality figure is attached to these versions.

## 8. Test counts

All values below are the observed output of the Phase 17 full check, reported by test-engineer (RELAYED to me, quoted exactly):

- `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=7c7e0b5b59b93519def624a00c9556a135b1b7b4 tree=dirty`
- EXIT=0, WALL_SECONDS=1136, sbt gate 1104 s.
- Nine `Tests:` lines, succeeded: 1236, 150, 108, 76, 456 (4 canceled), 335, 237, 738, 52. Total 3388 succeeded (the sum is mine), 0 failed, 4 canceled. The mapping of lines to sbt projects is INFERRED; the 4 canceled tests are unexplained in the Phase 17 report (the Phase 15 record calls them AWS tests skipped by default).
- `SCRIPT-TESTS passed=96 failed=0 skipped=0`.
- tfsec: 0 high, 17 non-high findings; all 11 JSON files and the summary agree. The earlier "3 versus 1" discrepancy (`docs/agents.md` section 14) was not reproduced; the explanation by the ignore comments of commit `c7e5dc2` is INFERRED.
- Log `target/phase17-logs/check.log` sha256 `67ed6e80ada8ed87d09f9106cc4cb64fa697b1819ec7048710aede06bb37def0` (I recomputed it with `shasum -a 256` and got the same value, OBSERVED). The log is git-ignored and absent on a clone.
- `.claude/.last-test-run` (OBSERVED with `cat`): `utc=2026-11-24T03:09:43Z`, `sbt.version=1.13.0`, `scala.version=3.3.7`, `java.version=17.0.20.1`, projects `core,hadoop,entityResolution,sparkAnalytics,storage,rag,services,crossModuleTests,datasetValidation`.
- Not run: `sbt clean check` from a clean checkout. The tree was dirty.
- Clean-checkout check: PENDING (being run by test-engineer in a fresh clone at the next commit). No result is claimed here.
- Disclosed anomaly in the gate logs (OBSERVED by reading the files, cause INFERRED). `target/phase17-logs/check-gates/1-tool-versions.log` lines 6 to 8 read: `SCHOLARCHAIN STEP 1/9 preflight FAIL (check.sh): command at line 218 exited 141: head -n 1`, `SCHOLARCHAIN RESULT check.sh FAIL exit=1 (command exit 141)` and `tfsec: ` (empty version). Yet `target/phase17-logs/check.log` line 6 reads `SCHOLARCHAIN STEP 1/9 preflight OK (check.sh)`, `check-summary.txt` reads `preflight PASS`, and the final result is `OK exit=0`. So the gate logs are NOT clean, and the tfsec version used in the check is UNRECORDED. `scripts/check.sh` line 218 is `tfsec --version 2>&1 | head -n 1` inside the tool-version block; exit 141 is SIGPIPE, probably from `head` closing the pipe under `pipefail` (INFERRED, not proven). The block's own `||` handler is a note, and the FAIL lines in the log came from an error trap writing into the redirected file (reading, INFERRED). A robustness fix of line 218 belongs to infra-engineer and is not done. Editing `scripts/check.sh` would change its registered sha256 (section 10), so I did not touch it.

Superseded earlier statements: Phase 15 final run, exit 0, 3379 succeeded, 0 failed, 4 canceled; Phase 16 run 1, exit 5 (1 of 738 cross-module tests); Phase 16 run 2, exit 0, same per-project totals as Phase 17, `sha=2f268b0...`.

## 9. Gate status (spec final gate, work order line 39)

Consistent with [`deliverable-index.md`](deliverable-index.md) section 2.

| Spec gate | Status | Evidence |
|---|---|---|
| `sbt clean check` from a clean checkout | NOT MET | Full check exit 0 on a dirty tree (section 8); no clean checkout, no `clean` |
| Clean-checkout check (fresh clone) | PENDING | Being run by test-engineer in a fresh clone at the next commit; no result claimed |
| Terraform validates | MET | `Success! The configuration is valid.` (2026-11-23, [`deliverable-index.md`](deliverable-index.md)); `check.sh` also includes a validate gate |
| Archived plan matches the deployed environment or documented final state | NOT RUN | No plan in Phase 17. Documented state: teardown to desired count 0 and a 2026-11-21 window with accepted drift ([`agents.md`](agents.md) section 8); present account state not read |
| README commands replayed | PARTIAL | Offline commands replayed; sbt, Docker, cloud, network commands NOT REPLAYED ([`README.md`](../README.md) section 5) |
| Bounded pipeline can be rerun | NOT RUN | Offline scope; earlier cloud runs in section 5 |
| Query and evidence examples work | PARTIAL | One cloud query answered 2026-11-18; example files covered by `ContractExamplesSpec` (recorded); no query run in Phase 17 |
| Final reviewer returns APPROVE | NOT MET | Second pass APPROVE WITH FINDINGS (findings 1-3 repaired in round 2, repairs not re-reviewed); no unqualified APPROVE ([`agent-runs/phase-17/repairs.md`](agent-runs/phase-17/repairs.md) D-2d) |
| Cleanup script rehearsed in a safe environment | NOT RUN | Human decision 2; D20 NOT DONE |
| Release manifest complete | NOT MET | This file; gaps in section 10 |

## 10. Artifact checksums

Scripts. sha256 computed with `shasum -a 256` on 2026-11-23 and compared with the registry table in [`docs/agents.md`](agents.md) section 8: all ten match (OBSERVED).

| Script | sha256 | Equals registry |
|---|---|---|
| `scripts/plan.sh` | `a0a9ccf6a4312a001d05116e6e9bfa476eb779d99abebb53faf64a0d45d3a3b5` | yes |
| `scripts/deploy.sh` | `1d2224fa213b849b77b8eb141b501911e75bcd4dc4d65bfaf8efe5167e1c1223` | yes |
| `scripts/rollback.sh` | `0276c70e6675ce696e1d9af8f445b1e1ba5faf43732346732107cd555558ecca` | yes |
| `scripts/smoke-test.sh` | `6b3d66c8220c6c4966d80dcf68d777468b4b09c3abb6688779e9968a36da62db` | yes |
| `scripts/cleanup.sh` | `2c229c5b239a9449e9341396665ef57f422bf979ba7e6928a96acb075f7e047c` | yes |
| `scripts/run-bounded-pipeline.sh` | `e01a14f942ba946f9506a59709de3a5e4ddc08e04162a6a0f4cfdae119348c1e` | yes |
| `scripts/package.sh` | `be1904d2a15cf43410801694269554d856738c713df5efe672f8210b88266150` | yes |
| `scripts/check.sh` | `ddbbaddadd33a6be6ac7bbb5a719e0f53e5e5a144d8be650715ef30ee4c364d7` | yes |
| `scripts/run-experiment.sh` | `f8f120981836cb7f82c5a6f9a14bfbdfdb26842fa127c8db284d44d61744f1bd` | yes |
| `scripts/archive-evidence.sh` | `ba3a40841506fe90fc93d00f9a6b650d46b3e0beddaabf6508d4fa56964ce47b` | yes |

Phase 17 documents. Hashes were recomputed with `shasum -a 256` on 2026-11-28 in the S19 closing edit, after the last edit to any listed file (OBSERVED); only `docs/final-report.md` and `docs/deliverable-index.md` changed from the 2026-11-23 values, and this table was then the final edit. The manifest itself is not hashed. Other `docs/*.md` files were not changed in Phase 17 and are not listed. Covered: `README.md` and ten `docs/*.md` files listed below. Not covered: this manifest itself (a file cannot contain its own hash) and `docs/agent-runs/phase-17/`. Any later edit invalidates the affected row; recompute with `shasum -a 256 <file>`.

| File | sha256 |
|---|---|
| `README.md` | `49aef7ec4e1a471e78324db62e48f5345d485a5a69c680828f923d33eb70d38a` |
| `docs/api-reference.md` | `9b1642366e128eeed830deda63d0d2e6a0424824658ba9f9bce9e6892457105c` |
| `docs/architecture.md` | `9611bb4679bc33d723485b2cde10f7decf6d47667323f9f289b1761c463c7119` |
| `docs/data-lineage.md` | `ca483c75acbf018d445ed74e3a8c14e2bf5f6f6c32cc8ac97d90ba18725051ac` |
| `docs/evaluation.md` | `14540da65a4a7071fe9e859621c80ca797a9b44bc86f3739e60545cb3b700724` |
| `docs/runbook.md` | `1491df0471efe961ef8490502b0e61bb4015ed01bd46693d6c5c9455ed6da0b0` |
| `docs/final-report.md` | `9fd7d5c3e229395f3e05f25f39931b212efc5071582d143cc653d9bd11b5112c` |
| `docs/threat-model.md` | `b2c85b2d6bd32ccee99ce2bfa1156ce6ea19ca2a5d0cdd744b95d2022f787b43` |
| `docs/service-limits.md` | `e035c0b0841a0e9761632a5ca15152f35d3ae132c0dc78286a795bc220cf76c4` |
| `docs/demo-script.md` | `5b96d68162c3d7eae96ae1cc3ceb629a8f2cc42fd5ec4d2a72f682df7dd20e0f` |
| `docs/deliverable-index.md` | `d4658b0dc96350ec0b7d072ebb785000693687a4383cb6f784ad60a07b622055` |

Other recorded artifact checksums:

- Spark jar of the concurrent window: `1d777ad20c33150f011171a79c66af838bd5639bd7926adfef641bfd8525796e`, gitSha `79121877970511cad9b0e334fd1fbe12cda4eaa0` (RECORDED, [`exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) line 14).
- Raw experiment evidence: `experiments/raw/checksums*.sha256` (`checksums.sha256`, `checksums-scaled*.sha256`, `checksums-concurrent*.sha256`); the concurrent files verified with 0 failures per that report (RECORDED). I did not re-run them in this step.
- `datasets/dataset-manifest.yaml` and `prompts/registry.json`: sections 4 and 6.

## 11. Gaps (why the manifest is not complete)

1. Git tag: NOT AVAILABLE. No tag exists (`git tag` printed nothing, 2026-11-28); the human plans a local tag only, with no push (RELAYED 2026-11-28). The documentation and review commit is `8589c15528a2d759dfa1d5fd22b6d4583d286c32` (section 1), but no release commit is designated, the full check did not run on it, and a later commit will add the human decision and commit records.
2. Image digest of the environment now (after the 2026-11-21 task definition replacement): NOT AVAILABLE.
3. Terraform plan checksum of the deployed state: NOT AVAILABLE; which of the four 2026-11-21 plans (`004859Z`, `004937Z`, `005044Z`, `034212Z`, section 3) was applied is UNVERIFIED.
9. Gate-log anomaly: `1-tool-versions.log` holds a preflight FAIL (exit 141 at `scripts/check.sh` line 218) and an empty tfsec version, while the check result is OK; the tfsec version is unrecorded; the fix belongs to infra-engineer and is not done (section 8).
4. Full dataset snapshot sha256 for every source: NOT AVAILABLE (`NOT_YET_OBSERVED`); crossref snapshot date also `NOT_YET_OBSERVED`.
5. Dated model snapshot identifiers: NOT AVAILABLE.
6. Phase 16 individual run ids were not extracted.
7. The 4 canceled tests, the project mapping of the nine test counts, and the tfsec explanation are INFERRED or unexplained.
8. Plan files, release records and check logs are git-ignored and exist only on this machine.
