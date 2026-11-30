# ScholarChain release manifest

Stage S19, documentation-engineer, 2026-11-23, Phase 17. Placed under `docs/` by human decision 1 ([work order](agent-runs/phase-17/work-order.md)); the spec path would be `reports/`.

This manifest is a record, not a release approval. It describes a working tree that is NOT a release: branch `phase-13`, HEAD `7c7e0b5b59b93519def624a00c9556a135b1b7b4` (observed with `git rev-parse HEAD`), no git tag (`git tag` printed nothing, re-observed 2026-11-28), and, at the time of writing, uncommitted Phase 17 documents. Update 2026-11-28: they were committed as `8589c15528a2d759dfa1d5fd22b6d4583d286c32` (section 1). The wording of this file below that still says HEAD `7c7e0b5` describes the state of 2026-11-23. Update 2026-11-29: two clean-clone full checks FAILED (`7c3b067`, `d404074`; section 12), and the human then authorized a second test-side repair and a third fresh-clone check as a logged override of `docs/agents.md` section 16 rule 1 (RELAYED). Latest update (S19, 2026-11-29): the tested commit is `1ea04e3aa6def473ac6e5bac16d4362fa2dad725` (it was HEAD when observed with `git rev-parse HEAD`; the branch and tag were later pushed at `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`, OBSERVED 2026-11-29; the repository was private when first pushed and is now PUBLIC, OBSERVED 2026-11-29 later, with the change RELAYED by the human as the way to give instructor access; the instructor has not confirmed access), and the third fresh-clone check at `1ea04e3` PASSED (`check.sh OK exit=0`, tree clean, 3328 succeeded, 0 failed, 64 canceled; section 12). Gate `sbt clean check` from a clean checkout: MET WITH CAVEATS. The pass holds because data-dependent tests cancel in a clone; ORCID sample content and the ORCID DOI enrichment path are not verified by it (section 12). The two earlier failures stay in the record.

Status words: OBSERVED (I ran the command or read the file on 2026-11-23, output quoted), RECORDED (quoted from a committed or on-disk record I read; I did not re-measure), RELAYED (reported by the human or the orchestrator, not seen by an agent), UNVERIFIED (nobody in the record observed it), NOT AVAILABLE (no value exists, reason given). Nothing is invented. No account number, token, or secret value appears here.

## 1. Commit SHA

| Field | Value | Source | Status |
|---|---|---|---|
| HEAD at manifest time | `7c7e0b5b59b93519def624a00c9556a135b1b7b4` | `git rev-parse HEAD` | OBSERVED |
| Branch | `phase-13` | git status snapshot of the session | OBSERVED |
| Tag | none on 2026-11-23 and 2026-11-28; 2026-11-29: local tag `phase-17-final` first at `7d9ef05`; update 2026-11-29 (after push): tag `phase-17-final` pushed to origin, `git rev-parse phase-17-final^{commit}` = `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`, `git ls-remote origin` shows the branch and the tag at that hash; repository PRIVATE when first pushed; update 2026-11-29 (later): now PUBLIC (OBSERVED by the orchestrator, `gh repo view tan-nguyen-git/scholar_chain --json visibility`), changed by the human to give instructor access (RELAYED; no collaborator invite, no username recorded); instructor has NOT confirmed access; a public repository is world-readable and the documented secrets policy says no secret values are in it (policy, not a verified scan). Update 2026-11-29 (OBSERVED by the orchestrator, `git ls-remote origin`): the human force-moved the tag from `7acdbf8` to `6f1571869450cea64f4d478f7d8ab28b7c6e0f63` (commit "phase-17: record the push of phase-13 and phase-17-final, fix tag target wording"), locally and on origin; branch `phase-13` on origin is at the same hash (force-push is denied to agents). Tag history: `7d9ef05`, `7acdbf8`, `6f15718`. The tag target contains the repair-round documentation edits; the edit commit that records this follows it, so the tag will sit one docs-only commit behind the branch head. Read the final hash with `git rev-parse phase-13` | `git tag` printed nothing ([README](../README.md) line 9 records `git tag \| wc -l` = 0); on 2026-11-29 `git tag` printed `phase-17-final` | OBSERVED |
| Documentation and review commit (includes the Phase 17 files) | `8589c15528a2d759dfa1d5fd22b6d4583d286c32`, subject "phase-17: final documentation, release manifest, review records" | `git rev-parse 8589c15` and `git log -1 --format='%H %s'`, 2026-11-28 | OBSERVED. It is a documentation commit, not an approved release |
| Parent-side comparison | `7c7e0b5` to `8589c15` changes only `README.md` and `docs/**` | `git diff --stat 7c7e0b5 8589c15` listed 14 files: `README.md`, `docs/agent-runs/phase-17/repairs.md`, `docs/agent-runs/phase-17/work-order.md`, `docs/api-reference.md`, `docs/architecture.md`, `docs/data-lineage.md`, `docs/deliverable-index.md`, `docs/demo-script.md`, `docs/evaluation.md`, `docs/final-report.md`, `docs/release-manifest.md`, `docs/runbook.md`, `docs/service-limits.md`, `docs/threat-model.md` (2263 insertions, 422 deletions). Every path is `README.md` or under `docs/`; no code, script, build, infra or prompt file differs | OBSERVED |
| Tree state during the Phase 17 full check | the check ran on HEAD `7c7e0b5` plus the then-uncommitted Phase 17 documents (`tree=dirty`) | `tree=dirty` in the check result line (section 8) | RELAYED (test-engineer report) |
| Manifest SHA, status refresh and human decision draft commit | `7c3b067ec87a5d953b2e0bbf559f062022ccb928`, subject "phase-17: release manifest SHA, status refresh, human decision draft" | `git log --format='%H %s'` and `git diff --stat 8589c15 7c3b067`, 2026-11-28: 5 files (`README.md`, `docs/agent-runs/phase-17/human-decision.md`, `docs/deliverable-index.md`, `docs/final-report.md`, `docs/release-manifest.md`), documentation only | OBSERVED. First clean-clone check ran on this commit (section 12) |
| Test fix commit | `d4040740d0c3ee084a7c2b0541c70c29c454298a`, subject "phase-17: cancel ORCID bounded enrichment test when ignored samples are absent" | `git diff --stat 7c3b067 d404074`, 2026-11-28: 1 file, `BoundedDoiEnrichmentIntegrationSpec.scala`, 17 insertions. This is a TEST change, not a docs-only change | OBSERVED. Reviewed APPROVE WITH FINDINGS (RELAYED). Second clean-clone check ran on this commit (section 12) |
| Clean-checkout failure records commit | `e9dc17c695f64571d8f8fc745884f2cda4dc35b5`, subject "phase-17: record clean-checkout failures, decision and commit records" | `git log --format='%H %s' d404074..HEAD`, 2026-11-29; `git diff --stat d404074 e9dc17c`: 9 files, all `README.md` or under `docs/` | OBSERVED |
| Ratified human decision record commit | `7d9ef052cd69d5a6803f05e6e9540aca07532c6e`, subject "phase-17: ratified human decision record" | same log; `git diff --stat e9dc17c 7d9ef05`: 1 file, `docs/agent-runs/phase-17/human-decision.md` | OBSERVED. The local tag `phase-17-final` pointed here before the push, and now points at `6f15718` (see the Tag row; it was at `7acdbf8` in between). At that time (`git rev-parse phase-17-final` printed `7d9ef052cd69d5a6803f05e6e9540aca07532c6e`, `git tag` printed `phase-17-final`) |
| Second test fix commit (the tested commit) | `1ea04e3aa6def473ac6e5bac16d4362fa2dad725`, subject "phase-17: cancel ORCID-dependent dataset validation tests when ignored samples are absent" | `git diff --stat 7d9ef05 1ea04e3`, 2026-11-29: 4 files, all under `datasets/validation/` test sources (`DatasetManifestSpec.scala`, `SampleIntegritySpec.scala`, `SampleScriptSpec.scala`, `Support.scala`; 50 insertions, 11 deletions). This is a TEST change, not docs-only. `git rev-parse HEAD` printed `1ea04e3aa6def473ac6e5bac16d4362fa2dad725` | OBSERVED. code-reviewer: APPROVE WITH FINDINGS (RELAYED): F1 readability and F2 compiler warning E175, both optional and not fixed. Third clean-clone check ran on this commit and PASSED (section 12) |
| Commits after `1ea04e3` | none when observed: HEAD then equalled `1ea04e3` (`git diff --stat 1ea04e3 HEAD` printed nothing); later docs-only commits exist up to `6f15718` (pushed; the tag target). The edits of this S19 step are uncommitted at the time of writing; the human decides the commit | git status snapshot (`docs/agent-runs/phase-17/human-decision.md` and `repairs.md` also show modified) | OBSERVED |

The release commit proper is not decided. History: the local tag `phase-17-final` first pointed at `7d9ef05`, BEFORE the test fix `1ea04e3`. The pushed tag first pointed at `7acdbf8`, and the human then force-moved it to `6f15718` (OBSERVED 2026-11-29, `git ls-remote origin`). `6f15718` is after `1ea04e3` and docs-only on top of it, so it contains the tested code and the repair-round documentation edits; the edit commit that records this follows the tag, so the tag will sit one docs-only commit behind the branch head (`git rev-parse phase-13` gives the head). The tag does not name the tested commit `1ea04e3` itself. The dirty-tree check result line names `7c7e0b5`; the earlier code equivalence rests on the docs-only diffs above. `d404074` and `1ea04e3` each changed test files. The one green dirty-tree check does NOT cover them; the green clean-clone check at `1ea04e3` does cover `1ea04e3` (section 12).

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
- This dirty-tree run is the only green DIRTY-TREE full check. It covers `7c7e0b5` plus uncommitted documents. Tests changed afterwards at `d404074` and `1ea04e3`. The 3388 count is reproducible only on a machine that holds git-ignored sample data (section 12). It is NOT the result of a clean checkout.
- Clean-checkout checks: three were run on 2026-11-29 (UTC). The first two FAILED; the third, at `1ea04e3`, PASSED: `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=1ea04e3aa6def473ac6e5bac16d4362fa2dad725 tree=clean`, nine `Tests:` lines, 3328 succeeded, 0 failed, 64 canceled, script tests `passed=95 failed=0 skipped=1`. See section 12 for the figures and caveats. This is the latest full check and the only green clean-clone check.
- Main-tree marker: the human ran `sbt check` in the main tree on 2026-11-28 (RELAYED, last lines only: `All tests passed`, `markTestRun` wrote the marker, 1092 s). It preceded `1ea04e3` and covered `d404074` plus documents. `.claude/.last-test-run` of the main tree is therefore stale with respect to the test change of `1ea04e3` (the 4 `datasetValidation` source files); nobody writes the marker by hand, and the human may refresh it with `sbt check`.
- Disclosed anomaly in the gate logs (OBSERVED by reading the files, cause INFERRED). `target/phase17-logs/check-gates/1-tool-versions.log` lines 6 to 8 read: `SCHOLARCHAIN STEP 1/9 preflight FAIL (check.sh): command at line 218 exited 141: head -n 1`, `SCHOLARCHAIN RESULT check.sh FAIL exit=1 (command exit 141)` and `tfsec: ` (empty version). Yet `target/phase17-logs/check.log` line 6 reads `SCHOLARCHAIN STEP 1/9 preflight OK (check.sh)`, `check-summary.txt` reads `preflight PASS`, and the final result is `OK exit=0`. So the gate logs are NOT clean, and the tfsec version used in the check is UNRECORDED. Update 2026-11-29 (OBSERVED, I read the third clone's `target/phase17-logs/check3/1-tool-versions.log` in full): it has 6 lines, no `FAIL` line, and `grep -c 141` on it printed 0, so the exit-141 preflight failure did NOT recur; but the line `tfsec: ` is still empty, so the tfsec version is still unrecorded. Clean-clone run 2 also showed no recurrence (section 12). `scripts/check.sh` line 218 is `tfsec --version 2>&1 | head -n 1` inside the tool-version block; exit 141 is SIGPIPE, probably from `head` closing the pipe under `pipefail` (INFERRED, not proven). The block's own `||` handler is a note, and the FAIL lines in the log came from an error trap writing into the redirected file (reading, INFERRED). A robustness fix of line 218 belongs to infra-engineer and is not done. Editing `scripts/check.sh` would change its registered sha256 (section 10), so I did not touch it.

Superseded earlier statements: Phase 15 final run, exit 0, 3379 succeeded, 0 failed, 4 canceled; Phase 16 run 1, exit 5 (1 of 738 cross-module tests); Phase 16 run 2, exit 0, same per-project totals as Phase 17, `sha=2f268b0...`.

## 9. Gate status (spec final gate, work order line 39)

Consistent with [`deliverable-index.md`](deliverable-index.md) section 2.

| Spec gate | Status | Evidence |
|---|---|---|
| `sbt clean check` from a clean checkout | MET WITH CAVEATS | The third fresh-clone run of `scripts/check.sh` at `1ea04e3` PASSED (section 12): `OK exit=0`, tree clean, 3328 succeeded, 0 failed, 64 canceled, script tests 95/0/1. History kept: two earlier fresh-clone runs FAILED, `7c3b067` exit 5 (1 test failed, 55 canceled) and `d404074` exit 5 (8 tests failed in `datasetValidation`, 56 canceled). The third run was a human-authorized override of section 16 rule 1 of `docs/agents.md` after a test-side repair (RELAYED). Caveat: it passes because data-dependent tests cancel in a clone (section 12); the ORCID sample content and ORCID DOI enrichment are verified only where the git-ignored files exist. The command run was `scripts/check.sh` (one `sbt --batch check` plus eight other gates), not a literal `sbt clean check` (OBSERVED in the log) |
| Clean-checkout check (fresh clone) | FAILED, FAILED, then PASSED (documented) | Section 12. Cause of the two failures: git-ignored input files absent from a clone (the ORCID file cause is OBSERVED in the log; the cause of the 8 `datasetValidation` failures is INFERRED). The third run passes with those tests canceled |
| Terraform validates | MET | `Success! The configuration is valid.` (2026-11-23, [`deliverable-index.md`](deliverable-index.md)); `check.sh` also includes a validate gate |
| Archived plan matches the deployed environment or documented final state | NOT RUN | No plan in Phase 17. Documented state: teardown to desired count 0 and a 2026-11-21 window with accepted drift ([`agents.md`](agents.md) section 8); present account state not read |
| README commands replayed | PARTIAL | Offline commands replayed; sbt, Docker, cloud, network commands NOT REPLAYED ([`README.md`](../README.md) section 5) |
| Bounded pipeline can be rerun | NOT RUN | Offline scope; earlier cloud runs in section 5 |
| Query and evidence examples work | PARTIAL | One cloud query answered 2026-11-18; example files covered by `ContractExamplesSpec` (recorded); no query run in Phase 17 |
| Final reviewer returns APPROVE | NOT MET | Second pass APPROVE WITH FINDINGS (findings 1-3 repaired in round 2, repairs not re-reviewed); no unqualified APPROVE ([`agent-runs/phase-17/repairs.md`](agent-runs/phase-17/repairs.md) D-2d) |
| Cleanup script rehearsed in a safe environment | NOT RUN | Human decision 2; D20 was NOT DONE, update 2026-11-30: PARTIAL (before-state inventory only, see [`d20-cleanup-inventory.md`](d20-cleanup-inventory.md)); the rehearsal itself is still NOT RUN |
| Release manifest complete | NOT MET | This file; gaps in section 11 |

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

Phase 17 documents. Update 2026-11-29 (repair round 5, repository now public): hashes of `README.md`, `docs/final-report.md` and `docs/deliverable-index.md` were recomputed again with `shasum -a 256` after the visibility edits; the other rows were not recomputed in this round. Earlier note, (repair round 4, tag target wording): hashes of `README.md`, `docs/final-report.md` and `docs/deliverable-index.md` were recomputed with `shasum -a 256` after the tag-target edits; the other eight rows were recomputed in the same run and are unchanged. Earlier: Update 2026-11-29 (repair round 3): hashes of `README.md`, `docs/final-report.md` and `docs/deliverable-index.md` were recomputed with `shasum -a 256` after the push-status edits (this manifest is not hashed, and it was edited afterwards by design); the other eight rows were recomputed in the same run and are unchanged. Earlier note: hashes were recomputed with `shasum -a 256` in the S19 run-3 update (2026-11-29 UTC, after the last edit to every other listed file; `README.md`, `docs/evaluation.md`, `docs/final-report.md`, `docs/demo-script.md` and `docs/deliverable-index.md` changed again, the other six files are unchanged; the manifest was edited after the hashes of its siblings were taken and is not hashed). Previous note: hashes were recomputed on 2026-11-28 in the S19 clean-checkout documentation edit, after the last edit to any listed file (OBSERVED); `README.md`, `docs/evaluation.md`, `docs/final-report.md`, `docs/demo-script.md` and `docs/deliverable-index.md` changed from the earlier values (the earlier rows were already stale for `README.md`, `docs/final-report.md` and `docs/deliverable-index.md` after commit `7c3b067`), and this table was then the final edit. The date in the shell is 2026-11-28; the clean-clone logs are stamped 2026-11-29 UTC. The manifest itself is not hashed. Other `docs/*.md` files were not changed in Phase 17 and are not listed. Covered: `README.md` and ten `docs/*.md` files listed below. Not covered: this manifest itself (a file cannot contain its own hash) and `docs/agent-runs/phase-17/`. Any later edit invalidates the affected row; recompute with `shasum -a 256 <file>`.

| File | sha256 |
|---|---|
| `README.md` | `601779dcd95b9dc1f090ee599e3d931bb6713b06a9c17442cbdf05763525f533` |
| `docs/api-reference.md` | `9b1642366e128eeed830deda63d0d2e6a0424824658ba9f9bce9e6892457105c` |
| `docs/architecture.md` | `9611bb4679bc33d723485b2cde10f7decf6d47667323f9f289b1761c463c7119` |
| `docs/data-lineage.md` | `ca483c75acbf018d445ed74e3a8c14e2bf5f6f6c32cc8ac97d90ba18725051ac` |
| `docs/evaluation.md` | `462ab22e3d36522622fe7678881aec4a69f85ee6e415ee67b4ce7ee8c077ee90` |
| `docs/runbook.md` | `1491df0471efe961ef8490502b0e61bb4015ed01bd46693d6c5c9455ed6da0b0` |
| `docs/final-report.md` | `d06eaf5bfd551244246e9663f0e4ae7b97b6161ca152506f1805db352ef08511` |
| `docs/threat-model.md` | `b2c85b2d6bd32ccee99ce2bfa1156ce6ea19ca2a5d0cdd744b95d2022f787b43` |
| `docs/service-limits.md` | `e035c0b0841a0e9761632a5ca15152f35d3ae132c0dc78286a795bc220cf76c4` |
| `docs/demo-script.md` | `45c76674bd4f3ff9014cd398b17aa1ea981f725948dc139e0ab0d722f2e8591f` |
| `docs/deliverable-index.md` | `ade201bde31a1f1e47b93be674cfd5884d757b543dadf90eb09c7d0bdb3e449d` |

Other recorded artifact checksums:

- Spark jar of the concurrent window: `1d777ad20c33150f011171a79c66af838bd5639bd7926adfef641bfd8525796e`, gitSha `79121877970511cad9b0e334fd1fbe12cda4eaa0` (RECORDED, [`exp-b-concurrent-window-results-v1.md`](../reports/experiments/exp-b-concurrent-window-results-v1.md) line 14).
- Raw experiment evidence: `experiments/raw/checksums*.sha256` (`checksums.sha256`, `checksums-scaled*.sha256`, `checksums-concurrent*.sha256`); the concurrent files verified with 0 failures per that report (RECORDED). I did not re-run them in this step.
- `datasets/dataset-manifest.yaml` and `prompts/registry.json`: sections 4 and 6.

## 12. Clean-checkout result (three fresh clones, 2026-11-29 UTC: FAILED, FAILED, PASSED)

Update 2026-11-29 (S19): a third fresh-clone check at `1ea04e3` PASSED. It is described in "Run 3" below the run 1 and run 2 table. The text of the table and of the sections after it that describes the gate as NOT MET is the state before run 3 and is kept as history; where run 3 changes a statement, it is marked.

Executor: test-engineer, through `scripts/check.sh` in fresh clones (`scholar_chain_cleancheck`, `scholar_chain_cleancheck2`, `scholar_chain_cleancheck3`, left in place on this machine). Source: the logs below, which I read myself (OBSERVED); each is git-ignored and exists only on this machine. Run times are the log `START=` and `END=` lines in UTC (the sbt line shows 9:05 PM and 9:31 PM local time).

| Field | Run 1 | Run 2 |
|---|---|---|
| Commit | `7c3b067ec87a5d953b2e0bbf559f062022ccb928` | `d4040740d0c3ee084a7c2b0541c70c29c454298a` |
| Result line | `SCHOLARCHAIN RESULT check.sh FAIL exit=5 failed_gates=1 sha=7c3b067ec87a5d953b2e0bbf559f062022ccb928 tree=clean` | `SCHOLARCHAIN RESULT check.sh FAIL exit=5 failed_gates=1 sha=d4040740d0c3ee084a7c2b0541c70c29c454298a tree=clean` |
| Log | `target/phase17-logs/cleancheck.log` (97 lines), sha256 `77837ef5585a8bf03ca723de2ab072e04dd83dd7eaa1925693ba285cf0122967` (recomputed, OBSERVED) | `target/phase17-logs/cleancheck2.log` (98 lines), sha256 `b77df581fbad7de230b47ee160446ab7d99ca4f29d1f8bc68e67a773363c4236` (recomputed, OBSERVED); full sbt output `target/phase17-logs/cleancheck2-sbt-stripped.txt` |
| EXIT, time | `EXIT=5`; START 2026-11-29T02:46:41Z, END 03:05:37Z | `EXIT=5`; START 2026-11-29T03:12:54Z, END 03:31:05Z (18 min 11 s) |
| `Tests:` lines | 8 lines (no `datasetValidation` line is in the log; why is not established, UNVERIFIED): 1236, 149 (1 canceled), 108, 76, 438 (22 canceled), 335, 231 (6 canceled), 711 succeeded with 1 failed and 26 canceled. Sum of succeeded 3284 (my sum); 1 failed; 55 canceled | 9 lines: 1236, 149 (1 canceled), 108, 76, 438 (22 canceled), 335, 231 (6 canceled), 711 (27 canceled), 44 succeeded with 8 failed. Canceled total 56 (my sum; 56 `CANCELED` lines also counted in the sbt output); failed total 8 |
| Failing tests | `scholarchain.integration.BoundedDoiEnrichmentIntegrationSpec` (1 test; crossModuleTests) | `datasetValidation`: `SampleIntegritySpec` (3), `DatasetManifestSpec` (1), `SampleScriptSpec` (4). The visible `DatasetManifestSpec` failure is `java.nio.file.NoSuchFileException: .../datasets/samples/orcid/0000-0001-8079-2797.json` (OBSERVED). The other seven tie to the five missing ORCID files (INFERRED, not each read) |
| Other gates | script tests `passed=95 failed=0 skipped=1`, other gates PASS | script tests `passed=95 failed=0 skipped=1`; tfsec 17 results, 0 critical, 0 high; sbt total time 1000 s; other gates PASS; the exit-141 preflight anomaly of section 8 did not recur (preflight OK) |

Why it fails (OBSERVED unless marked):

- `.gitignore` line 28 ignores `datasets/samples/orcid/*.json` (`git check-ignore -v` confirms). The five ORCID payloads exist on the author's machine and not in a clone. In run 1, `BoundedDoiEnrichmentIntegrationSpec` failed for that reason (cause read from the test-engineer report, RELAYED; the failing suite name is OBSERVED in the log).
- Commit `d404074` made that one test cancel when the ignored files are absent. In run 2 it shows CANCELED and the crossModuleTests failure is gone (one failure fewer there). Reviewer finding F2 (RELAYED): a test that cancels in any fresh clone means a green clean-clone run would NOT exercise ORCID DOI enrichment. That path is covered only where the ignored ORCID files exist.
- `datasetValidation` (build-test project of `datasets/validation`) reads the same files and fails 8 tests in a clean clone. The test fix of `d404074` did not touch it.
- 56 tests cancel because input data is absent. Reasons grouped by the test-engineer (RELAYED; 52 of 56 read by test-engineer, 4 not tabulated): 19 DBLP 1k export absent, 7 step (e) export, 6 Phase 6 export, 5 + 5 + 4 Phase 8 export variants, 4 `AwsIntegrationSpec` disabled, 1 + 1 others. I checked the log: 56 `CANCELED` lines, and names such as "DBLP 1k export ...", "the fresh export ...", "REAL EXPORT PRESENT ..." and one warning "the git-ignored Phase 8 export is absent: real-row rendering NOT verified in this run" (line 349 of the stripped sbt output). I did not tabulate them again.

Decision and rule: `docs/agents.md` section 16 rule 1 allows one full check and one more after a fix. Both failed, so the orchestrator stopped and asked. The human first chose ACCEPT AND DOCUMENT and no third full run (RELAYED 2026-11-29). The human then authorized a test-side repair of the 8 `datasetValidation` tests and one more fresh-clone check, as a logged override of rule 1 (RELAYED in chat, 2026-11-28/29). That override is the human's decision, not the orchestrator's. The statements "no third full run" and "NOT MET" in the paragraphs of this section above and in the next list describe the state before run 3.

Run 3, fresh clone at `1ea04e3` (OBSERVED: I read `target/phase17-logs/cleancheck3.log` and the clone's `target/phase17-logs/check3/` files myself):

| Field | Run 3 |
|---|---|
| Commit | `1ea04e3aa6def473ac6e5bac16d4362fa2dad725` (log line 3: `git sha: 1ea04e3aa6def473ac6e5bac16d4362fa2dad725 (tree clean)`) |
| Result line | `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=1ea04e3aa6def473ac6e5bac16d4362fa2dad725 tree=clean` |
| Log | `target/phase17-logs/cleancheck3.log`, sha256 `c8887e12db2e0325c3ad7c729b2e49ce83d35c31ef3273c2b41a207b47beccbe` (computed with `shasum -a 256`, OBSERVED); clone `/Users/roserobot456/Projects/scholar_chain_cleancheck3`, gate logs in its `target/phase17-logs/check3/` (8-sbt-check.log, check-summary.txt, git-ignored, present only on this machine) |
| EXIT, time | `EXIT=0`; `START=2026-11-29T04:20:30Z`, `END=2026-11-29T04:39:35Z` (19 min 5 s, my subtraction). The sbt line reads `[success] Total time: 1043 s (0:17:23.0), completed Nov 28, 2026, 10:39:31 PM` (local time) |
| `Tests:` lines | 9: 1236; 149 (1 canceled); 108; 76; 438 (22 canceled); 335; 231 (6 canceled); 711 (27 canceled); 44 (8 canceled). Every line `failed 0`. Total 3328 succeeded, 0 failed, 64 canceled (my sums). `grep -c CANCELED` on `8-sbt-check.log` printed 64, which agrees. The mapping of lines to sbt projects is INFERRED; the last line (44 succeeded, 8 canceled) is the `datasetValidation` count of run 2 (44 succeeded, 8 failed) with the 8 tests now canceled (INFERRED from the numbers, not read per test) |
| Other gates | Script tests `SCRIPT-TESTS RESULT passed=95 failed=0 skipped=1`; tfsec `17 result(s)`, `critical=0 high=0` on every module (summary file lines for compute, data-lake, dynamodb, network show 1 low, 9, 6 and 1 medium, the rest 0); `check-summary.txt` lists `failed_blocking_gates=0`; shellcheck of hooks is ADVISORY (`exit=1 findings=13 error_or_warning=2`), not blocking |
| Preflight anomaly | The exit-141 preflight failure of section 8 did NOT recur: `check3/1-tool-versions.log` has no `FAIL` line, and the log shows `preflight OK`. The tfsec version line is still empty (`tfsec: `), so the tfsec version stays unrecorded |
| Tree | `tree=clean` before and after the gates (log lines `tree after terraform-validate: clean (before the gates: clean)`) |

The fix commit `1ea04e3` (code-reviewer APPROVE WITH FINDINGS, F1 readability and F2 compiler warning E175, both optional and not fixed; RELAYED) made the 8 `datasetValidation` tests cancel, with the missing paths named, when the git-ignored `datasets/samples/orcid/*.json` are absent (commit message; "52 succeeded in the main tree" is the author's claim in that message, RELAYED, I did not re-run).

What the run 3 pass does NOT verify (stated plainly):

- ORCID sample content, ORCID sample checksums and the behaviour of the ORCID sample script are not verified by a clean-clone run: the 8 `datasetValidation` tests cancel in a clone. Examples in the log: `ORCID samples are the linked iDs and keep no contact or biography fields !!! CANCELED !!!`, `every file in each checksum manifest exists and its SHA-256 matches !!! CANCELED !!!`, `--offline-check verifies every sample with no network access !!! CANCELED !!!`. They are verified only on a machine holding the git-ignored `datasets/samples/orcid/*.json` (`.gitignore` line 28; the rights to commit them are unresolved).
- The ORCID DOI enrichment path (`BoundedDoiEnrichmentIntegrationSpec`) cancels in a clone since `d404074`, so it is verified only where those files exist. Log line 1781 also shows `ORCID profile (skipped when the untracked payloads are absent): works keep the ORCID iD in ids !!! CANCELED !!!`.
- 64 tests cancel in total. They include data-dependent tests for the absent git-ignored Phase 6, 7 and 8 exports (for example `the Phase 8 DBLP 1k export is not on this machine`, `REAL EXPORT PRESENT: ... !!! CANCELED !!!`) and 4 `AwsIntegrationSpec` tests that are disabled by default. The grouping by reason was tabulated by test-engineer for run 2 (56 cancels, RELAYED, listed above). I did NOT tabulate the 64 of run 3 and the split of the extra 8 is by number only (RELAYED/INFERRED: they are the 8 `datasetValidation` tests). Cancel reasons are not re-grouped here.
- A green clean-clone run says that the tracked code compiles, the non-canceled tests pass and the other gates pass. It does not say that the ignored data are correct or reproducible.

Consequences, stated plainly (updated for run 3):

- The tracked repository is still NOT self-sufficient for the full test coverage: a clean clone cancels 64 data-dependent tests. Since `1ea04e3` it no longer FAILS for the missing ORCID data. (Before run 3, as OBSERVED in runs 1 and 2: a clean clone failed the `datasetValidation` project, 8 tests, and canceled 56.)
- The earlier dirty-tree check passed (3388 succeeded, 0 failed, 4 canceled) only because git-ignored sample data exists on the author's machine, where the data-dependent tests ran. The mapping of the old 4 canceled to the new 64 is not explained here.
- A clean-clone green check now exists, at `1ea04e3`, so the spec gate `sbt clean check` from a clean checkout is MET WITH CAVEATS (above). It was run as `scripts/check.sh`, which runs one `sbt --batch check` (OBSERVED), and not as a literal `sbt clean check`.
- Dependence on the human override: the third run exceeds the "one full check and one more" limit of rule 1 by human authorization (RELAYED). Rule 1 is not changed by this document.

How to reproduce the green check (what I could and could not verify):

- Needed, absent from git: `datasets/samples/orcid/*.json` (five files), the Phase 8 DBLP 1k export, and the Phase 6 and Phase 7 exports (and the step (e) export) that the canceled tests name. The five ORCID file names are in `datasets/samples/orcid/SAMPLES.md`.
- ORCID: `datasets/scripts/fetch-orcid-sample.sh` fetches them. Per its header it is bounded and idempotent, uses the anonymous ORCID public API (`https://pub.orcid.org/v3.0/<orcid>/record`, no token, one request per iD of the fixed list in `datasets/scripts/lib/linked-set.sh`, cap 10 records) and therefore NEEDS NETWORK. It has modes `--dry-run`, `--offline-check`, `--full` and `--help`. I did NOT run it (network, and the human forbade scripts here). Whether a refetch reproduces the original bytes is UNVERIFIED: the sample checksums are in `datasets/samples/orcid/checksums.sha256` (tracked), which a run would be compared against.
- The exports (Phase 6, 7, 8, step (e)): I found no tracked script that regenerates them, and I could not verify how to regenerate them. They come from earlier pipeline stage runs on the author's machine (INFERRED from the cancel messages). Where each lives was not looked up. Ask the human or the stage owners (spark-engineer, storage-engineer).
- Practical path to the green result in the record: run `scripts/check.sh` or `sbt check` in the author's working tree, where the ignored files exist. That was the Phase 17 dirty-tree run, and it is not a clean checkout.

## 11. Gaps (why the manifest is not complete)

1. Git tag: `phase-17-final` exists. It was first local at `7d9ef05`. Update 2026-11-29 (OBSERVED by the orchestrator): `git push origin phase-13 refs/tags/phase-17-final` succeeded; `phase-13` moved `50c94ec` to `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`; the tag is on origin at that hash (`git rev-parse phase-17-final^{commit}`, `git ls-remote origin`); the repository was PRIVATE when first pushed and is now PUBLIC (OBSERVED 2026-11-29 later; the change is RELAYED as the way to give instructor access; the instructor has not confirmed access). The human then force-moved the tag from `7acdbf8` to `6f15718` (locally and on origin, `git ls-remote origin`); the tag target contains the repair-round documentation edits, and the edit commit that follows will leave the tag one docs-only commit behind the branch head (`git rev-parse phase-13`). (Before the tag was created, no tag existed: `git tag` printed nothing on 2026-11-28; the human had planned a local tag only, RELAYED.) The documentation and review commit is `8589c15528a2d759dfa1d5fd22b6d4583d286c32` (section 1), but no release commit is designated, the full check did not run on it, and a later commit will add the human decision and commit records.
2. Image digest of the environment now (after the 2026-11-21 task definition replacement): NOT AVAILABLE.
3. Terraform plan checksum of the deployed state: NOT AVAILABLE; which of the four 2026-11-21 plans (`004859Z`, `004937Z`, `005044Z`, `034212Z`, section 3) was applied is UNVERIFIED.
9. Gate-log anomaly: `1-tool-versions.log` holds a preflight FAIL (exit 141 at `scripts/check.sh` line 218) and an empty tfsec version, while the check result is OK; the tfsec version is unrecorded; the fix belongs to infra-engineer and is not done (section 8).
4. Full dataset snapshot sha256 for every source: NOT AVAILABLE (`NOT_YET_OBSERVED`); crossref snapshot date also `NOT_YET_OBSERVED`.
5. Dated model snapshot identifiers: NOT AVAILABLE.
6. Phase 16 individual run ids were not extracted.
7. The 4 canceled tests, the project mapping of the nine test counts, and the tfsec explanation are INFERRED or unexplained.
8. Plan files, release records and check logs are git-ignored and exist only on this machine.
10. Clean checkout: MET WITH CAVEATS (updated 2026-11-29). Two fresh-clone checks failed (`7c3b067`, `d404074`), and the third at `1ea04e3` passed (section 12) by human-authorized override of rule 1. The pass depends on 64 canceled data-dependent tests: ORCID sample content, checksums, script behaviour and the ORCID DOI enrichment path are verified only where the git-ignored files exist, and the repository is not self-sufficient for full coverage without them. The main-tree `.claude/.last-test-run` is stale for the `1ea04e3` test change (the human ran `sbt check` on 2026-11-28 before it). The tag `phase-17-final` (pushed) points at `6f15718`, not `1ea04e3`. The 64 cancels of run 3 are not tabulated by reason. How to regenerate the Phase 6, 7, 8 and step (e) exports is UNVERIFIED. The tfsec version is still unrecorded in the gate log. Pushed on 2026-11-29 to a repository that was private and is now public (instructor access given that way, RELAYED; no instructor confirmation recorded; the repository content is world-readable); no demo video (D19; update 2026-11-30: a video now exists as a link, https://www.youtube.com/watch?v=dB-O5cd6D6s, audio UNVERIFIED), no cleanup inventory (D20); the cloud gates were NOT RUN; reviewer verdicts are all APPROVE WITH FINDINGS and the late documentation edits, including this one, were not re-reviewed.
