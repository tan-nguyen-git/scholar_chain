# ScholarChain agent system: shared operating rules

Status: DRAFT. This file is constitutional. It takes effect only after human ratification and a session restart. Until then it is a proposal.

This file is shared project memory. It holds stable facts and conventions. Role rules live in `.claude/agents/<name>.md`. Per-run details never go here.

## 1. Topology

- The main Claude Code session is the orchestrator. It is not a file under `.claude/agents/`.
- The orchestrator interprets human intent, selects the owner from section 6, passes the work order, reads reports, routes BLOCKED-ON items, and presents results to the human architect.
- The orchestrator must not perform a specialist's work inline.
- Subagents do not invoke one another. All routing passes through the orchestrator. A subagent may name another owner in its report. It may not call that owner.
- Each subagent starts in a fresh context with its role file, `CLAUDE.md`, this file, the current work order, and any prior reports pasted into the work order.
- A blocked agent returns `STATUS: BLOCKED-ON` with evidence and `BLOCKED-ON OWNER`. The orchestrator routes the dependency, validates the repair, and reruns the blocked agent in a fresh context.
- No agent approves its own work. Review is performed by `code-reviewer`, and tests by `test-engineer` or the owner's own test suite as the gate requires.

## 2. Control rules

1. One artifact class has exactly one creating and owning agent (section 3).
2. An agent asked to edit another owner's artifact declines and names the owner.
3. Reviewer-class agents have no write tools.
4. Infrastructure authors plan. They do not apply or deploy.
5. Deployment operators execute approved scripts only in approved environments. They do not author those scripts.
6. Tests run before any implementation work is reported complete.
7. Dangerous commands are blocked by hooks and permission rules (section 10).
8. Constitutional files need human ratification and a fresh session before they take effect.
9. One project phase uses one fresh orchestrator session and normally one commit.
10. Agent reports, committed contracts, and repository artifacts are the only memory that crosses sessions.
11. A blocked agent returns BLOCKED-ON with evidence and the required owner.
12. No agent approves its own work.

## 3. One-writer ownership map

This table is authoritative. `.claude/hooks/guard-write-scope.sh` enforces the same owner assignments, and the two must agree. A change to either one is a constitutional change. Where the hook lists more specific globs than this table, the owners are the same. The hook takes the first matching row, so specific carve-outs come first. Rows above a broader row are named carve-outs (section 4).

| Artifact | Single writer | Notes |
|---|---|---|
| `.claude/.last-test-run` | sbt `markTestRun` task (build-engineer owns the task) | No agent writes it directly. Hook D7 and guard row O3 enforce this. |
| `CLAUDE.md` | factory-engineer | Constitutional |
| `docs/agents.md` | factory-engineer | Constitutional |
| `docs/agent-runs/README.md` | factory-engineer (Phase 1 seed only) | Named exception, section 9 |
| `docs/agent-runs/**` (other) | human architect | Human ratification records and human decisions. The orchestrator may assemble agent final reports here. No agent rewrites a human decision. |
| `.claude/agents/*` | factory-engineer | Constitutional |
| `.claude/hooks/*` | factory-engineer | Constitutional |
| `.claude/commands/*` | factory-engineer | Constitutional |
| `.claude/settings.json` | factory-engineer | Constitutional |
| `.mcp.json` | factory-engineer | Constitutional |
| `project/dependency-ledger*` | dependency-updater | Named carve-out from `project/*` |
| `reports/dependencies/**` | dependency-updater | Dependency update reports |
| `build.sbt` | build-engineer | |
| `project/*` (except the dependency ledger) | build-engineer | Includes `project/plugins.sbt` and `project/build.properties` |
| `.scalafmt.conf` | build-engineer | |
| `.gitignore` | build-engineer | |
| `packaging/**`, `Dockerfile*`, `docker-compose*`, `compose*` | build-engineer | Local compose files and container build definitions |
| `modules/core/**` | domain-engineer | Shared domain records, identifiers, serialization and configuration contracts, module contract tests (serialization, schema-version, and wire-format tests of the shared records) |
| `datasets/**` | dataset-engineer | Manifest, download and sampling scripts, schemas, license records, dataset validation tests |
| `modules/hadoop/**` | hadoop-engineer | MapReduce jobs, Hadoop integration tests, counters, rejected-record formats |
| `modules/entity-resolution/**` | entity-resolution-engineer | Blocking keys, match features, thresholds, calibration, match decision schemas |
| `modules/spark/**` | spark-engineer | Graph construction, graph analytics, evidence-path generation |
| `modules/storage/**` | storage-engineer | Loaders and adapters for S3, Neptune, DynamoDB, S3 Vectors, optional OpenSearch |
| `modules/rag/**` | rag-engineer | Query plans, retrieval fusion, evidence bundles, claim verification |
| `prompts/**` | rag-engineer | Runtime prompt and prompt-schema tree |
| `modules/services/**` | service-engineer | REST models, routes, health checks, runtime composition |
| `tests/**` | test-engineer | Adversarial, cross-module, integration, and end-to-end test territory, including cross-module contract tests in `tests/contracts` (producer and consumer agreement across modules). Module feature tests and module contract tests stay in the module tree and belong to the module owner. |
| `infra/terraform/**` | infra-engineer | Terraform environments and modules |
| `scripts/**` | infra-engineer | Plan, deploy, rollback, smoke-test, cleanup, and bounded pipeline scripts. Decided here; see section 4. Registered entries, hashes, and executors are in section 8. |
| `.github/workflows/**` | infra-engineer | Optional workflows that invoke approved scripts |
| `reports/deployments/**` | deploy-engineer | Deployment execution reports and release records |
| `reports/experiments/**` | experiment-engineer | Collected experiment summaries. Raw results are immutable. |
| `experiments/**`, `load-tests/**` | experiment-engineer | Experiment manifests, raw result collectors, load tests |
| `docs/incidents/**` | incident-responder | Diagnosis reports and incident records |
| `README.md` | documentation-engineer | |
| `docs/**` (except the rows above) | documentation-engineer | Includes the final report, diagrams, and demo script, which live under `docs/` |
| `reports/**` (other) | none | Unowned. Create nothing here until the orchestrator escalates and the human assigns an owner in a constitutional diff. |

Every controlled artifact class in the matrix has exactly one writer. The unowned row above is reported as a gap, not hidden.

## 4. Named carve-outs and decisions

These are deliberate. Each one resolves an overlap in the spec matrix. Each needs human ratification with this file.

1. `docs/agent-runs/README.md`: seeded by factory-engineer in Phase 1, then owned by documentation-engineer (section 9). The spec matrix at line 345 excludes `docs/agent-runs/**` from documentation-engineer. The human architect approved this exception for that one README only. Other files under `docs/agent-runs/**` stay human-owned.
2. `project/dependency-ledger*`: the matrix gives dependency-updater "version values in the approved dependency ledger", and gives build-engineer `project/*`. The ledger is carved out and owned by dependency-updater. build-engineer owns the rest of `project/`.
3. `.claude/.last-test-run`: the marker is written only by the sbt `markTestRun` task. No agent writes it.
4. `scripts/**`: the matrix gives infra-engineer "deployment, smoke-test, reproduction, cleanup scripts". `run-bounded-pipeline.sh` and the plan script are assigned here to infra-engineer as reproduction scripts. deploy-engineer executes these scripts and does not author them. Executors of the other registered scripts are named in section 8.
5. `prompts/**`: the matrix names "prompts" under rag-engineer. The runtime prompt tree is assigned there.
6. Embedding work is split by stage. Embedding generation (S08) belongs to rag-engineer. Vector index population (S09) belongs to storage-engineer.
7. `reports/deployments/**`: the matrix says "deployment execution reports and release records" without a path. The path is assigned here to deploy-engineer.
8. Rollback execution (S17) belongs to deploy-engineer. The matrix gives incident-responder "approved rollback and bounded recovery actions". That is narrowed here: incident-responder diagnoses and proposes, and deploy-engineer executes the approved rollback. This needs ratification as a matrix refinement.

## 5. Agent roster

Agent definition files, one per agent: `.claude/agents/factory-engineer.md`, `.claude/agents/build-engineer.md`, `.claude/agents/domain-engineer.md`, `.claude/agents/dataset-engineer.md`, `.claude/agents/hadoop-engineer.md`, `.claude/agents/entity-resolution-engineer.md`, `.claude/agents/spark-engineer.md`, `.claude/agents/storage-engineer.md`, `.claude/agents/rag-engineer.md`, `.claude/agents/service-engineer.md`, `.claude/agents/test-engineer.md`, `.claude/agents/code-reviewer.md`, `.claude/agents/infra-engineer.md`, `.claude/agents/deploy-engineer.md`, `.claude/agents/experiment-engineer.md`, `.claude/agents/documentation-engineer.md`, `.claude/agents/incident-responder.md`, `.claude/agents/dependency-updater.md`.

Tools are the frontmatter `tools:` field. Write scope and Bash scope are enforced by hooks and settings, not by frontmatter (section 10).

| Agent | Tools | Writes | Gate |
|---|---|---|---|
| `factory-engineer` | Read, Grep, Glob, Write, Edit, Bash | Constitutional files only | Human ratification |
| `build-engineer` | Read, Grep, Glob, Write, Edit, Bash | Build artifacts in section 3 | `sbt check`, code review |
| `domain-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/core/**` | Contract tests, `sbt check`, code review |
| `dataset-engineer` | Read, Grep, Glob, Write, Edit, Bash | `datasets/**` | Dataset validation, manifest review |
| `hadoop-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/hadoop/**` | Sample run, deterministic output checks |
| `entity-resolution-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/entity-resolution/**` | Gold-set evaluation, match-policy review |
| `spark-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/spark/**` | Spark tests, sample run, output invariants |
| `storage-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/storage/**` | Contract tests, bounded load test |
| `rag-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/rag/**`, `prompts/**` | Retrieval and groundedness evaluation |
| `service-engineer` | Read, Grep, Glob, Write, Edit, Bash | `modules/services/**` | API tests, `sbt check` |
| `test-engineer` | Read, Grep, Glob, Write, Edit, Bash | `tests/**` | Exact pass and fail report, no production edits |
| `code-reviewer` | Read, Grep, Glob | Nothing | Read-only verified verdict |
| `infra-engineer` | Read, Grep, Glob, Write, Edit, Bash, mcp__aws-api, mcp__terraform-docs | `infra/terraform/**`, `scripts/**`, `.github/workflows/**` | fmt, validate, plan, script syntax, security scan, human approval |
| `deploy-engineer` | Read, Grep, Glob, Write, Edit, Bash | `reports/deployments/**` | Approved plan, clean tree, smoke tests, rollback gate |
| `experiment-engineer` | Read, Grep, Glob, Write, Edit, Bash | `experiments/**`, `load-tests/**`, `reports/experiments/**` | Reproducible run, immutable raw results |
| `documentation-engineer` | Read, Grep, Glob, Write, Edit, Bash | `README.md`, `docs/**` | Link check, command replay, evidence review |
| `incident-responder` | Read, Grep, Glob, Write, Edit, Bash | `docs/incidents/**` | Human escalation for data, security, destructive actions |
| `dependency-updater` | Read, Grep, Glob, Write, Edit, Bash | `project/dependency-ledger*`, `reports/dependencies/**` | `sbt check`, vulnerability review, code review |

`mcp__aws-api` and `mcp__terraform-docs` are the MCP server grants for infra-engineer. The syntax for granting a whole MCP server in frontmatter is UNVERIFIED (section 14).

## 6. Lifecycle-to-agent routing table

Each lifecycle stage has exactly one owner. Stage IDs are used in reports. The orchestrator routes by stage. A work order names the stage ID.

| Stage ID | Lifecycle stage | Owner | Entry gate | Exit evidence | Command |
|---|---|---|---|---|---|
| S00 | Constitution: draft and maintain the control plane | `factory-engineer` | Human request | Validation output and human ratification | none |
| S01 | Build skeleton and `sbt check` | `build-engineer` | Ratified constitution | `sbt check` passes and the marker is written | none |
| S02 | Shared domain and configuration contracts | `domain-engineer` | S01 | Module contract tests and `sbt check` pass | none |
| S03 | Dataset manifest, acquisition, and validation | `dataset-engineer` | S02 manifest schema | Dataset validation tests and manifest review | none |
| S04 | Hadoop MapReduce ingestion and normalization | `hadoop-engineer` | S02 and S03 | Deterministic output checks and counters | none |
| S05 | Entity resolution and match policy | `entity-resolution-engineer` | S02 and S04 outputs | Gold-set evaluation and match-policy review | none |
| S06 | Spark graph construction and graph analytics | `spark-engineer` | S04 and S05 outputs | Spark tests and output invariants | none |
| S07 | Storage adapters and loaders | `storage-engineer` | S02 ports | Contract tests and bounded load test | none |
| S08 | Embedding generation | `rag-engineer` | S06 outputs | Embedding evaluation | none |
| S09 | Vector index population | `storage-engineer` | S08 outputs | Bounded load test | none |
| S10 | Runtime reasoning: query plans, retrieval, evidence, claim verification | `rag-engineer` | S07 and S09 | Retrieval and groundedness evaluation | none |
| S11 | REST services and runtime composition | `service-engineer` | S10 contracts | API tests and `sbt check` | none |
| S12 | Adversarial, cross-module, cross-module contract, and end-to-end tests. Also the execution of `scripts/check.sh`, the one full check of section 16 rule 1 (section 8) | `test-engineer` | Completed stage reports | Exact pass and fail report | none |
| S13 | Read-only review | `code-reviewer` | Implementation report and test output | Verified verdict with findings | none |
| S14 | Terraform and operational script authoring | `infra-engineer` | Approved requirements | fmt, validate, read-only plan, script syntax, security scan | none |
| S15 | Bounded pipeline execution through approved scripts: every run of a registered script that section 8 assigns to S15 (`scripts/run-bounded-pipeline.sh` and `scripts/package.sh`), every multi-stage pipeline run, and every `emr-sample` or other cloud run. A `local` run of one stage's own code on a bounded sample in the repository is part of that stage, not S15: its owner (hadoop-engineer S04, entity-resolution-engineer S05, spark-engineer S06, storage-engineer S07 and S09) may run it with no cloud access, no registered script, and `sbt check` passing, and it still writes provenance and counters and reports rejected records. | `deploy-engineer` | Approved script in the registry, section 8 | Run record with counts and provenance | `.claude/commands/run-pipeline.md` |
| S16 | Deployment, including the registered scripts `plan.sh`, `deploy.sh`, `smoke-test.sh`, and `cleanup.sh` (section 8) | `deploy-engineer` | Human approval of plan and cost, clean tree | Smoke test results and release record | `.claude/commands/deploy.md` |
| S17 | Rollback, including the registered scripts `rollback.sh` and `smoke-test.sh` (section 8) | `deploy-engineer` | Human approval, recorded previous release SHA | Rollback record and smoke tests | `.claude/commands/rollback.md` |
| S18 | Experiments and load tests, including the registered script `run-experiment.sh` (section 8) | `experiment-engineer` | Approved experiment manifest | Immutable raw results and reproduction record | `.claude/commands/experiment.md` |
| S19 | Documentation, evidence review, and demo, including the registered script `archive-evidence.sh` (section 8) | `documentation-engineer` | Completed stage reports | Link check and command replay | none |
| S20 | Incident diagnosis and recovery proposal | `incident-responder` | Incident report | Diagnosis report in `docs/incidents` | `.claude/commands/incident.md` |
| S21 | Dependency version maintenance | `dependency-updater` | Ledger change request | `sbt check`, vulnerability review, code review | none |

Command coverage: `.claude/commands/deploy.md`, `.claude/commands/rollback.md`, `.claude/commands/incident.md`, `.claude/commands/run-pipeline.md`, and `.claude/commands/experiment.md` are all listed above.

Feature tests are not a separate stage. Each module owner writes feature tests inside its own stage (S02 to S11). Adversarial and cross-module tests are S12.

## 7. Escalation rules

The orchestrator stops and asks the human architect before any of the following. No agent may proceed on its own.

| Category | Rule | Who decides | Who may draft |
|---|---|---|---|
| Constitutional change | Any edit to a file in section 3 marked constitutional, including tools, ownership, permissions, hooks, and MCP servers | Human ratification, then session restart | `factory-engineer` |
| Data destruction | Deleting or overwriting raw snapshots, curated data, graph data, vector indexes, tables, buckets, or ECR images | Human architect | Owner proposes. No agent executes. |
| Security change | IAM, KMS, Secrets Manager, public access, security groups, secret handling, permission or hook loosening | Human architect | `infra-engineer` for infrastructure. `factory-engineer` for permissions and hooks. |
| Terraform apply | Any apply, including the saved-plan apply. Floor invariant: `terraform apply` and `terraform destroy` are denied to every agent. | Human architect runs the apply outside agent sessions | `infra-engineer` authors and produces the plan |
| Deployment | Any deploy, rollback, or cleanup in an environment | Human approves the plan, cost, and clean tree. `deploy-engineer` executes the approved script. | `deploy-engineer` executes. `infra-engineer` authors scripts. |
| Expensive scale change | EMR instance counts or scale-out, Neptune capacity, ECS desired counts above the approved baseline, large Bedrock usage | Human approves with a cost estimate | Owner proposes with the estimate |
| Ambiguous ownership | Two owners claim the artifact, or none does, or a stage has no owner | Orchestrator returns to the human | Any agent reports BLOCKED-ON OWNER: orchestrator |
| Force push and history rewrite | Floor invariant: denied to every agent | Human architect performs it, if ever | None |
| Destructive AWS operations | Floor invariant: denied to every agent | Human architect | Owner proposes a Terraform change |

## 8. Approved scripts and environments

Registry status: PROPOSED 2026-11-15 (drafted 2026-11-13 by factory-engineer, executor and environment decisions by the human architect on 2026-11-15). It takes effect only after human ratification and a session restart. Until then the registry is EMPTY and no script or environment is approved. Dated note, 2026-11-20: the sha256 of `scripts/run-bounded-pipeline.sh` was updated after commit 17dc04f (a one-line fix of the capacity step; it has not had a separate independent code review: it is verified by use, since the script ran in cloud windows on 2026-11-19 and 2026-11-20, and the offline script tests passed on the final tree: 96 passed, 0 failed, check.sh exit 0). The capacity step uses `list-instances`, because `aws emr list-instance-groups` does not exist. The ten script headers still say AUTHORED, NOT REGISTERED (risk R9). On 2026-11-20 experiment-engineer ran `scripts/run-experiment.sh` in dry mode against the scaled manifest: DRY_RUN_VALIDATED, exit 0. G1 and G5 fail by design in that mode. A script enters this registry only by a constitutional diff from factory-engineer, after infra-engineer authors it and it passes the syntax and security checks. An environment enters only after human ratification. A registered script is approved only while its file matches the recorded sha256. A script whose hash differs is unregistered until a new constitutional diff records the new hash. The hash gate is a documentation control: nothing verifies sha256 at run time (risk R1, below). Dated note, 2026-11-21 (OBSERVED, use evidence only; RELAYED where the source is the human): `scripts/run-bounded-pipeline.sh` was used again in a cloud window on 2026-11-21, in three invocations with distinct run identifiers and `SC_OPS_EMR_CORE_BASELINE=3`, with the same behaviour as before. The registered hash is unchanged (`e01a14f9...`, as in the table) and the registration status is unchanged. In new terminal tabs the human had to export `AWS_PROFILE` and the `TF_VAR_*` variables again, and two runs stopped at preflight before creating anything (RELAYED). Source: `reports/experiments/exp-b-concurrent-window-results-v1.md` and `docs/emr-elasticity-attempt-2026-11.md` section 19. This is use evidence, not an independent review. The dated note of 2026-11-20 stays as written.

Human decision 1 (2026-11-15), executors: the split is kept. infra-engineer authors every script. deploy-engineer executes the scripts assigned to S15, S16, and S17. test-engineer executes `scripts/check.sh` under S12. experiment-engineer executes `scripts/run-experiment.sh` under S18. documentation-engineer executes `scripts/archive-evidence.sh` under S19. infra-engineer authors the scripts and runs no registered script. A run of any registered script by an agent other than its named executor is refused: that agent declines and returns BLOCKED-ON OWNER: the named executor. This agrees with `.claude/agents/infra-engineer.md`, which declines live execution (human decision, 2026-11-15, the infra-engineer exception is dropped). Each script has exactly one executing owner. A deploy-engineer script may serve more than one deploy-class stage (for example smoke-test.sh under S16 and S17). No stage has two owners.

Common facts for every entry: author infra-engineer. Mode 0755 (`-rwxr-xr-x`). Execution is on the ask list (`Bash(./scripts/*)`, section 10). No script runs `terraform apply` or `terraform destroy`. Nothing in this section widens a tool or an autonomy mode.

| Script | sha256 | Stage and executor | Contacts cloud | Human approval before run |
|---|---|---|---|---|
| `scripts/plan.sh` | a0a9ccf6a4312a001d05116e6e9bfa476eb779d99abebb53faf64a0d45d3a3b5 | S16, deploy-engineer | Yes (terraform init and plan read the AWS account) | Yes (ask list, and the plan is human-reviewed before any apply) |
| `scripts/deploy.sh` | 1d2224fa213b849b77b8eb141b501911e75bcd4dc4d65bfaf8efe5167e1c1223 | S16, deploy-engineer | Yes (ECR, ECS, STS) | Yes (plan, cost, clean tree) |
| `scripts/rollback.sh` | 0276c70e6675ce696e1d9af8f445b1e1ba5faf43732346732107cd555558ecca | S17, deploy-engineer | Yes (ECS, STS) | Yes (recorded previous release SHA) |
| `scripts/smoke-test.sh` | 6b3d66c8220c6c4966d80dcf68d777468b4b09c3abb6688779e9968a36da62db | S16 and S17, deploy-engineer | Mode dependent: local mode makes no aws call, cloud mode does | Cloud mode yes, local mode ask list only |
| `scripts/cleanup.sh` | 2c229c5b239a9449e9341396665ef57f422bf979ba7e6928a96acb075f7e047c | S16 (cleanup is a deployment-class action, section 7), deploy-engineer | Yes (terraform plan -destroy, read-only; never runs destroy) | Yes (human sets `cleanup_mode`, below) |
| `scripts/run-bounded-pipeline.sh` | e01a14f942ba946f9506a59709de3a5e4ddc08e04162a6a0f4cfdae119348c1e | S15, deploy-engineer | Yes (S3, EMR, STS; may run `sbt packageJobs`) | Yes (scale and cost, section 7) |
| `scripts/package.sh` | be1904d2a15cf43410801694269554d856738c713df5efe672f8210b88266150 | S15, deploy-engineer | No (local sbt and Docker build; UNVERIFIED that dependency resolution is the only network use) | No beyond the ask list |
| `scripts/check.sh` | ddbbaddadd33a6be6ac7bbb5a719e0f53e5e5a144d8be650715ef30ee4c364d7 | S12, test-engineer | No AWS contact. Network use: Terraform provider download and sbt dependency resolution on a clean clone (check.sh header) | No beyond the ask list. It is the one full check of section 16 rule 1. |
| `scripts/run-experiment.sh` | f8f120981836cb7f82c5a6f9a14bfbdfdb26842fa127c8db284d44d61744f1bd | S18, experiment-engineer | No (per script header: no cloud call in either mode). `--execute` is refused in every case in this revision (header: gates G1 to G3) | Approved experiment manifest |
| `scripts/archive-evidence.sh` | ba3a40841506fe90fc93d00f9a6b650d46b3e0beddaabf6508d4fa56964ce47b | S19, documentation-engineer | No (the S3 prefix variant is out of scope) | No beyond the ask list |

Support files, not registered as runnable entries, and executed only through the entries above: `scripts/lib/aws-bounds.sh`, `scripts/lib/experiment-manifest.sh`, `scripts/lib/secret-scan.sh` (mode 0644, sourced), `scripts/lib/plan-classify.jq` (mode 0644, data). Test harness: `scripts/tests/run-script-tests.sh` (mode 0644, offline harness, not an approved runnable entry).

Approved environments (PROPOSED 2026-11-15, human decision 2, takes effect only after human ratification and a session restart): exactly one.

| Environment | Region | Terraform root | AWS account |
|---|---|---|---|
| `course` | us-east-2 | `infra/terraform/environments/course` | Not recorded in the repository. Supplied at run time through `TF_VAR_allowed_account_ids`. Plan-time values live outside the repository. |

Conditions on the `course` environment:

- Terraform `apply` and `destroy` stay with the human architect, outside agent sessions (section 7).
- `enable_neptune`, `enable_emr_mapreduce`, and `enable_emr_spark` stay false unless the human approves a run window with a cost estimate (section 7).
- `services_desired_count` stays 0 until the human has filled the three Secrets Manager records.
- `cleanup_mode` is set true only by the human.
- The three `enable_*` flags, `services_desired_count`, and `cleanup_mode` are documented policy, not enforced by the scripts. Terraform defaults and the human apply hold them, except that `deploy.sh` refuses a plan with `cleanup_mode` true.
- `allowed_account_ids` is required by `plan.sh`, `deploy.sh`, `run-bounded-pipeline.sh`, and `cleanup.sh` (per the independent review, not rechecked by me; `rollback.sh` and `smoke-test.sh` also mention it, and whether they require it was not checked). The Region comes from `SC_OPS_AWS_REGION`, which is overridable. Whether a different Region is refused is UNVERIFIED.
- Correction dated 2026-11-20: the 2026-11-15 observation that an AWS Organizations policy on the Free plan denies EMR is RETRACTED. The IAM policy simulator had been run without the `aws:RequestedRegion=us-east-2` context. With that context, Organizations allows the EMR and EC2 actions. OBSERVED on 2026-11-19 and 2026-11-20: EMR clusters were created and ran steps in the `course` environment. Cluster `j-04672041CTG0LNKRG4LZ` ran its step to COMPLETED, and the scaled-window cluster `j-0076602SSP60ST42WDB` also ran. Any EMR run still needs the human to confirm EMR availability first, because plan or service restrictions were once suspected. None has been observed since 2026-11-19. This is an observation about those dates, not a guarantee.
- Dated 2026-11-21 (OBSERVED): the EMR idle auto-termination policy ended the cluster `j-04669483T1DVOL1CUP2P` as designed. The cluster state-change message read "Terminated according to the attached auto-termination policy after 2400 idle seconds", at 02:54:01Z. The last step had ended at 02:10:39.9Z. IsIdle read 1 from the minute 02:11, so a 2400 s clock from then would end near 02:51. The offset of about 3 minutes is unexplained (UNVERIFIED). This is an observation about that date, not a guarantee that the policy fires at that time or at all. Source: `reports/experiments/exp-b-concurrent-window-results-v1.md` and `docs/emr-elasticity-attempt-2026-11.md` section 19.
- Dated 2026-11-21 (OBSERVED, RELAYED by the human): the apply of the window's plan included two items that the pre-registered manifest item AP4 did not list: an ECS task definition replacement (the image tag follows the git SHA) and a CloudWatch dashboard in-place update. The human accepted both. Note: plan versus manifest drift accepted by the human. This note changes no condition above.
- Dated 2026-11-21 (OBSERVED, RELAYED by the human): while the human was away, the time stop and the phase C tail rule were not enforced by a person. The window was bounded only by the idle policy while unattended: the cluster ran about 43 minutes after the last step ended. This is a record of what happened. It proposes no autonomy change and widens nothing.
- Any other environment is not registered, and a cloud run there returns `BLOCKED-ON OWNER: human architect`.

Open risks of this registry (also see section 14):

- R1: the sha256 gate is a documentation control. No hook or script verifies it at run time. Commit the scripts, recompute the hashes, then ratify.
- R2: the scripts were checked offline only. Their cloud behavior (ECR login, ECS waiters, EMR calls, `terraform plan` against a real account) is UNVERIFIED.
- R3: UNVERIFIED that the ask entry `Bash(./scripts/*)` matches `bash scripts/x.sh`, an absolute path, or `cd scripts && ./x.sh`. Hook D9 blocks writes only, and its `agent_type` dependency is UNVERIFIED (section 14).
- R4: `scripts/lib/` and `scripts/tests/` sit inside the infra-engineer tree and outside `tests/`. The factory orphan audit does not cover `scripts/`.
- R5: the `guard-write-scope.sh` row `infra-engineer|scripts/*` was read from code, not probed.
- R6: `tests/run-full-check.sh` is outside the registry (test-engineer territory). Its relation to `scripts/check.sh` is unrecorded.
- R7: the role files of the four non-deploy executors all have Bash and none refuses script execution (read by the independent reviewer). But `.claude/agents/test-engineer.md` line 46 refuses "Terraform or AWS environments" while `check.sh` runs `terraform fmt` and `validate`. That wording is ambiguous and is to be clarified in a later constitutional diff. Script writes go under `target/` and are governed only by D8 and D9 in Bash.
- R8: that no script contains `terraform apply` or `destroy` rests on script headers and a grep, not on a hook (section 14).
- R9: after ratification, an edit to a script silently unregisters it and nothing detects the drift. The ten script headers still say AUTHORED, NOT REGISTERED and that the registry is EMPTY. Editing them changes the hashes.
- R10: executor assignments are enforced by no hook. They rest on role files and on the UNVERIFIED `agent_type` field. `.claude/settings.json` allows the ask entry `Bash(./scripts/*)` without distinguishing agents. `docs/agents.md` is imported by `CLAUDE.md`, so a typo affects every session.

Until a script is registered and this section is ratified, any command that needs one returns `BLOCKED-ON OWNER: infra-engineer`.

## 9. Named exception: `docs/agent-runs/README.md`

- Phase 1: factory-engineer seeds this one README. The fence in `guard-write-scope.sh` allows only factory-engineer to write it.
- Phase 2 onward: documentation-engineer owns it. The change of owner requires a Phase 2 constitutional diff that moves the row in section 3 and the matching row in the hook, so the two stay identical. Until that diff is ratified and the session restarted, the Phase 1 owner remains in force.
- Human ratification records under `docs/agent-runs/**` remain human-owned at all times.
- Note: the spec matrix at line 345 excludes `docs/agent-runs/**` from documentation-engineer. This section is the human architect's approved exception for one file. The exception is reported in the Phase 1 proposal.

## 10. Hooks and permissions

`.claude/settings.json` registers these hooks. Every hook file in `.claude/hooks/` appears here.

| Hook | Event and matcher | Purpose | Exit 2 means |
|---|---|---|---|
| `.claude/hooks/guard-dangerous.sh` | PreToolUse on Bash, Read, Grep, Glob | Dangerous-command guard and secret-read denial | Command or read blocked |
| `.claude/hooks/guard-write-scope.sh` | PreToolUse on Write, Edit, MultiEdit | One-writer enforcement and constitutional protection | Write blocked |
| `.claude/hooks/format-scala.sh` | PostToolUse on Write, Edit, MultiEdit | Formats `.scala` and `.sbt` files. Exits 0 for other files. Exits 2 if formatting cannot be confirmed. Only the `.scala` path has been observed (section 14). | Formatting not confirmed |
| `.claude/hooks/validate-agent-files.sh` | PostToolUse on Write, Edit, MultiEdit | Validates control-plane files after a write | Validation failed |
| `.claude/hooks/verify-tests-ran.sh` | Stop and SubagentStop | Blocks ending the session when the test marker is missing or older than sources. One scoped exemption for the main session's Stop only, which is still reported (section 13). SubagentStop stays strict (section 16). | Session cannot end |

Permission model:

- Allow list: read-only git, syntax checks, `sbt check` and related tasks, `terraform fmt` and `validate`, and AWS `describe-*` and `list-*`.
- Ask list: approved scripts under `./scripts/`, `terraform plan`, EMR cluster creation, `git commit`, and `git push`.
- Deny list: secret reads (`.env*`, keys, state, credential stores), `sudo`, direct writes to the test marker, `terraform apply` and `destroy`, force push and remote deletion, destructive git, recursive `rm`, destructive AWS operations, and secret-value retrieval.
- No agent receives an autonomy mode, bypass, or auto-approval. Settings do not set a default permission mode beyond the default.
- Frontmatter cannot scope Bash patterns, and `settings.json` applies to the whole session. Bash scope is therefore set by the allow and deny lists and by the guard hook, not per agent. Write scope is per agent through `guard-write-scope.sh`.
- `guard-dangerous.sh` rule D8 blocks Bash writes to constitutional files by any agent other than factory-engineer. Rule D9 blocks Bash writes to `scripts/` and `scripts/**` by any agent other than infra-engineer, with the same destination-aware logic as D8, including the same fail-closed cases and the same known gaps (section 14, F1 to F4). D9 closes the Bash write gap for `scripts/` only. Executing a script is not a write, and the ask list still governs execution. D9 depends on the hook input field `agent_type`, like D8 (section 14).
- `guard-dangerous.sh` does not resolve shell variables. A `$NAME` or `${NAME}` write target (redirect, `cp` or `install` destination, `tee` argument) cannot be checked, so D8 and D9 block it (fail closed). This includes harmless targets such as `"$S/log.txt"` in a scratchpad. Write such targets as literal absolute paths. This fail-closed rule covers only those four target kinds, and only in the forms the hook parses. It does not cover `$NAME` operands of `mv`, `rm`, `chmod`, `touch`, or `sed -i`, redirect forms the hook does not parse (F2), or a space-split command substitution in a `cp` destination (F3). See section 14. D7 also reads the raw text only (section 14, F4).
- `guard-dangerous.sh` does not decode shell escapes. D8 and D9 unwrap ANSI-C `$'...'` and locale `$"..."` quoting only so that a quoted verb such as `$'cp'` is seen as `cp`. The unwrap leaves a marker in the token. The rules below fail closed for the forms they name and only for those. Section 14 (F1 to F4) lists forms that do not fail closed.
  - A redirect target, `cp` or `install` destination, or `tee` argument that contains a backslash, or that was `$'...'` or `$"..."` quoted, cannot be checked. D8 and D9 block it. Examples: `$'\056claude'/settings.json`, `$'\x73cripts/x.sh'`, `$'CLAUDE.md'`, `\CLAUDE.md`, and a backslash-newline before a redirect, `cp`, `install`, or `tee` target. This holds only for redirects the hook parses as redirects (F2) and for targets without glob or brace characters (F3).
  - An ANSI-C escape token (a `$'...'` token with a backslash) in a command segment makes `mv`, `rm`, `chmod`, `touch`, `sed -i`, `perl -i`, and `cp -t` fail closed. It also counts as a protected `cd` target. A segment is blocked when it holds an escape token and also names a protected path, or when it holds two escape tokens, for example an escaped verb and an escaped operand. Segments are split on newlines before backslash-newline continuations are joined, so a backslash-newline before an `mv`, `rm`, `chmod`, `touch`, `sed -i`, `perl -i`, or `cd` operand puts the operand in a separate segment, and these rules do not see it (F1).
  - Backslashes are removed before verb and path matching, as the shell removes them, so `\cp`, `c\p`, and `\.claude` are seen as `cp`, `cp`, and `.claude`.
  - An unparsable target is blocked by both rules, whichever path it hides. So factory-engineer is blocked by D9, and infra-engineer by D8, on an escaped target even in its own tree. Write targets as plain literal paths. Escapes in other arguments, such as `printf $'a\tb\n' > /tmp/x.txt` or `grep $'\t' file`, are allowed.
- Two narrowings in `guard-dangerous.sh` keep its text match from refusing inert text. Every probe that must block still blocks after them (section 14). The narrowings are not proven complete.
  - H1, inert data heredoc. It applies to a Bash command that is exactly one `cat > FILE <<'TAG'` (or `>>`, or `cat <<'TAG' > FILE`) with a quoted delimiter, whose first line equal to the delimiter is its last non-blank line, and which contains no control character other than tab and newline. Such a command writes its body as data. bash and zsh do not expand or execute that body (section 14). Every rule is applied to the header line only, so the target file is still checked by S1, D7, D8, and D9. Any other shape is checked in full. That includes an unquoted delimiter, a pipe, a second command, text after the terminator, `<<-`, a here-string, and any CR, NUL, or other control character.
  - S1-b, code idioms and one documentation host, Bash only. The S1 pattern is unchanged, including `\.env\.` and the unanchored `.aws` match. Before the match, three forms are rewritten so they do not match: `sys.env.<member>` (Scala, with `<member>` one of a fixed list of Map methods such as `get` and `getOrElse`), `process.env.<NAME>` (JavaScript, with an upper-case NAME), and the host in `://docs.aws.amazon.com` (followed by `/`, `:`, `?`, `#`, a quote, a space, or the end). The idiom must not follow a path or name character, so `./sys.env.get` and `a.sys.env.get` still match. `System.getenv` needs no exemption, because the S1 pattern never matched it. Read, Grep, and Glob paths get no exemption.
- `.claude/settings.local.json` exists in the working tree. It is gitignored (`.gitignore` line 19), so it is local to this machine and is not committed. It is a `.claude/*` file, owned by factory-engineer (section 3). Its contents are recorded here and are unchanged (human decision, Phase 8, 2026-11-10):
  - `enabledMcpjsonServers`: `github`, `aws-api`, `terraform-docs`, `aws-docs`. These are the four servers in `.mcp.json` (section 11).
  - `permissions.allow`: `Bash(git add *)`. This one local entry is added to the allow list above, so `git add` runs without a prompt for the whole session. `git commit` and `git push` stay on the ask list, and no deny rule is changed.
  - A change to this file is a constitutional change, like a change to `.claude/settings.json`.

## 11. MCP servers

Definitions and trust boundaries are in `.mcp.json`. Every value that is not a name is a placeholder.

| Server | Purpose | Trust boundary | Environment variables (names only) |
|---|---|---|---|
| `github` | Repository browsing, issue and pull-request inspection, through the official server image `ghcr.io/github/github-mcp-server` run by Docker | Two controls: server read-only mode (`GITHUB_READ_ONLY=1`, equivalent to `--read-only`, offers only read-only tools) and a fine-grained read-only token scoped to one repository | `GITHUB_READONLY_TOKEN` (mapped to `GITHUB_PERSONAL_ACCESS_TOKEN`), `GITHUB_READ_ONLY=1` |
| `aws-api` | AWS API read-only inspection | Read-only AWS profile plus server read-only mode (`READ_OPERATIONS_ONLY=true` restricts execution to read-only operations) | `SCHOLARCHAIN_READONLY_AWS_PROFILE`, `AWS_REGION`, `READ_OPERATIONS_ONLY=true` |
| `terraform-docs` | Terraform provider and resource documentation | Documentation only, no HCP Terraform token | none |
| `aws-docs` | AWS documentation lookup | Public documentation, no credentials | none |

Verified on 2026-10-09:

- `github`: the image `ghcr.io/github/github-mcp-server`, the token variable `GITHUB_PERSONAL_ACCESS_TOKEN`, and Docker read-only mode `GITHUB_READ_ONLY=1`, equivalent to the `--read-only` flag, which offers only read-only tools. Source: the server README at https://github.com/github/github-mcp-server.
- `aws-api`: `READ_OPERATIONS_ONLY` set to `true` restricts execution to read-only operations. Source: the PyPI project description of `awslabs.aws-api-mcp-server`.

All four version pins remain UNVERIFIED and carry the placeholder `UNVERIFIED-PIN-REQUIRED`, including the `github` image tag, whose format is not verified. The remaining package names and entry points are UNVERIFIED. The human fills in each pin by hand and confirms each item before ratification.

## 12. Secrets and placeholders

- Runtime secrets live in AWS Secrets Manager, encrypted with KMS, and are referenced by name in Terraform.
- Local development uses approved local placeholders only. A placeholder is a non-secret file, named `*.placeholder.conf`, with dummy values and no working credentials. The owner of the containing directory creates it.
- No secret value appears in the repository, logs, reports, prompts, MCP configuration, or hook output. Environment variable names are allowed. Values are not.
- Reads of `.env*`, key files, credential stores, Terraform state, and secret directories are denied to every agent (section 10).

## 13. Floor invariants

Every revision must keep these in force. A change that weakens one is a blocked diff.

| Floor invariant | Mechanism | Status in this draft |
|---|---|---|
| Dangerous-command guard | `guard-dangerous.sh` (PreToolUse Bash), plus deny rules | Present. H1 is narrowed (section 10). Variables are not resolved, and `$NAME` redirect, `cp`, `install`, and `tee` targets fail closed. Escapes are not decoded, and escaped or `$'...'` quoted redirect, `cp`, `install`, and `tee` targets fail closed (section 10). Some forms do not fail closed: `$NAME` operands of `mv`, `rm`, `chmod`, `touch`, and `sed -i`; a backslash-newline before an `mv`, `rm`, `chmod`, `touch`, `sed -i`, `perl -i`, or `cd` operand or before the test marker (F1); glued `word>target`, zsh `>!` and `>>!`, and `<>` redirects (F2); glob or brace characters in a target, and a space-split command substitution in a `cp` destination (F3); a quote-split test marker name written by factory-engineer (F4); and `>&word` (section 14). These gaps are pre-existing and are also allowed by the installed hook. Every probe that must block still blocks. This is not proven complete (section 14). |
| Test-stop hook | `verify-tests-ran.sh` (Stop and SubagentStop) | Present. Exits 0 in Phase 1 because there are no sources and no marker. The SubagentStop registration is UNVERIFIED (section 14). There is one scoped wait exemption, and every condition must hold: the event is exactly `Stop`; `stop_hook_active` is true, so the hook has already blocked once; the input has no `agent_id` and no `agent_type`; and `lsof` confirms a java sbt-launch process whose working directory is this project. In that case the main session may stop. The hook still reports the missing or stale marker as a `systemMessage`, and the phase is not done. SubagentStop is always strict. If any input field is missing or jq is absent, the hook is strict. |
| Formatter behavior | `format-scala.sh` (PostToolUse). Exits 0 for non-Scala files and exits 2 if a Scala file cannot be formatted. Runs `<project>/scalafmtOnly <absolute path>` for one non-root project. Exits 2 while another sbt runs in this project. | Present. The invocation was observed for a `.scala` file only. The `.sbt` path, the fallback project, and the exit 2 while another sbt runs are read from code and UNVERIFIED (section 14). |
| Secret-read denial | Deny rules for `Read(...)` and `Bash(...)`, and `guard-dangerous.sh` S1 and S2 for Read, Grep, Glob, and Bash | Present. The S1 pattern is unchanged. S1-b exempts three Bash forms, and H1 limits the scan of an inert data heredoc to its header (section 10). Every secret probe still blocks. This is not proven complete (section 14). |
| Terraform apply and destroy denial | Deny rules and `guard-dangerous.sh` D1 | Present |
| Destructive AWS denial | Deny rules and `guard-dangerous.sh` D6, including S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, and EMR | Present for CLI. SDK calls in application code are not covered by hooks. See section 14. |
| Force-push denial | Deny rules and `guard-dangerous.sh` D2 | Present |

## 14. Known limits and UNVERIFIED items

- UNVERIFIED: the hook input field `agent_type` carries the agent identity. If it is absent, `guard-write-scope.sh` cannot enforce per-agent ownership, and only constitutional paths and the marker are refused. Probe 7 confirms the field.
- UNVERIFIED: the hook event name `SubagentStop`. `verify-tests-ran.sh` is registered under it so that subagents, which do the source-changing work, cannot finish with a failing or missing test marker. The fresh-session probe must confirm the hook fires when a subagent finishes. Until then, do not assume subagent stops are covered; only the main-session `Stop` registration is relied on.
- UNVERIFIED: the frontmatter syntax `mcp__aws-api` and `mcp__terraform-docs` for whole-server grants. Probe 8 confirms it.
- UNVERIFIED: the `description` key in `.mcp.json`. Claude Code may ignore it or reject it. If rejected, move the descriptions into this file.
- UNVERIFIED: all four MCP version pins (`UNVERIFIED-PIN-REQUIRED`), including the `github` image tag format, and the package names and entry points of `aws-api`, `terraform-docs`, and `aws-docs`. Each pin is a placeholder that the human fills in by hand.
- Verified on 2026-10-09: the `github` server image `ghcr.io/github/github-mcp-server`, its token variable `GITHUB_PERSONAL_ACCESS_TOKEN`, and its read-only mode `GITHUB_READ_ONLY=1` (source: server README at https://github.com/github/github-mcp-server). The `aws-api` variable `READ_OPERATIONS_ONLY=true` restricts execution to read-only operations (source: PyPI project description of `awslabs.aws-api-mcp-server`).
- Partly verified on 2026-11-10: the formatter invocation in `format-scala.sh`, for a `.scala` file only (F5, Phase 8 step 0.3 review).
  - Observed: a live run of the hook on a `.scala` file, in which the hook exited 0, the file was unchanged, and no directory was created. For that path the hook runs `sbt --batch "<project>/scalafmtOnly <absolute path>"`, where `<project>` is the sbt project whose base directory contains the file, read from the `lazy val <id> = project .in(file("<dir>"))` declarations in `build.sbt`.
  - Read from code, UNVERIFIED: the same invocation for `.sbt` files; the fallback to the first declared non-root project for a file under no module base; and the exit 2 ("Formatting NOT confirmed") while another sbt process runs in this project directory. If that exit happens, run `sbt fmt` after that sbt finishes. `sbt check` also checks formatting.
  - The root project is never used. It aggregates every module, so a root-scoped `scalafmtOnly` resolves a repo-relative path once per project, fails in all but one, and leaves empty directories. This is the rationale recorded with Phase 7 human decision 16.
  - Evidence: Phase 7 human decision 16 (the reviewed patch, byte-identical to the installed file), and the live `.scala` run above.
- UNVERIFIED: the scalafmt CLI fallback in `format-scala.sh`, which is used only when sbt is not on PATH.
- UNVERIFIED: the Stop and SubagentStop input fields `hook_event_name`, `stop_hook_active`, `agent_id`, and `agent_type`, and whether a Stop hook's `systemMessage` is shown to the human. If any field is absent or named differently, the wait exemption never applies, and the test-stop hook is as strict as before.
- Residual of the stop wait exemption: it accepts any in-project sbt JVM, whoever started it. That includes an sbt the orchestrator started itself, which section 16 rule 5 forbids for this purpose. The hook cannot tell who started the JVM. There is also no path to exit 0 for SubagentStop, or for a main-session stop when no in-project sbt JVM is found. Both are intended.
- Observed on 2026-11-10: heredoc semantics under `/bin/bash` 3.2.57 and `/bin/zsh` 5.9. The Bash tool runs each command as `/bin/zsh -c 'source <snapshot> ... && eval '<command>' < /dev/null ...'`, so zsh is the shell that matters. The probe ran each shape three ways: as a bash script, as a zsh script, and through that zsh `eval` wrapper. It used harmless `echo` lines only.
  - Same in bash and zsh: only a line exactly equal to the delimiter ends the body. A trailing CR, a trailing space, a leading space, or a leading tab does not. Lines after the first exact delimiter are executed. A quoted (`'EOF'` or `"EOF"`) delimiter, with or without a space after `<<`, suppresses `$(...)`, backticks, and `${...}` in the body. A body with no terminator, or a terminator with no final newline, is data. With `<<-`, a tab-indented delimiter ends the body.
  - Same in bash and zsh: a CR, VT, or FF next to the quoted delimiter in the header becomes part of the delimiter word. The body then ends at the matching line (for example `EOF` followed by CR), earlier than a hook that reads only `EOF` expects, and the following lines are executed. The step 0.1 draft of H1 accepted that shape and hid the executed lines. This was a demonstrated bypass (probes `h1-01` to `h1-04`). H1 now applies only when the command has no control character other than tab and newline, and its header allows only space and tab.
  - Different: a delimiter line followed by NUL ends the body in bash and does not end it in zsh. H1 does not depend on this, because any NUL disables H1.
- Known limits of the text guard, which the regression probes do not close. Each probe is in the step 0.2 or step 0.3 probe set and is allowed by the installed hook too:
  - A `cd` into an ancestor of the project, followed by a relative path into the project, is not recognized as constitutional.
  - `mv`, `rm`, `chmod`, `touch`, and `sed -i` with an unresolved `$NAME` argument do not fail closed. Redirects, `cp`, `install`, and `tee` targets do.
  - D7 reads the raw text, so `M=.claude/.last-test-run; touch $M` is not blocked.
  - A redirect written `>&word` with a non-numeric word, such as `>&CLAUDE.md`, writes to that file in bash and zsh and is not checked.
  - The tilde prefixes `~+` (the working directory) and `~-` are not resolved, so `> ~+/CLAUDE.md` is not recognized as constitutional.
  - Reassigning `HOME` in the same command changes what `~` means at run time, and the hook does not follow it.
  - A command stored in a variable and run with `bash -c "$C"` is not inspected.
  - A verb taken from a variable, such as `c=cp; $c /tmp/a CLAUDE.md`, is not recognized as a write verb.
  - `~user/...` is not resolved, so `> ~<user>/<project path>/CLAUDE.md` is not recognized as constitutional (R2, Phase 8 step 0.2 review).
  - zsh named directories (`hash -d name=<dir>`, then `~name/...`) are not resolved (R2).
  - zsh `=cmd` expansion, such as `=cp`, which zsh expands to the full path of `cp`, is not recognized as the verb (R2).
  - Code review and the one-writer rule are the controls for these, as for scripts. The `>&word` form is scheduled for the follow-up constitutional diff below, together with F1 to F4. A later constitutional diff may close the `~+` form.
- Pre-existing gaps found in the Phase 8 step 0.3 review (code-reviewer report 06, findings F1 to F4). They were found by reading the staged code and were not executed. Each is also allowed by the installed hook, so step 0.3 weakens nothing here. The step 0.3 guard code does not close them (human decision 14). Their fixes are scheduled for a follow-up constitutional diff, together with the `>&word` gap above. Until that diff is ratified, code review and the one-writer rule are the controls.
  - F1, backslash-newline. The guard splits the normalized command on newlines before backslash-newline continuations are joined, and D7 matches one line at a time. A backslash-newline before the operand of `mv`, `rm`, `chmod`, `touch`, `sed -i`, or `perl -i`, before a `cd` target, or before the test marker name therefore moves that operand to a separate line, and D7, D8, and D9 do not see it. The redirect, `cp`, `install`, and `tee` target rule in section 10 is not affected.
  - F2, redirect forms that are not parsed as redirects: a glued `word>target`, such as `echo x>CLAUDE.md`, including a glued escaped target; the zsh forms `>!` and `>>!`; and the read-write redirect `<>`. No probe covers them yet, and `settings.json` has no second-layer Bash deny for constitutional paths.
  - F3, expansion in a target: glob or brace characters in a write target, such as `CLAUD?.md` or a brace list, are not expanded by the guard, so the target is not recognized as protected. A command substitution in a `cp` destination whose output the shell splits on spaces can make the shell's destination differ from the token the guard checks.
  - F4, D7 on raw text only. D7 reads the raw command, not the normalized text. For other agents, D8 also covers the marker path, because it is under `.claude/` (read from code, not probed), but factory-engineer is exempt from D8, so factory-engineer could write the marker with a quote-split name, such as `.last-test-'run'`. The marker stays reserved to `sbt markTestRun` (section 3) regardless.
- Disclosed residuals and costs of the Phase 8 narrowings and of the escape rule (section 10). Each was accepted for ratification, not hidden:
  - H1 (R5): an inert data heredoc may write a file whose body contains command text that the guard would deny, such as a script with a denied command. The heredoc itself executes nothing. If that file is executed later, for example `bash /tmp/x.sh`, the guard sees only that top-level command. The Write tool allows the same file today, so H1 opens no new class. Review and the ask list are the controls.
  - S1-b (R6): a bare file literally named `sys.env.<member>`, such as `sys.env.get`, or `process.env.<UPPER_NAME>` is exempt from S1. No real secret path has that form. The installed hook blocks such a name. The step 0.2 and later hooks allow it (probe `gap-13`).
  - Escape rule false positives, all fail closed: any backslash in a redirect, `cp`, `install`, or `tee` target, including an escaped space; a `$'...'` quoted target with no escape; two ANSI-C escape tokens in one segment, such as `printf $'%s\n' $'a\tb' > /tmp/x.txt`; an ANSI-C escape next to a protected path, such as `grep $'\t' CLAUDE.md`; and `sed -i` with an ANSI-C script. The owner of the hidden path is also blocked (section 10).
  - Escape rule residual: an ANSI-C escaped verb whose destination is a variable, such as `$'\x63p' /tmp/a $D`, is not recognized, as for a verb from a variable (probe `gap-14`).
  - Write evidence (R4, information): for the `cd` rule and the ambiguity rule (command substitution plus a protected path), a redirect to `/dev/null`, `/dev/stdout`, or `/dev/stderr`, and an fd duplication such as `2>&1`, do not count as write evidence. No new class opens, because those redirects write no file.
- Bash-based writes outside the constitutional, marker, and `scripts/` rules, such as `sed -i` in module code, are governed by review and by the allow list, not by ownership enforcement. Guard rule D9 closes the Bash write gap for `scripts/` only. Like D8, D9 depends on `agent_type`: if the field is absent, the hook cannot recognize infra-engineer, and every Bash write to `scripts/` in a form the hook parses is blocked (fail closed) until probe 7 confirms the field. The forms in F1 to F4 and `>&word` are not parsed and are not blocked.
- SDK calls in application code that delete AWS resources are not blocked by hooks. Code review and the IAM policy of the runtime role are the controls.
- `scripts/*` that internally call `terraform apply` are not visible to the Bash hook, which reads only the top-level command. Section 7 keeps apply with the human architect. Scripts must not contain apply.
- Hook matching is text based. It may block harmless text that mentions a forbidden form. This is intended.
- Observed false positives, 2026-11-19/20 (reported by agents, not bypassed). Each is evidence, not a verified root cause.
  - `D1-terraform-apply-destroy` blocked a Bash command whose prose contained the word destroy. The command ran no terraform command.
  - `D8-constitution-bash-write` blocked Bash commands that wrote data files or launchers: a python heredoc, a heredoc with variable redirect targets, and `aws s3 cp ... -` piped to gunzip.
  - `D9-scripts-bash-write` blocked Bash commands that only read a file under `scripts/`, and a command writing to `experiments/` that mentioned `scripts/pipeline-specs`.
  - `S1-secret-read` blocked a command that listed the AWS config directory.
  - Dated 2026-11-21 (OBSERVED, reported by agents, not bypassed): `D8-constitution-bash-write` blocked three Bash commands whose target paths were not constitutional, and `S1-secret-read` blocked one drafting command. (a) An experiment-engineer command that used `$S` and `$D` variable paths with `cp` and a `cat >>` append, copying evidence into `experiments/raw/`. (b) A spark-engineer command with `mkdir -p`, two `cat > .../run-cmp-concurrent.sh <<'EOF'` heredocs under `target/`, and `nohup`. (c) An infra-engineer re-run of the tfsec gate, a for-loop writing tfsec JSON into `target/phase15-logs/tfsec-triage/` through a `$m` variable path. (d) A factory-engineer Bash heredoc that edited `docs/agents.md` and whose text named a Terraform state file was blocked by `S1-secret-read`; the command was a data write, not a read of secrets. For (a) to (c) the refusal text read: "BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer ... This is a floor invariant." For (d) the refusal text read: "BLOCKED by guard-dangerous [S1-secret-read]: the request references a .env file, key, credential store, Terraform state, or secret directory ... This is a floor invariant." No agent rephrased or worked around a block. For (a) and (b) the human ran the steps by hand in their own terminal. This is evidence, not a verified root cause. Cases (a) and (c) are consistent with the fail-closed rule for `$NAME` write targets (section 10) (INFERRED, not probed). The cause of (b), which used literal paths and a quoted-delimiter heredoc, is UNVERIFIED. Case (d) matched the text, not an action.
  - Workaround used: the Write or Edit tool in the agent's own scope, or the human running the command. Rule 4 of section 16 says a hook block is evidence and is not to be rephrased or worked around. Using another tool to reach the same file write is a judgement the human should review.
  - Proposal for a later constitutional diff, not implemented: narrow D1 to command-position words, and make D8 and D9 ignore text inside quoted data. Extension dated 2026-11-21 (proposal only, not implemented): also review whether D8 should pass a `cp` or `cat >>` with a variable or literal target that is not constitutional, and a quoted-delimiter heredoc written under `target/` and followed by `nohup`, and whether S1 should pass inert prose that only names a Terraform state file. Cases (a) to (d) above are the test inputs. No hook is changed by this diff. Each floor invariant stays in force until a human ratifies a reviewed hook change.
- Dated 2026-11-21 (INFERRED control gap, for human decision, not implemented): earlier in Phase 15 an agent's recursive grep under `infra/terraform` reached a Terraform state file and displayed an AWS account number. The agent disclosed it. A recursive grep over `infra/terraform` can reach Terraform state files even though direct reads are denied. Agents must exclude Terraform state files from such searches. The mechanism is INFERRED from the agent's disclosure and was not reproduced. A later hook or deny-rule change, for example one covering `Grep` and `Glob` over Terraform state files, is proposed for human decision and is not implemented here. The account number is not recorded in this file (<account>).
- Dated 2026-11-21 (OBSERVED, not a verified cause): the tfsec gate JSON under `target/phase15-logs/check-final/gates/` listed 3 high advisory findings, while the later `check.log` summary showed 1. The difference is not explained (UNVERIFIED). The count is to be re-confirmed by the next full check. The findings' resources are not named here.

## 15. Conflicts with the spec, flagged for ratification

1. Spec line 345 excludes `docs/agent-runs/**` from documentation-engineer. The human architect approved an exception for one README (section 9).
2. Probe 1 names `feature-implementer`, which is not in the matrix. The human architect approved the substitution: the probe uses service-engineer as the non-owner, and build-engineer owns `build.sbt`.
3. Floor invariant "terraform apply denied to every agent" conflicts with spec Phase 14, "apply and deploy through human approval" (heading at spec line 1956), whose pre-start list at spec line 1972 has the human approve "the approved Terraform apply path". Resolved by section 7: the human runs apply.
4. Matrix line 337 gives storage-engineer vector population, and line 338 (rag-engineer) is silent on embeddings. Resolved by carve-out 6.
5. Matrix line 347 gives dependency-updater the version values in a ledger that line 331 places under build-engineer's `project/*`. Resolved by carve-out 2.
6. The spec layout includes `reports/`, which the matrix does not assign. Resolved as an unowned gap in section 3.

## 16. Operating rules for every phase

These rules bind the orchestrator and every agent. The orchestrator copies them into each work order. They come from the human architect, from Phase 7 (2026-11-10), and from Phase 8.

1. Review and the full check. Every phase gets an independent code review from `code-reviewer` (S13), and one full `sbt check`, run by the last owner in the phase. That owner is normally test-engineer. When it is test-engineer, the full check runs through `scripts/check.sh` under S12 (section 8). `check.sh` runs nine gates, including shellcheck, `terraform validate`, and the script harness, in addition to one `sbt check`. A failure of any blocking gate counts as a failed full check for the second-failure rule below. The registry names no other executor for that script, so any other last owner runs `sbt check` directly. Every other owner runs only `sbt <project>/test` for its own sbt project. This rule is a human instruction. `sbt check` remains the definition of done (CLAUDE.md), and the full run covers every change in the phase.
   - If that full `sbt check` fails, the owner of the failing artifact fixes it, `code-reviewer` reviews the fix, and one more full `sbt check` runs.
   - If that second full `sbt check` also fails, the orchestrator stops and asks the human architect. No third full run starts without the human's decision. This last step is the orchestrator default, and the human may override it.
2. One sbt JVM at a time. Never start sbt while another sbt runs on this build. Check with `ps -axo pid,command | grep "[j]ava.*sbt"`. Do not use `pgrep -f sbt-launch.jar`, because it also matches the shells of poll loops. A java process whose parent is the sbt JVM is a forked test JVM, not a second sbt.
3. Long sbt runs. Write a launch script with the Write tool, inside your own write scope or under `target/`. Run it under `nohup`, and log to `target/phase<N>-logs/<name>.log`, where `<N>` is the phase number (for example `target/phase8-logs/check.log`), with a final `EXIT=<code>` line. Write the log path as a literal absolute path, because a `$NAME` redirect target is blocked (section 10). Then poll the log. Use this method from the start of a long run, not as a reaction to a hook block. Do not log to a session scratchpad: a scratchpad is private to one session, so its logs cannot serve as phase evidence. A plain background command can be cut off partway through.
4. A hook block is evidence. Never rephrase or restructure a command to get past one. Report it with the exact refusal text, as `STATUS: BLOCKED-ON` when the work cannot continue. Do not use a different tool, script, `cd`, or relative path to reach the blocked result.
5. The stop-hook loop. While a subagent holds sbt, the orchestrator does not start a competing sbt to clear the test-stop hook. It waits for the agent's report. A repeated main-session stop is allowed only while that sbt JVM runs in this project, and the hook still reports the stale marker (section 13).
6. SubagentStop stays strict (human decision, Phase 8, 2026-11-10). `sbt markTestRun` writes the marker only in the full `sbt check`. So an owner that changes Scala or sbt sources and runs only `sbt <project>/test` under rule 1 cannot pass SubagentStop. It must not run a full `sbt check` to clear the block, and it must not write the marker. It records the expected block in its report, with the exact refusal text and the `sbt <project>/test` result. That block is expected, not a failure of the owner's work. The full `sbt check` under rule 1 clears it.
