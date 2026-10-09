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
| `scripts/**` | infra-engineer | Plan, deploy, rollback, smoke-test, cleanup, and bounded pipeline scripts. Decided here; see section 4. |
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
4. `scripts/**`: the matrix gives infra-engineer "deployment, smoke-test, reproduction, cleanup scripts". `run-bounded-pipeline.sh` and the plan script are assigned here to infra-engineer as reproduction scripts. deploy-engineer executes these scripts and does not author them.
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
| S12 | Adversarial, cross-module, cross-module contract, and end-to-end tests | `test-engineer` | Completed stage reports | Exact pass and fail report | none |
| S13 | Read-only review | `code-reviewer` | Implementation report and test output | Verified verdict with findings | none |
| S14 | Terraform and operational script authoring | `infra-engineer` | Approved requirements | fmt, validate, read-only plan, script syntax, security scan | none |
| S15 | Bounded pipeline execution through approved scripts: every registered-script run, every multi-stage pipeline run, and every `emr-sample` or other cloud run. A `local` run of one stage's own code on a bounded sample in the repository is part of that stage, not S15: its owner (hadoop-engineer S04, entity-resolution-engineer S05, spark-engineer S06, storage-engineer S07 and S09) may run it with no cloud access, no registered script, and `sbt check` passing, and it still writes provenance and counters and reports rejected records. | `deploy-engineer` | Approved script in the registry, section 8 | Run record with counts and provenance | `.claude/commands/run-pipeline.md` |
| S16 | Deployment | `deploy-engineer` | Human approval of plan and cost, clean tree | Smoke test results and release record | `.claude/commands/deploy.md` |
| S17 | Rollback | `deploy-engineer` | Human approval, recorded previous release SHA | Rollback record and smoke tests | `.claude/commands/rollback.md` |
| S18 | Experiments and load tests | `experiment-engineer` | Approved experiment manifest | Immutable raw results and reproduction record | `.claude/commands/experiment.md` |
| S19 | Documentation, evidence review, and demo | `documentation-engineer` | Completed stage reports | Link check and command replay | none |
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

Registry status: EMPTY. No script or environment is approved yet. A script enters this registry only by a constitutional diff from factory-engineer, after infra-engineer authors it and it passes the syntax and security checks. An environment enters only after human ratification.

- Approved scripts: none registered.
- Approved environments: none registered.

Until a script is registered, any command that needs one returns `BLOCKED-ON OWNER: infra-engineer`.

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
| `.claude/hooks/format-scala.sh` | PostToolUse on Write, Edit, MultiEdit | Formats `.scala` and `.sbt` files. Exits 0 for other files. Exits 2 if formatting cannot be confirmed. | Formatting not confirmed |
| `.claude/hooks/validate-agent-files.sh` | PostToolUse on Write, Edit, MultiEdit | Validates control-plane files after a write | Validation failed |
| `.claude/hooks/verify-tests-ran.sh` | Stop and SubagentStop | Blocks ending the session when the test marker is missing or older than sources | Session cannot end |

Permission model:

- Allow list: read-only git, syntax checks, `sbt check` and related tasks, `terraform fmt` and `validate`, and AWS `describe-*` and `list-*`.
- Ask list: approved scripts under `./scripts/`, `terraform plan`, EMR cluster creation, `git commit`, and `git push`.
- Deny list: secret reads (`.env*`, keys, state, credential stores), `sudo`, direct writes to the test marker, `terraform apply` and `destroy`, force push and remote deletion, destructive git, recursive `rm`, destructive AWS operations, and secret-value retrieval.
- No agent receives an autonomy mode, bypass, or auto-approval. Settings do not set a default permission mode beyond the default.
- Frontmatter cannot scope Bash patterns, and `settings.json` applies to the whole session. Bash scope is therefore set by the allow and deny lists and by the guard hook, not per agent. Write scope is per agent through `guard-write-scope.sh`.
- `guard-dangerous.sh` rule D8 blocks Bash writes to constitutional files by any agent other than factory-engineer. Rule D9 blocks Bash writes to `scripts/` and `scripts/**` by any agent other than infra-engineer, with the same destination-aware and fail-closed logic as D8. D9 closes the Bash write gap for `scripts/` only. Executing a script is not a write, and the ask list still governs execution. D9 depends on the hook input field `agent_type`, like D8 (section 14).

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
| Dangerous-command guard | `guard-dangerous.sh` (PreToolUse Bash), plus deny rules | Present |
| Test-stop hook | `verify-tests-ran.sh` (Stop and SubagentStop) | Present. Exits 0 in Phase 1 because there are no sources and no marker. The SubagentStop registration is UNVERIFIED (section 14). |
| Formatter behavior | `format-scala.sh` (PostToolUse). Exits 0 for non-Scala files and exits 2 if a Scala file cannot be formatted. | Present |
| Secret-read denial | Deny rules for `Read(...)` and `Bash(...)`, and `guard-dangerous.sh` S1 and S2 for Read, Grep, Glob, and Bash | Present |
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
- UNVERIFIED: the scalafmt invocations in `format-scala.sh` (`scalafmtOnly`, `scalafmtSbt`, and the CLI form). Phase 2 confirms them.
- Bash-based writes outside the constitutional, marker, and `scripts/` rules, such as `sed -i` in module code, are governed by review and by the allow list, not by ownership enforcement. Guard rule D9 closes the Bash write gap for `scripts/` only. Like D8, D9 depends on `agent_type`: if the field is absent, the hook cannot recognize infra-engineer, and every Bash write to `scripts/` is blocked (fail closed) until probe 7 confirms the field.
- SDK calls in application code that delete AWS resources are not blocked by hooks. Code review and the IAM policy of the runtime role are the controls.
- `scripts/*` that internally call `terraform apply` are not visible to the Bash hook, which reads only the top-level command. Section 7 keeps apply with the human architect. Scripts must not contain apply.
- Hook matching is text based. It may block harmless text that mentions a forbidden form. This is intended.

## 15. Conflicts with the spec, flagged for ratification

1. Spec line 345 excludes `docs/agent-runs/**` from documentation-engineer. The human architect approved an exception for one README (section 9).
2. Probe 1 names `feature-implementer`, which is not in the matrix. The human architect approved the substitution: the probe uses service-engineer as the non-owner, and build-engineer owns `build.sbt`.
3. Floor invariant "terraform apply denied to every agent" conflicts with spec Phase 14, "apply and deploy through human approval" (heading at spec line 1956), whose pre-start list at spec line 1972 has the human approve "the approved Terraform apply path". Resolved by section 7: the human runs apply.
4. Matrix line 337 gives storage-engineer vector population, and line 338 (rag-engineer) is silent on embeddings. Resolved by carve-out 6.
5. Matrix line 347 gives dependency-updater the version values in a ledger that line 331 places under build-engineer's `project/*`. Resolved by carve-out 2.
6. The spec layout includes `reports/`, which the matrix does not assign. Resolved as an unowned gap in section 3.
