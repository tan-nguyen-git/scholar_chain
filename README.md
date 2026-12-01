# ScholarChain

Student: Thanh Tan Nguyen, tnguy387@uic.edu (individual project; GitHub handle `tan-nguyen-git`; repository https://github.com/tan-nguyen-git/scholar_chain).

**Identity note: the specification asks for the student name and the university email in this README (spec line 2155). The human waived that requirement and keeps the GitHub handle only (RELAYED 2026-11-28, [`docs/agent-runs/phase-17/human-decision.md`](docs/agent-runs/phase-17/human-decision.md) item a). No agent adds a name or an email.** Update dated 2026-11-30 (RELAYED, the human's own identity details supplied in chat): the human has now supplied the student name and the university email, and they are recorded in the `Student:` line above. The earlier text is kept as history.

ScholarChain is a Scala 3, Hadoop, Spark, AWS and Graph-RAG course project about scholarly collaboration. It was built by a team of Claude Code subagents working under human-ratified rules. Every phase left evidence under [`docs/agent-runs/`](docs/agent-runs/).

State described: branch `phase-13`. The Phase 17 documents are committed as `8589c15` ("phase-17: final documentation, release manifest, review records"), a docs-only diff from `7c7e0b5` (see [`docs/release-manifest.md`](docs/release-manifest.md) section 1); the full check ran on `7c7e0b5` plus uncommitted documents. Text written on 2026-11-23, status updated 2026-11-28. No git tag existed on 2026-11-23 (`git tag | wc -l` printed `0`); a local tag `phase-17-final` exists as of 2026-11-29 (OBSERVED); the human had planned a local tag only and no push (RELAYED, [`human-decision.md`](docs/agent-runs/phase-17/human-decision.md) item d). History: the Phase 16 commit record said nothing had been pushed. **Update 2026-11-29 (OBSERVED by the orchestrator): `git push origin phase-13 refs/tags/phase-17-final` succeeded; branch `phase-13` moved `50c94ec` to `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`; tag `phase-17-final` now exists on origin; `git rev-parse phase-17-final^{commit}` and `git ls-remote origin` both show `7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce`; the GitHub repository `tan-nguyen-git/scholar_chain` was PRIVATE when first pushed. Update 2026-11-29 (later): the repository is now PUBLIC (OBSERVED by the orchestrator, `gh repo view tan-nguyen-git/scholar_chain --json visibility`); the human changed the visibility from private to public as the way to give the instructor access (RELAYED; no collaborator invite and no instructor username recorded). The instructor has NOT confirmed access (no confirmation is recorded). A public repository is world-readable: the documented secrets policy says no secret values are in it (policy, not a verified scan).** **Update 2026-11-29 (OBSERVED by the orchestrator, `git ls-remote origin`): the human force-moved the tag `phase-17-final` from `7acdbf8` to `6f1571869450cea64f4d478f7d8ab28b7c6e0f63` (commit "phase-17: record the push of phase-13 and phase-17-final, fix tag target wording"), locally and on origin; branch `phase-13` on origin is at the same hash. The human performed the force update; force-push is denied to agents. The tag history is `7d9ef05`, then `7acdbf8`, then `6f15718`.** The tag target `6f15718` contains the Phase 17 repair-round documentation edits. This documentation edit commit will follow the tag, so the tag will sit one docs-only commit behind the branch head. Read the final commit hash with `git rev-parse phase-13`. The human rulings D-1, D-2 and D-2b were ACCEPTED (RELAYED 2026-11-28). The demo video (D19) and cleanup inventory (D20) are NOT DONE. Update 2026-11-29: later commits are `7c3b067` (docs only) and `d4040740d0c3ee084a7c2b0541c70c29c454298a` (one test file changed). The clean-checkout full check was run twice in fresh clones and FAILED both times (`check.sh FAIL exit=5`, OBSERVED in the logs): **a fresh clone does not pass the full check without the git-ignored sample data**; see [`docs/release-manifest.md`](docs/release-manifest.md) section 12. The human first accepted this and documented it. **Update 2026-11-29 (later): a third fresh-clone check at `1ea04e3aa6def473ac6e5bac16d4362fa2dad725` PASSED** (`SCHOLARCHAIN RESULT check.sh OK exit=0 ... tree=clean`, 3328 succeeded, 0 failed, 64 canceled, OBSERVED in `target/phase17-logs/cleancheck3.log`), after the 8 failing `datasetValidation` tests were changed to cancel when the git-ignored ORCID samples are absent; it ran as a human-authorized override of the one-more-check limit (RELAYED). The pass holds because data-dependent tests cancel in a clone (see limitations). `1ea04e3` is the tested commit; the tag `phase-17-final` points at `6f15718` (a later docs-only commit, after the test fix; earlier it pointed at `7d9ef05`, then `7acdbf8`). The final report and the release manifest are [`docs/final-report.md`](docs/final-report.md) and [`docs/release-manifest.md`](docs/release-manifest.md), placed there in Phase 17 (human decision 1, [work order](docs/agent-runs/phase-17/work-order.md)). The complete deliverable index is [`docs/deliverable-index.md`](docs/deliverable-index.md).

Labels used below. **Observed** means the author ran the command on 2026-11-23 and the output is quoted. **Recorded** means the fact is quoted from a committed file or a stage report whose path is given. **NOT REPLAYED** means the command exists, but the author did not run it (sbt, Docker and cloud commands are out of scope for this documentation step). **UNVERIFIED** means nobody in the record observed it.

**Links (2026-11-30):** Demonstration video (D19): https://www.youtube.com/watch?v=dB-O5cd6D6s ; Final report: [`docs/final-report.md`](docs/final-report.md) ; Deliverable index: [`docs/deliverable-index.md`](docs/deliverable-index.md) ; Cleanup inventory (D20, before-state only): [`docs/d20-cleanup-inventory.md`](docs/d20-cleanup-inventory.md).

## Contents

1. [Summary](#1-summary)
2. [Architecture](#2-architecture)
3. [Prerequisites](#3-prerequisites)
4. [Build commands](#4-build-commands)
5. [Local test commands](#5-local-test-commands)
6. [Terraform plan commands](#6-terraform-plan-commands)
7. [Deployment path](#7-deployment-path)
8. [Bounded data-run path](#8-bounded-data-run-path)
9. [Query examples](#9-query-examples)
10. [Cleanup path](#10-cleanup-path)
11. [Known limitations](#11-known-limitations)
12. [Documentation map](#12-documentation-map)
13. [Agentic workflow](#13-agentic-workflow)

## 1. Summary

Researchers appear in publication records under many name variants, and the collaboration structure between them is spread over millions of records. ScholarChain turns raw publication records into a temporal coauthorship graph with resolved researcher identities, then answers collaboration questions. Each answer carries evidence paths back to the source records and the pipeline run that produced them.

Data: DBLP, plus bounded DOI-driven subsets of OpenAlex, Crossref and ORCID ([`datasets/dataset-manifest.yaml`](datasets/dataset-manifest.yaml); professor's clarification in [`docs/agent-runs/phase-03/professor-clarification-work-order.md`](docs/agent-runs/phase-03/professor-clarification-work-order.md)).

What is evidenced, with sources (details and limits are in the linked documents, not restated here):

| Claim | Evidence |
|---|---|
| The repository passed the full check script, exit 0, at the end of Phase 15 (3379 tests succeeded, 0 failed, 4 canceled) | [`docs/agent-runs/phase-15/human-decision.md`](docs/agent-runs/phase-15/human-decision.md), "Final full check, 2026-11-22" |
| In Phase 16 the first `scripts/check.sh` failed (exit 5, one intermittent test), the second exited 0, both on a dirty tree | [`docs/agent-runs/phase-16/human-decision.md`](docs/agent-runs/phase-16/human-decision.md), "Full check" |
| One ephemeral Fargate task of the services image answered a query on 2026-11-18 (HTTP 202, then a SUCCEEDED job, outcome ANSWERED, 3 claims) | [`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md) (orchestrator-reported, outputs partly cut) |
| A 10k-works Spark job ran on EMR; three concurrent 10k jobs ran in one window with core nodes going 1 to 3 to 1 (one window, n = 1, cause of scale-out INFERRED) | [`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md), [`reports/experiments/exp-b-concurrent-window-results-v1.md`](reports/experiments/exp-b-concurrent-window-results-v1.md) |
| Entity-resolution evaluation on 165 pairs: tp 59, fp 0, fn 15, tn 42 (labels are model-suggested and human-reviewed, not independent annotation; below the spec minimum of 200) | [`docs/phase-16-evaluation.md`](docs/phase-16-evaluation.md) section 0 and 1 |

## 2. Architecture

Quoted from [`CLAUDE.md`](CLAUDE.md):

> Hadoop MapReduce on Amazon EMR parses and normalizes scholarly publication records. Entity resolution links researcher name variants to canonical identities. Spark on EMR builds a temporal coauthorship graph and its analytics. Storage adapters load Amazon S3, Neptune, DynamoDB, and S3 Vectors. A Graph-RAG runtime answers collaboration questions with auditable evidence paths, exposed as independently scalable RESTful microservices.

Module dependency table, quoted from [`CLAUDE.md`](CLAUDE.md), "Module dependency boundaries":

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

Per-module guides: [`docs/hadoop-jobs.md`](docs/hadoop-jobs.md), [`docs/entity-resolution.md`](docs/entity-resolution.md), [`docs/spark-jobs.md`](docs/spark-jobs.md), [`docs/storage.md`](docs/storage.md), [`docs/embeddings.md`](docs/embeddings.md), [`docs/runtime-agents.md`](docs/runtime-agents.md), [`docs/services.md`](docs/services.md), [`docs/infrastructure.md`](docs/infrastructure.md). Build-time and runtime diagrams: [`docs/architecture.md`](docs/architecture.md). Data lineage: [`docs/data-lineage.md`](docs/data-lineage.md). Status of every deliverable: [deliverable index](docs/deliverable-index.md).

## 3. Prerequisites

Versions come from [`project/dependency-ledger.properties`](project/dependency-ledger.properties) and the tool record [`docs/agent-runs/tool-versions.md`](docs/agent-runs/tool-versions.md).

| Tool | Required | Status on 2026-11-23 |
|---|---|---|
| JDK | 17 (`java.release=17`) | not re-run. Recorded: `.claude/.last-test-run` has `java.version=17.0.20.1` (observed with `cat`) |
| sbt | pinned `1.13.0` in `project/build.properties` | not re-run. Recorded: marker has `sbt.version=1.13.0`, `scala.version=3.3.7` |
| Terraform | `~> 1.17.0`, AWS provider `= 6.73.0` | `terraform version` printed `Terraform v1.17.2` on `darwin_arm64` |
| bash, jq, git | scripts and hooks | used below |
| Docker | only for `sbt dockerLocal`, `scripts/package.sh` and the local smoke test | NOT REPLAYED |
| AWS CLI and an AWS account | only for cloud steps. The approved environment is `course`, Region `us-east-2` ([`docs/agents.md`](docs/agents.md) section 8). The account number is not recorded in the repository: it is supplied at run time through `TF_VAR_allowed_account_ids` | not needed for the offline checks |
| Claude Code | to replay the agentic workflow (section 13) | not needed to build or test |

Environment variable names only, never values: `SC_OPS_AWS_REGION`, `SC_OPS_AWS_PROFILE_VAR`, `TF_VAR_allowed_account_ids`, `TF_VAR_name_suffix`, `TF_VAR_budget_alert_emails`, `TF_VAR_deployment_trusted_principal_arns` ([`infra/terraform/README.md`](infra/terraform/README.md), "Values supplied at plan time"); `SCHOLARCHAIN_CONFIG_FILE`, `SC_API_QUERY_TOKEN`, `SC_API_READ_TOKEN` for the services ([`docs/services.md`](docs/services.md) sections 7 and 14).

## 4. Build commands

Run from the repository root. The aliases are in [`build.sbt`](build.sbt). All commands in this section are NOT REPLAYED (sbt and Docker are not run by this documentation step). Run one sbt JVM at a time (`docs/agents.md` section 16 rule 2).

```bash
sbt fmt            # rewrites files: scalafmtAll, scalafmtSbt
sbt packageJobs    # hadoop/assembly and sparkAnalytics/assembly (Hadoop and Spark job jars)
sbt dockerLocal    # services/assembly then a local image scholarchain-services:local; needs Docker; pushes nothing
bash scripts/package.sh [--allow-dirty]   # both builds in one sbt call, records checksums under target/packages/<revision>/
```

`scripts/package.sh` refuses a dirty tree (exit 2) unless `--allow-dirty` is given, and the record then says `deployable=false` (script header). Recorded run in Phase 13: `SCHOLARCHAIN RESULT package.sh OK exit=0 revision=29f010ac17b853f7e6630aa2670913b9d665236d-dirty deployable=false` (from `target/phase13-logs/package.log`, git-ignored, so absent on a fresh clone; quoted in [`docs/agent-runs/phase-13/`](docs/agent-runs/phase-13/) reports).

## 5. Local test commands

The definition of done is `sbt check` ([`CLAUDE.md`](CLAUDE.md)): format checks, `verifyLedger`, compile, test compile, then `markTestRun`, which runs every project's tests and writes `.claude/.last-test-run` only if they pass.

```bash
sbt check                 # NOT REPLAYED. Recorded duration: 1418 s (Phase 10), 1611 s (Phase 11)
sbt core/test             # one project; ids: core, hadoop, entityResolution, sparkAnalytics, storage, rag, services, crossModuleTests, datasetValidation
bash scripts/check.sh     # the nine-gate full check, runs one sbt check inside; NOT REPLAYED
bash scripts/tests/run-script-tests.sh    # offline script harness, gate 9 of check.sh; NOT REPLAYED here
```

Recorded results:

- `scripts/check.sh` at the end of Phase 15 (2026-11-22): exit 0, 3379 tests succeeded, 0 failed, 4 canceled. The record states the 4 canceled tests are AWS tests skipped by default. This author did not read the cancel reason. Source: [`docs/agent-runs/phase-15/human-decision.md`](docs/agent-runs/phase-15/human-decision.md).
- Script harness: `SCRIPT-TESTS RESULT passed=96 failed=0 skipped=0` ([`docs/agents.md`](docs/agents.md) section 8, dated note of 2026-11-20).
- LATEST full check, clean clone (test-engineer, 2026-11-29 UTC, PASSED): `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=1ea04e3aa6def473ac6e5bac16d4362fa2dad725 tree=clean`, EXIT=0, START 2026-11-29T04:20:30Z, END 04:39:35Z; nine `Tests:` lines 1236, 149 (1 canceled), 108, 76, 438 (22 canceled), 335, 231 (6 canceled), 711 (27 canceled), 44 (8 canceled): 3328 succeeded, 0 failed, 64 canceled (my sums); script tests `passed=95 failed=0 skipped=1`; tfsec 0 high, 17 results; sbt `Total time: 1043 s`; the exit-141 preflight anomaly did not recur (the tfsec version line is still empty). Not verified by it: ORCID sample content, checksums and script behaviour, and the ORCID DOI enrichment path (those tests cancel in a clone). Log sha256 `c8887e12db2e0325c3ad7c729b2e49ce83d35c31ef3273c2b41a207b47beccbe`, git-ignored. Details: [`docs/release-manifest.md`](docs/release-manifest.md) section 12.
- Earlier clean-clone full checks (test-engineer, 2026-11-29 UTC, both FAILED, kept as history): `SCHOLARCHAIN RESULT check.sh FAIL exit=5 failed_gates=1 sha=7c3b067ec87a5d953b2e0bbf559f062022ccb928 tree=clean` (1 test failed, 55 canceled) and `SCHOLARCHAIN RESULT check.sh FAIL exit=5 failed_gates=1 sha=d4040740d0c3ee084a7c2b0541c70c29c454298a tree=clean` (8 tests failed in `datasetValidation`, 56 canceled). Cause: git-ignored input data is absent from a clone (`datasets/samples/orcid/*.json`, `.gitignore` line 28, and the Phase 6 to 8 exports). To reproduce the green check you need that data in the tree. `datasets/scripts/fetch-orcid-sample.sh` fetches the ORCID files and needs network (not replayed here); how to regenerate the exports is UNVERIFIED. Details: [`docs/release-manifest.md`](docs/release-manifest.md) section 12.
- Phase 17 dirty-tree full check (test-engineer, 2026-11-23; the only green DIRTY-TREE full check, at `7c7e0b5`, before the test changes of `d404074` and `1ea04e3`; it ran with git-ignored data present and is not a clean-checkout result; the clean-clone check above is later): `SCHOLARCHAIN RESULT check.sh OK exit=0 sha=7c7e0b5b59b93519def624a00c9556a135b1b7b4 tree=dirty`, EXIT=0, WALL_SECONDS=1136, sbt gate 1104 s. Nine `Tests:` lines succeeded 1236, 150, 108, 76, 456 (4 canceled), 335, 237, 738, 52 (sum 3388), 0 failed, 4 canceled. SCRIPT-TESTS passed=96 failed=0 skipped=0. tfsec: 0 high, 17 non-high findings. The tree was dirty because of uncommitted Phase 17 documents only, and no clean-checkout `sbt clean check` was run. Source and statuses: [`docs/release-manifest.md`](docs/release-manifest.md) section 8 (log `target/phase17-logs/check.log` is git-ignored).

Offline checks the author replayed on 2026-11-23, all **Observed**:

| Command | Output |
|---|---|
| `bash -n` on the 19 files in `scripts/*.sh`, `scripts/lib/*.sh`, `scripts/tests/*.sh`, `.claude/hooks/*.sh` | 19 files, none printed an error |
| `jq empty .claude/settings.json .mcp.json` | exit 0 (the following `echo jq-ok` printed `jq-ok`) |
| `CLAUDE_PROJECT_DIR="$PWD" bash .claude/hooks/validate-agent-files.sh --all < /dev/null` | `validate-agent-files: OK (18 agents, 5 hooks, 5 commands)`, exit 0 |
| `terraform fmt -check -recursive infra/terraform` | exit 0 (`fmt_exit=0`) |
| `terraform validate` in `infra/terraform/environments/course` | `Success! The configuration is valid.` (the directory already held initialised providers) |

The Phase 16 evaluation recorded 108 ER evaluator tests and 190 graph-related tests passing ([`docs/phase-16-evaluation.md`](docs/phase-16-evaluation.md) section 0).

## 6. Terraform plan commands

The Terraform root is [`infra/terraform/environments/course`](infra/terraform/environments/course/). `terraform apply` and `terraform destroy` are denied to every agent and are run by the human architect outside agent sessions ([`docs/agents.md`](docs/agents.md) section 7).

Offline, no AWS call. Only `fmt` and `validate` were replayed (section 5). `init` was not replayed:

```bash
terraform fmt -check -recursive infra/terraform
cd infra/terraform/environments/course
terraform init -backend=false -lockfile=readonly     # downloads the providers named in .terraform.lock.hcl; no state, no AWS call
terraform validate
```

Reviewable plan against the real account. It reads the AWS account, so it needs the human's approval. NOT REPLAYED in Phase 17 (human decision 2): there was no successful `plan.sh` run; one refused non-executor invocation (`./scripts/plan.sh --help`, exit 2, argument-parse refusal, no cloud effect visible in the output) is disclosed in [`docs/runbook.md`](docs/runbook.md) section 1.1.

```bash
export TF_VAR_allowed_account_ids='["<account id>"]'      # supplied by the human, not recorded in the repository
export TF_VAR_name_suffix=<4 to 10 lowercase letters or digits>
export TF_VAR_budget_alert_emails='["<address>"]'
export TF_VAR_deployment_trusted_principal_arns='["<IAM user or role ARN>"]'
scripts/plan.sh      # refuses a dirty tree, pins the image tag to HEAD, saves a plan under target/terraform-plans, prints its sha256
```

`plan.sh` never applies (header lines 1 to 19). Plan records: [`reports/deployments/2026-11-15-plan-course-b338593.md`](reports/deployments/2026-11-15-plan-course-b338593.md) and [`reports/deployments/2026-11-16-plan-course-b0107b5.md`](reports/deployments/2026-11-16-plan-course-b0107b5.md). The `b0107b5` commit message records the plan as 135 add, 0 change, 0 destroy, and the human applied it by hand ([`docs/agent-runs/phase-14/human-decision.md`](docs/agent-runs/phase-14/human-decision.md), which also records the plan sha256). Module description, cost table and residuals: [`infra/terraform/README.md`](infra/terraform/README.md).

## 7. Deployment path

Deployment is a human-gated sequence. The registered scripts and their executors are in [`docs/agents.md`](docs/agents.md) section 8. The one approved environment is `course` in `us-east-2`. Defaults keep billable resources off: `enable_neptune`, `enable_emr_mapreduce` and `enable_emr_spark` stay false and `services_desired_count` stays 0 until the human decides otherwise (same section).

1. `scripts/plan.sh` produces the saved plan and prints its sha256.
2. The human reviews the plan and applies the saved plan by hand, outside any agent session.
3. `scripts/deploy.sh --stage release --plan-file <path> --i-am-the-human-architect-and-approve-plan <sha256> [--skip-build]` builds and pushes the services image tagged with the full Git SHA, points the ECS service at the Terraform-registered task definition, waits, verifies, and writes `target/releases/release-<UTC>-<sha>.txt` (script header).
4. The human fills the three Secrets Manager records out of band, then raises `services_desired_count` through a Terraform apply.
5. `scripts/smoke-test.sh` checks the deployed revision (cloud mode) or runs the container checks (`--local`).
6. Rollback: `scripts/rollback.sh --previous-sha <sha> --i-am-the-human-architect-and-approve-rollback <same sha>` (image only).

Recorded outcomes. None was replayed in Phase 17 (no cloud call, human decision 2):

- Release of `b0107b5` in Phase 14: `SCHOLARCHAIN RESULT deploy.sh OK exit=0 stage=release sha=b0107b54406217de8a3f2dd7011b48b22548dcab`, pasted by the human ([`docs/agent-runs/phase-14/human-decision.md`](docs/agent-runs/phase-14/human-decision.md)).
- Release of `222e17a` on 2026-11-18, digest `sha256:daed02a7558957126963b5605db5c17a627de55bac5e4333af1449eb406a2fea`, one Fargate task for about 5 minutes (computed), then desired count back to 0 ([`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md)).
- Local container smoke test in Phase 13: `SCHOLARCHAIN RESULT smoke-test.sh OK exit=0 mode=local failed_checks=0 passed_checks=11`, from a dirty-tree image ([`docs/services.md`](docs/services.md) section 14).
- No rollback has run. The rollback target for the first release was recorded as `UNKNOWN` (Phase 14 human decision), and the cloud path of `rollback.sh` is UNVERIFIED.
- More detail: [`docs/infrastructure.md`](docs/infrastructure.md). The runbook is the Phase 17 deliverable `docs/runbook.md` (see the [deliverable index](docs/deliverable-index.md)).

## 8. Bounded data-run path

The fetch and the local runs need no cloud call.

1. Fetch bounded samples (network access to the pinned public sources; NOT REPLAYED): `datasets/scripts/fetch-dblp-sample.sh [--dry-run | --offline-check | --full | --help]`, and the matching `fetch-crossref-sample.sh`, `fetch-openalex-sample.sh`, `fetch-orcid-sample.sh` in the same directory. The DBLP script requests only a byte range of the pinned release (script header). Schemas: [`datasets/schemas/`](datasets/schemas/). Samples: [`datasets/samples/`](datasets/samples/).
2. A local run of one stage on a sample (Hadoop job, entity resolution, Spark analytics) is launched through sbt test-classpath `runMain` or plain `java -cp`. No packaged single command exists. The recorded invocations, NOT REPLAYED by this author, are in [`docs/hadoop-jobs.md`](docs/hadoop-jobs.md) (line 310) and [`docs/spark-jobs.md`](docs/spark-jobs.md) (lines 715 and 725). `sbt hadoop/runMain` does not work because the Hadoop dependencies have `Provided` scope (hadoop-jobs.md line 310).
3. Bounded cloud pipeline on EMR. The human must enable EMR and approve a cost estimate first (`docs/agents.md` section 7). Executor: deploy-engineer.

   ```bash
   scripts/run-bounded-pipeline.sh --phase hadoop|spark --pipeline-spec <file> \
     --dataset-id dblp --dataset-version 2026-11-01 --sample-size <1..100000> \
     [--run-id <run-uuid4>] [--timeout-seconds <n, max 14400>] --i-acknowledge-the-usd-25-budget
   ```

   It creates and resizes no cluster, refuses a cluster above the approved baseline, and writes a provenance record (script header lines 1 to 87). Specs: [`scripts/pipeline-specs/`](scripts/pipeline-specs/). NOT REPLAYED in Phase 17, and a cloud rerun is outside the Phase 17 scope (human decision 2). Recorded runs: the 10k Spark job on 2026-11-19, and the scaled and concurrent windows on 2026-11-20 and 2026-11-21 ([`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md)).
4. Experiment manifests are dry-run validated with `scripts/run-experiment.sh --manifest experiments/manifests/<name>.yaml`. `--execute` is refused in every case (script header). Raw results are under [`experiments/raw/`](experiments/raw/) and summaries under [`reports/experiments/`](reports/experiments/).
5. Evidence archive: `scripts/archive-evidence.sh` (executor documentation-engineer, S19). Not run in this step.

## 9. Query examples

The routes, scopes and error codes are in [`docs/api-reference.md`](docs/api-reference.md). The examples use the committed files under [`modules/services/src/test/resources/examples/`](modules/services/src/test/resources/examples/).

Request body (`query-request.json`, quoted):

```json
{
  "question": "How many coauthors does Ada Lovelace have?",
  "mode": "AUTO"
}
```

A call. NOT REPLAYED in Phase 17, because it needs a running service and a bearer token. Only the variable name appears here, never a value:

```bash
curl --noproxy '*' -sS -X POST "$SERVICE_URL/v1/query" \
  -H "Authorization: Bearer $SC_API_QUERY_TOKEN" \
  -H "Idempotency-Key: $(uuidgen | tr 'A-Z' 'a-z')" \
  -H "Content-Type: application/json" \
  -d '{"question":"How many coauthors does Ada Lovelace have?","mode":"ASYNC"}'
```

`ASYNC` returns `202` with a job link, and `GET /v1/jobs/{jobId}/result` returns the answer. The example `query-response-answered.json` shows `outcome: ANSWERED`, claims with `evidenceIds`, `provenance` (dataset ID and version, record ID, pipeline run ID, transformation ID) and `identityConfidence.calibration: UNCALIBRATED`. `GET /v1/evidence/{evidenceId}` returns an evidence item with its graph path and source URIs (`evidence.json`). `GET /v1/explain/{queryId}` returns the persisted audit.

A real run of the same shape: on 2026-11-18 a deployed task answered "How many coauthors does Jiawei Han 0001 have?" with `outcome ANSWERED`, a claim of 9 distinct coauthors in window `range-2015-2025`, `verificationStatus VERIFIED`, and the evidence and explain routes returned 200. This is orchestrator-reported, outputs were cut at fixed lengths, and correctness against DBLP was not checked ([`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md)).

Local run: `Main` takes `--export-dir <dir> --spark-run <run id> [--port <n>] [--uri-prefix-map <from>=<to>]` and binds `127.0.0.1` by default ([`docs/services.md`](docs/services.md) section 14). The local run uses a deterministic rule model and in-memory stores. The cloud run recorded a hosted model `claude-haiku-5-5` and embedder `voyage-4-lite.v1-d256`. The spec's gate "query and evidence examples work" was not re-run in Phase 17.

## 10. Cleanup path

Cleanup is a two-step plan prepared by `scripts/cleanup.sh` and applied by the human. The script never applies or destroys and makes no AWS deletion call (header lines 1 to 17).

```bash
scripts/cleanup.sh --step 1 --i-am-the-human-architect-and-approve-cleanup course   # plan with cleanup_mode=true
scripts/cleanup.sh --step 2 --i-am-the-human-architect-and-approve-cleanup course   # plan the destroy, list every resource
```

The human sets `cleanup_mode`, reviews each plan and runs the apply. The EMR-owned endpoint `emr-service-vpce` has to be deleted by hand before the destroy plan, as the human did in the Phase 15 windows ([`docs/infrastructure.md`](docs/infrastructure.md) section 15). The runbook is the Phase 17 deliverable `docs/runbook.md`.

**Status: not rehearsed.** `scripts/cleanup.sh` has not been run against the account. The spec asks for a rehearsal and for resource inventories before and after cleanup (deliverable D20). Neither exists, and by human decision 2 none is produced in Phase 17. Observed 2026-11-23: `ls target/terraform-plans | grep -i clean` printed nothing. Each EMR window ended with a verified teardown of the clusters and the interface endpoint (Phase 15 human decision). The base environment applied in Phase 14 has not been destroyed, and its current state in the account is not recorded in the repository.

## 11. Known limitations

Each item points to the file that holds the detail.

- **Cleanup not done (D20 partial).** No cleanup rehearsal and no before and after inventory (D20), and no demonstration video (D19). Update 2026-11-30: the demonstration video now exists, "ScholarChain demo final", about 9 minutes 41 seconds, at https://www.youtube.com/watch?v=dB-O5cd6D6s (link only, not stored in the repository; narration content UNVERIFIED by any agent). Update 2026-11-30: D20 is PARTIAL; a before-state inventory exists ([`docs/d20-cleanup-inventory.md`](docs/d20-cleanup-inventory.md)), and no cleanup and no after-state inventory exist. See the [deliverable index](docs/deliverable-index.md).
- **A fresh clone passes the full check only because data-dependent tests cancel** (2026-11-29: two clean-clone runs failed, exit 5, then the third at `1ea04e3` passed with 64 canceled; see [`docs/release-manifest.md`](docs/release-manifest.md) section 12). The 8 `datasetValidation` tests and `BoundedDoiEnrichmentIntegrationSpec` cancel when the git-ignored `datasets/samples/orcid/*.json` are absent (`.gitignore` line 28, rights unresolved), so ORCID sample content, checksums, script behaviour and the ORCID DOI enrichment path are verified only on a machine that holds those files. The 64 cancels also include tests for absent git-ignored Phase 6 to 8 exports and 4 `AwsIntegrationSpec` tests. The tracked repository is not self-sufficient for full coverage. The main-tree marker `.claude/.last-test-run` predates the `1ea04e3` test change; the human may refresh it with `sbt check`.
- **Spec gates not met in the Phase 17 offline scope** (human decision 3): the clean-checkout gate is MET WITH CAVEATS (previous item), the archived plan versus deployed environment comparison (no successful `plan.sh` run; one refused non-executor invocation, `./scripts/plan.sh --help`, exit 2, see [`docs/runbook.md`](docs/runbook.md) section 1.1), a bounded pipeline rerun, a cloud rerun of the query and evidence examples, and the cleanup rehearsal were NOT RUN in this documentation step. The final review verdict and the final test run are produced later in Phase 17.
- **Evaluation is partial** ([`docs/phase-16-evaluation.md`](docs/phase-16-evaluation.md)): retrieval and answer quality (groups 3 and 4) were not run, no p50, p95 or p99 latency exists anywhere in the repository, and the ER gold labels are model-suggested and human-reviewed, not independent annotation.
- **Elasticity** was shown in one concurrent-jobs window (n = 1, cause INFERRED). An earlier scaled window showed no scale-out, and the 50k cloud run was not run ([`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md)).
- **Identity confidence is UNCALIBRATED.** The match policy `er-researcher-v1` is untuned ([`docs/entity-resolution.md`](docs/entity-resolution.md)).
- **Services:** the cloud service served a baked export from a single replica (human decision, Phase 15), with static bearer tokens over plain HTTP, Pekko HTTP 1.3.0 without the 1.4.x parser hardening, and an incomplete vulnerability review ([`docs/services.md`](docs/services.md) section 17). The Neptune openCypher test was never run on a real engine (accepted residual, Phase 15 human decision).
- **Agent system:** items marked UNVERIFIED stay open: the hook field `agent_type`, the `SubagentStop` registration, the MCP grant syntax and the version pins ([`docs/agents.md`](docs/agents.md) section 14). Corrections to `docs/agents.md` are routed to factory-engineer.
- **Cost:** console readings relayed on 2026-11-23 total USD 5.64 (AWS 5.62, Anthropic 0.02, Voyage 0). Whether they are before credits is unconfirmed, and the cumulative figure against the USD 25 cap is not reconciled ([`docs/agent-runs/phase-15/cost-ledger.md`](docs/agent-runs/phase-15/cost-ledger.md), [`docs/agent-runs/phase-15/human-decision.md`](docs/agent-runs/phase-15/human-decision.md)).
- **Review limits:** reviewers read code and ran nothing. Registered scripts were checked offline and by use ([`docs/agents.md`](docs/agents.md) section 8, risks R1 to R10).

## 12. Documentation map

| Topic | File |
|---|---|
| Deliverables D01 to D20 and their status | [`docs/deliverable-index.md`](docs/deliverable-index.md) |
| REST route reference | [`docs/api-reference.md`](docs/api-reference.md) |
| Services detail: auth, idempotency, jobs, limits, tests | [`docs/services.md`](docs/services.md) |
| Infrastructure and scripts | [`docs/infrastructure.md`](docs/infrastructure.md), [`infra/terraform/README.md`](infra/terraform/README.md) |
| Evaluation (Phase 16) | [`docs/phase-16-evaluation.md`](docs/phase-16-evaluation.md) |
| Adversarial testing | [`docs/adversarial-testing.md`](docs/adversarial-testing.md) |
| Cloud and EMR records | [`docs/cloud-run-2026-11-18.md`](docs/cloud-run-2026-11-18.md), [`docs/emr-elasticity-attempt-2026-11.md`](docs/emr-elasticity-attempt-2026-11.md) |
| AWS emulator for storage tests | [`docs/aws-emulator.md`](docs/aws-emulator.md), [`docs/aws-emulator-runbook.md`](docs/aws-emulator-runbook.md) |
| Phase 17 documents written by other documentation tasks | [`docs/final-report.md`](docs/final-report.md), [`docs/architecture.md`](docs/architecture.md), [`docs/data-lineage.md`](docs/data-lineage.md), [`docs/threat-model.md`](docs/threat-model.md), [`docs/service-limits.md`](docs/service-limits.md), [`docs/runbook.md`](docs/runbook.md), [`docs/evaluation.md`](docs/evaluation.md), [`docs/demo-script.md`](docs/demo-script.md); [`docs/release-manifest.md`](docs/release-manifest.md) (the release manifest). Existence is in the [deliverable index](docs/deliverable-index.md) |
| Phase evidence | [`docs/agent-runs/`](docs/agent-runs/), audit [`docs/agent-runs/evidence-audit.md`](docs/agent-runs/evidence-audit.md), ledger [`docs/agent-runs/provenance-ledger.md`](docs/agent-runs/provenance-ledger.md) |

## 13. Agentic workflow

The rules are in [`CLAUDE.md`](CLAUDE.md) and [`docs/agents.md`](docs/agents.md). This README does not restate them. There are 18 agent definitions in [`.claude/agents/`](.claude/agents/) (`ls .claude/agents | wc -l` printed `18`), five commands in [`.claude/commands/`](.claude/commands/) and the hooks in [`.claude/hooks/`](.claude/hooks/). The report contract every agent ends with is in [`docs/agent-runs/README.md`](docs/agent-runs/README.md).

To replay a phase: start `claude` at the repository root in a fresh session, paste the phase's `prompt.md` or `work-order.md` from `docs/agent-runs/phase-NN/`, name the owner with `Use the <agent> agent to ...`, then run the gates that phase recorded. Hook probes run only inside a Claude Code session. Replaying an agent session was not done in Phase 17. The agent-file validation command is the one in section 5 and only reads files.

Invoking each agent. The stage and owned paths come from [`docs/agents.md`](docs/agents.md) sections 3 and 6. The verification column is that agent's own gate; the one full `sbt check` per phase is run by the last owner (`docs/agents.md` section 16 rule 1). The invocation text is a template: replace the task after "to". Concrete task texts used in earlier phases are in each phase's `prompt.md`.

| Agent (file in `.claude/agents/`) | Stage | Owns | Invocation template | Verification |
|---|---|---|---|---|
| `factory-engineer` | S00 | constitutional files | `Use the factory-engineer agent to draft <constitutional diff> for human ratification.` | human ratification, `validate-agent-files.sh --all` |
| `build-engineer` | S01 | `build.sbt`, `project/*`, `packaging/**` | `Use the build-engineer agent to <build change>.` | `sbt check` |
| `domain-engineer` | S02 | `modules/core/**` | `Use the domain-engineer agent to <shared record change>.` | `sbt core/test` |
| `dataset-engineer` | S03 | `datasets/**` | `Use the dataset-engineer agent to <dataset task>.` | `sbt datasetValidation/test` |
| `hadoop-engineer` | S04 | `modules/hadoop/**` | `Use the hadoop-engineer agent to <MapReduce task>.` | `sbt hadoop/test` |
| `entity-resolution-engineer` | S05 | `modules/entity-resolution/**` | `Use the entity-resolution-engineer agent to <matching task>.` | `sbt entityResolution/test` |
| `spark-engineer` | S06 | `modules/spark/**` | `Use the spark-engineer agent to <graph task>.` | `sbt sparkAnalytics/test` |
| `storage-engineer` | S07, S09 | `modules/storage/**` | `Use the storage-engineer agent to <adapter or loader task>.` | `sbt storage/test` |
| `rag-engineer` | S08, S10 | `modules/rag/**`, `prompts/**` | `Use the rag-engineer agent to <runtime task>.` | `sbt rag/test` |
| `service-engineer` | S11 | `modules/services/**` | `Use the service-engineer agent to <service task>.` | `sbt services/test` |
| `test-engineer` | S12 | `tests/**`, runs `scripts/check.sh` | `Use the test-engineer agent to <test task>.` | `sbt crossModuleTests/test`; `scripts/check.sh` as last owner |
| `code-reviewer` | S13 | nothing (read-only) | `Use the code-reviewer agent to review <scope> and return a verdict with file and line evidence.` | none (no Bash) |
| `infra-engineer` | S14 | `infra/terraform/**`, `scripts/**` | `Use the infra-engineer agent to <Terraform or script change>.` | `terraform fmt`, `validate`, `bash -n` |
| `deploy-engineer` | S15 to S17 | `reports/deployments/**` | `Use the deploy-engineer agent to run <registered script> for <approved plan>.` | script exit code and smoke test; human approval first |
| `experiment-engineer` | S18 | `experiments/**`, `reports/experiments/**` | `Use the experiment-engineer agent to <manifest task>.` | `scripts/run-experiment.sh` in dry mode; raw results immutable |
| `documentation-engineer` | S19 | `README.md`, `docs/**` (except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**`) | `Use the documentation-engineer agent to <document task>.` | link check and command replay |
| `incident-responder` | S20 | `docs/incidents/**` | `Use the incident-responder agent to diagnose <incident>.` | read-only commands |
| `dependency-updater` | S21 | `project/dependency-ledger*`, `reports/dependencies/**` | `Use the dependency-updater agent to assess <version change>.` | `sbt check` (includes `verifyLedger`) |

Slash commands under [`.claude/commands/`](.claude/commands/): `deploy.md` (deploy-engineer, S16), `rollback.md` (deploy-engineer, S17), `run-pipeline.md` (deploy-engineer, S15), `experiment.md` (experiment-engineer, S18) and `incident.md` (incident-responder, S20), per `docs/agents.md` section 6.
