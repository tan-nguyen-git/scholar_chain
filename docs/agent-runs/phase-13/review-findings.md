# Phase 13 review findings (step c, orchestrator index)

Written 2026-11-13 after the three fresh independent read-only reviews returned. It GROUPS the findings by owner and by the decision they need; it does not restate the evidence (each finding's file, line, scenario and impact are in the verbatim reports). Every finding is a **reviewer claim from reading**; the orchestrator verified only M1's false positive on `smoke-record.txt` (see report 11) and nothing else. All status `open`.

Reports: theme 1 [11](reports/11-code-reviewer-theme1-scripts.md) REJECT; theme 2 [12](reports/12-code-reviewer-theme2-services-docker.md) APPROVE WITH FINDINGS (conditional); theme 3 [13](reports/13-code-reviewer-theme3-experiments-claims.md) REJECT.

## A. Decisions needed from the human before repair round 1

| # | Question | Findings | Recommendation |
|---|---|---|---|
| D1 | Cloud-operation timeouts (spec line 1938, M3): fix in this phase or carry to Phase 14 (no cloud call is made before then)? | T1-M3 | Fix now with one shared preamble of AWS CLI timeouts and bounded retries; cheap, but its AWS behaviour is UNVERIFIED offline, so label it so. |
| D2 | Raw experiment results archiving (T3-F1, T1-m6): extend `archive-evidence.sh` to copy raw files with checksums, or correct the manifest wording to say raw files stay under `target/experiment-runs` (not archived)? | T3-F1, T1-m6 | Extend the script (spec says the archive gathers experiment outputs) and fix the wording to match. |
| D3 | Experiment cohort upload (T3-F3): add an infra-engineer upload-and-verify step now, or record it as a named blocker for Phase 15 (no experiment can run before then)? | T3-F3 | Record as a named blocker now; build the upload script in Phase 15. |
| D4 | Experiment F step 3 (T3-F2): rewrite to expect the likely Step Functions refusal and archive step 2's record first, or cut step 3? | T3-F2 | Rewrite (experiment-engineer), no script change. |
| D5 | Gate G3 for cost-0 local manifests (T3-F7): allow `cost_limit_usd: 0` for local-only manifests, or keep refusing? | T3-F7 | Allow for manifests marked local with no cloud commands (infra-engineer plus experiment-engineer). |
| D6 | Process rulings the human must record in `human-decision.md`: T3-F5 (my narrower follow-up commands after the D9 guard block, a possible breach of section 16 rule 4); T3-F10 (orchestrator ran specialist diagnosis probes inline); and the earlier a2/a3c/a1 notes. | T3-F5, T3-F10 | Human decides; I recommend accept-and-record with the rule-4 wording noted, as in Phase 12. |
| D7 | Fixture provenance (T3-F15): is `target/phase8-spark/dblp-1000` fixture data or a real DBLP cohort? My "fixture, not real DBLP data" label in STATE.md is an assumption. | T3-F15 | Human or spark-engineer confirms from the Phase 8 records; until then do not label it. |
| D8 | Security changes to review before any Phase 14 plan: `ReadTaskDefinitionTags` (T3-F13); the non-loopback bind opt-in and its docs gap (T2-F1/T3-F4). | T3-F13, T2-F1 | Human review; no plan exists. |

## B. By owner

**infra-engineer** (scripts, Terraform, Terraform README):
- Major: T1-M1 secret-scan 12-digit pattern matches UUID groups, `archive-evidence.sh` exits 6 on the phase's own evidence (restrict to account contexts, add fixtures from the real smoke record and an sbt log line); T1-M2 image digests never recorded though `package.sh` says deploy.sh records them (`deploy.sh:400-409`, `498-511`; also `package.sh:42`, `:235`); T1-M3 no timeouts (D1); T1-M4 `check.sh` and `archive-evidence.sh` unexercised, commit a harness.
- Minor: T1-m1 scan fails open and misses shapes (AWS secret key, Voyage key, `Authorization: Bearer`, JWT); T1-m2 `--check-log-dir` can archive plan logs; T1-m3 `run-experiment.sh` input pairing and quote handling; T1-m4 smoke container left behind when `docker run -d` fails; T1-m5 `terraform init` without `-lockfile=readonly`; T1-m6 / T3-F1 raw results not archived (D2); T3-F7 G3 (D5); T3-F8 stale text in `infra/terraform/README.md` and `smoke-test.sh` line 32; T3-F9 README states agent-reported probes as dated facts without a log; T3-F12 `DRY_RUN_VALIDATED` checks little (optional).
- Info: T1-i1 `mkdir -p` before the resolve check; T1-i2 misleading cloud-mode researcher-name message; T1-i4 `run-experiment.sh` hashes any named path (refuse secret-pattern paths).

**service-engineer** (`modules/services/**`): T2-F2 warning wording ("bearer token is the only gate"; `/healthz` and `/readyz` are unauthenticated); T2-F3 stale UNVERIFIED note at `Main.scala:56`; T2-F4 two `UriPrefixMapSpec` tests can pass for the wrong reason (add the root guard, assert `NOT_FOUND`); T2-F7 tests bind the wildcard (accept and document); T2-F8 empty `--export-dir` accepted, add `0:0:0:0:0:0:0:1` and `::ffff:127.0.0.1` cases; T2-F9 unused `WildcardHosts`.

**build-engineer** (`build.sbt`, `packaging/**`): T2-F5 revision label can claim clean (`--untracked-files=all`, clear or set `GIT_DIR`/`GIT_WORK_TREE`, compute before assembly and compare after, git timeouts); T2-F10 optional clash guard before appending the passwd entry; T2-F6 `build.sbt` formatting unconfirmed (`sbt fmt` if the end-of-phase check fails).

**documentation-engineer** (`docs/**` except agent-runs): T2-F1 / T3-F4 `docs/services.md` lines 200, 378, 473, 476 and section 17.1 still say loopback-only; `docs/infrastructure.md` line 152 says the smoke HTTP check always SKIPs; README reproduction instructions (Phase 13 gate) do not exist yet and `README.md` names no Phase 13 script.

**experiment-engineer** (`experiments/**`): T3-F1 wording (D2); T3-F2 step 3 (D4); T3-F3 named blocker (D3); T3-F6 state in the cost basis that window caps are unenforced; T3-F8 stale statements in the manifests (names "not in any log", "BindAndStartSpec line 345", "smoke-test.sh lines 19-39"); T3-F11 basis for cut experiment B.

**test-engineer** (`tests/**`, the one full check): run `scripts/check.sh` from a clean clone (decision 7); T2-F6 `ConfigOmissionAdversarialSpec` last ran before a1c; A8 classifier fixtures optional.

**orchestrator**: T3-F8 STATE.md header line stale; F15 correction recorded in STATE.md; F10 and F5 disclosed.

## C. Gates still open (unchanged by this review; none claimed met)
Clean-checkout `check.sh` run; reproducible plan checksum archived; deployment approval exercised; cloud half of the smoke gate; README reproduction instructions; timeouts on cloud operations (T1-M3); scale-out and scale-in event experiment (T3-F14).

## D. Process
Decision 8: at most two repair rounds and one fresh re-review; ask the human before a third. This is round 1 pending the human's scope decision.
