# Phase 14 evidence index

Stage S16 (plan, deploy, smoke test), environment `course`, us-east-2. Observed means an agent or the orchestrator saw the output. Reported means the human told the orchestrator.

## Status at the end of the session

| S16 exit evidence | State | Basis |
|---|---|---|
| Plan reviewed and approved by the human | Done | The human applied the b0107b5 plan |
| Apply of 135 resources | **Reported, not observed** ("Apply complete"). Per-type counts matched the plan (`reports/03`, `reports/05`). Total 135 not independently counted | Human report, agent describe calls |
| Image in ECR with HEAD tag | Observed | `reports/05`: tag `b0107b5…` present, digest `sha256:1eae309a68458c5546668559bba4129fb3f6f2c04e4971bbb75bbc5d1822fc6a` |
| Release stage run | **Reported, not observed**. Release record file read by an agent (`reports/05`) | Human paste, `target/releases/` file |
| Smoke test | Passed, exit 0, 0 failed checks. HTTP check not run | `target/phase14-logs/smoke-cloud-pass.log` (a rerun) |
| Secrets Manager records | Two of three have a current version. `voyage-api-key` and `services-query-token` each show one version staged `AWSCURRENT`. `anthropic-api-key` shows `null` (no version, waiting on the key). Values never read | The human's `describe-secret` output (`VersionIdsToStages`), shown to the orchestrator as a screenshot, 2026-11-16. Reported, not observed by an agent. It proves a version exists, not that the value is correct |
| Running service and HTTP check | **Not met** | No ingress, Anthropic key missing, desired count 0 |
| Rollback target | None. Previous release SHA UNKNOWN (first release). Accepted per the human's reply | `reports/05` |
| Caller-account check | Not done in the smoke test | `TF_VAR_allowed_account_ids` was unset |
| Independent review | Two reviews, both APPROVE WITH FINDINGS. The last edit and this run record are not reviewed | `review-findings.md` |

## Events after the smoke test (2026-11-16)

| Event | Basis |
|---|---|
| The human upgraded the AWS account from the Free plan to the Paid plan and set a monthly spend limit of USD 20 in the upgrade flow (`settings.aws.com/billing/upgrade`, screenshots seen by the orchestrator: step 1 of 3 offered USD 20 recommended or custom, step 2 offered three optional early cost controls). The human reported "i done with setting up". The controls they chose are not recorded | Reported by the human, screenshots. Not observed by an agent. Billing console not seen |
| `aws emr list-clusters` with the readonly profile returned `{"Clusters": []}`. On 2026-11-15 and 2026-11-16 the same kind of call was denied by a service control policy. Creating a cluster is untested | Observed by the orchestrator (one read-only call) |
| ECR entries: the two untagged entries are an attestation manifest (`application/vnd.docker.attestation.manifest.v1+json`, 1683 bytes) and an image config entry (`application/vnd.oci.image.config.v1+json`, 251502752 bytes). The tagged entry `b0107b5…` is an OCI image index (`application/vnd.oci.image.index.v1+json`). All three were pushed within one second on 2026-11-16 00:29 (-06:00). This matches the by-product reading, but the orchestrator did not read the index's contents, so it is an inference | Observed by the orchestrator (`ecr describe-images`, readonly profile) |
| The human sent the professor an email asking whether the reduced scales approved for a classmate apply to this project, and about credits. The professor's answer is pending. Until then the human plans Phase 15 on the classmate's approved reductions as an assumption | Reported by the human ("okay i just ask him", "I use the approval for my classmate, for now"). The email text is the orchestrator's draft. The sent text was not seen |
| Secrets: `voyage-api-key` and `services-query-token` filled (see the row above). `anthropic-api-key` still empty, waiting for the key | As in the Secrets row |

## Deployment records in the repository

- `reports/deployments/2026-11-15-plan-course-b338593.md`: first plan (stale after the record commit).
- `reports/deployments/2026-11-16-plan-course-b0107b5.md`: second plan, post-apply, release, drift checks, human decisions.

## Saved plan files (under `target/`, gitignored)

| File | HEAD | Result | Status |
|---|---|---|---|
| `course-b338593…T014819Z.tfplan` | b338593 | 135 add, sha256 `17871a99a4b48c6fbde5ad90b584eecfabbd5c7c6f18aaedbff7983c2d84ed3d` | Stale, never applied |
| `course-b0107b5…T061842Z.tfplan` | b0107b5 | 135 add, sha256 `acedd2c035c3eb52195da2ab03e411088e196f9980cef9590820696f9ecab64a` | **Applied by the human**. Do not apply again |
| `course-b4412d8…T064316Z.tfplan` | b4412d8 | Partial, aborted on the readonly 403, no `.meta` | Not approved for apply |
| `course-89b1ea5…T064450Z.tfplan` | 89b1ea5 | 1 add, 1 destroy: replaces the ECS task definition with an image tag `89b1ea5` that was never pushed. sha256 `0b2c77cb7694acd7f590eff255c3eca1e86c5875be52ab440e1ab93ff57c3292` | Not approved for apply |

## Logs under `target/phase14-logs/` (gitignored, may contain an account ID in Refreshing-state lines, so do not share them)

- `smoke-cloud.log`: first smoke run, FAIL exit 5.
- `smoke-cloud-pass.log`: rerun, OK exit 0.
- `plan-postapply.log`: readonly drift run, FAIL exit 3.
- `plan-postapply-admin.log`: admin drift run, OK exit 0.

Other logs: `target/plan-run-s16.log`, `target/plan-run-s16.clean.log`, `target/phase14-plan-rerun.log`, `target/releases/release-20261116T062914Z-b0107b54406217de8a3f2dd7011b48b22548dcab.txt`.

## Registered scripts used

| Script | Hash checked against the registry | Run by |
|---|---|---|
| `scripts/plan.sh` | Yes (`a0a9ccf6…d3a3b5`), every run | deploy-engineer |
| `scripts/smoke-test.sh` | Yes (`6b3d66c8…a62db`), every run | deploy-engineer |
| `scripts/deploy.sh` | Yes (`1d2224fa…1223`) by deploy-engineer before it stopped. The human ran it | the human |

## Layout of this directory

- `work-order.md`, `command-output.md`, `review-findings.md`, `repairs.md`: assembled by the orchestrator.
- `reports/01` to `reports/12`: agent final reports, as relayed.
- `human-decision.md`, `commit.md`: human-owned. Pre-filled by the orchestrator at the human's request, ratification and accepted-commit lines blank.
