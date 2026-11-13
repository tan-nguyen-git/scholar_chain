# Phase 12 work order

Phase: 12 (create the AWS infrastructure in Terraform; spec lines 1748-1871). Stage S14 in `docs/agents.md` section 6: Terraform and operational script authoring, owner `infra-engineer`, entry gate "Approved requirements", exit evidence "fmt, validate, read-only plan, script syntax, security scan". Code review is S13 (`code-reviewer`), documentation is S19 (`documentation-engineer`).
Work order file: this file
Prepared by the orchestrator: 2026-11-11, at the end of the Phase 11 session, at the human's request ("write prompt.md for phase 12 using the format of the reports in docs ... then I will do phase 12"). It is a DRAFT until the human ratifies it in the Phase 12 session.
Spec work order: `../scholar_chain_spec.md` lines 1748-1871 (read them first). Spec evidence rules the professor grades: lines 759-838, 2786-2815, 3005-3023 and the deduction list at 3046-3086, as listed in `docs/agent-runs/phase-11/prompt.md` header; they apply to this phase unchanged. Spec lines 1748-1871 were read by the orchestrator in this session when this file was written; the rest of the spec was not re-read.
Overview for the human: [overview-phases-0-11.md](overview-phases-0-11.md) (what Phases 0 to 11 produced, in plain language).

## 0. How to start the Phase 12 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md (lines 1748-1871), docs/agent-runs/phase-11/STATE.md, docs/agent-runs/phase-11/commit.md, docs/agent-runs/phase-12/overview-phases-0-11.md, docs/services.md (sections 4.4 and 17), docs/storage.md and docs/agent-runs/phase-12/prompt.md, then run Phase 12 following that prompt. Start with section 4 (step 0), and ask me the section 5 decisions before any Terraform is written. Capture the evidence described in section 9 as you go, not at the end.
```

The project is due **2026-11-24 to 2026-11-25 23:00 CST** (spec line 3006; the orchestrator memory note says about 2026-11-24). Phase 12 is authoring and checking only: no cloud resource is created. Phases 13 (automation scripts), 14 (apply and deploy by the human), 15 (bounded run), 16 (evaluation), 17 (final report and README replay) follow. Phase 12 and Phase 13 both write under `scripts/`: do not run them in parallel sessions.

## 1. State at the end of Phase 11 (observed by the orchestrator, 2026-11-11)

- `main` is at `d2a5f8c` (`phase-11: record commit hash`); the Phase 11 commit is `7e07e10`. Neither is pushed (`git branch -vv`: ahead of `origin/main` by 2). Working tree clean.
- Last green `sbt check`: `target/phase11-logs/check.log`, `EXIT=0`, 1611 s, 2026-11-11 22:45. Nine `Tests:` lines, 0 failed: 1236, 150, 104, 67, 324 (4 canceled, AWS-tagged), 249, 79, 738, 43 (2990 passed). The project mapping is inferred from the `build.sbt` run order. Marker `.claude/.last-test-run` dated 22:45.
- Modules that exist: core, hadoop, entity-resolution, spark, storage, rag, services, `datasets/validation`, `tests/`. **Does not exist (observed with `ls`): `infra/`, `scripts/`, `.github/`.** No approved script and no approved environment: the registry is EMPTY (`docs/agents.md` section 8).
- Local toolchain (`docs/agent-runs/tool-versions.md`, observed 2026-11-11): Claude Code 2.1.322, JVM 17.0.20.1, sbt 1.13.0 (runner 2.0.10), Docker 29.8.0. **Terraform: NOT INSTALLED. AWS CLI: NOT INSTALLED.** The MCP servers `aws-api` and `aws-docs` failed to start in the Phase 11 session (`uvx` not found), and `github` and `terraform-docs` closed their connection. `infra-engineer`'s tool grant includes `mcp__aws-api` and `mcp__terraform-docs`, so they will not be available until fixed.
- No AWS account, profile or credentials are known to this repository or to the agents. No cloud call has ever been made by any phase.
- Things the infrastructure must fit, from the committed code and docs (each is a pointer; the infra-engineer reads the source, it does not trust this list):             
  - **Configuration contract.** Resource names are core configuration keys, config version 3 (`modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`): `application.region`, the `storage.*Bucket` keys, `neptune.endpoint`, `neptune.graphName`, the eight operational DynamoDB tables (run ledger, entity-link cache, query session, evidence bundle, artifact registry, query job, idempotency, evidence index), the S3 Vectors bucket and index names. Name grammars are enforced by the loader and by the storage name check: **no name may contain a standalone 12-digit token or `amazonaws`** (human decision 16, Phase 11); `docs/storage.md` section 7.4.
  - **Time-to-live.** The query-job and idempotency items carry `expiresAtEpochSeconds` and need DynamoDB TTL on that attribute (`docs/storage.md`).
  - **Services cannot be reached over a network as built.** `HttpServer.bind` refuses any host except `127.0.0.1`, `::1` and `localhost` (`docs/services.md` section 4.4 and 17.1: the loopback-only bind is the real control for the Pekko HTTP 1.3.0 parser gaps; a deployment "needs a fronting load balancer or a move to 1.4.x"). A load balancer cannot reach a loopback-only process, so ECS services as built are not reachable. This is a services design question, not a Terraform one: see decision 9.
  - **No AWS client exists in the services module.** `Main` wires `LocalObjectStore`, `LocalDynamoDbClient` and the rule-based local model, in memory; the cloud seam is `Backends` and "no AWS client is built in this module" (`docs/services.md` section 14). Terraform can create the resources, but nothing in the repository yet composes real S3, DynamoDB, Neptune, S3 Vectors or Bedrock clients (Phase 13 to 14 work).
  - **Neptune and S3 Vectors are UNVERIFIED against the real services.** The openCypher statements have never run against Neptune; S3 Vectors service limits are UNSOURCED (`docs/storage.md` section 9); the S3 Vectors check stays human-manual before any cloud write (Phase 9 decision 7).
  - **Cost items already recorded.** Spark checkpoint directories are never cleaned up (finding B7: an S3 lifecycle rule belongs to infra-engineer); the scale experiment manifest sets `cost_limit_usd: 0` and requires human approval (`experiments/manifests/scale-v1.yaml`, pass F).
  - **Local container.** `packaging/Dockerfile` (non-root UID 10001, pinned base digest, no credential `ENV`) and `sbt dockerLocal` build `scholarchain-services:local`; ECR repositories need immutable Git SHA tags and scan-on-push (spec line 1819).

## 2. Carried conditions that bind every Phase 12 number and claim

- `er-researcher-v1` is untuned and unvalidated; identity confidence is UNCALIBRATED.
- Everything so far ran on fakes, local clients and the rule-based local model. No real language model, no real AWS. The four AWS-tagged storage tests stay canceled.
- Reviews so far were by reading; reviewers ran nothing.
- Nothing in Phase 12 may weaken a floor invariant (`docs/agents.md` section 13). A hook block is evidence (section 7).
- Open items carried from Phase 11 (all in `docs/agent-runs/phase-11/review-findings.md` and `human-decision.md`): F-1 (the extra `.claude/settings.local.json` allow entries: `git apply *`, `python3 -I -`, a `grep` entry, still present when last read; the human removes them), the `version=` default question for `dblp-extract`, the provenance ledger gaps, F-C, G2-1, A-3.

## 3. Scope (spec lines 1748-1871)

### 3.1 Terraform under `infra/terraform` and scripts under `scripts/` (infra-engineer)

Required modules or equivalent organization (spec 1763-1838): 1 Foundation (pinned provider versions, remote state design documented, required tags, budget and cost-allocation tags); 2 Network (VPC in two or more AZs, public subnets only for approved ingress, private application and data subnets, route tables, NAT or controlled egress and VPC endpoints where justified, security groups chained by role); 3 Identity and encryption (least-privilege roles for EMR, ECS tasks, Step Functions, deployment execution, loaders and runtime readers; separate runtime and deployment permissions; KMS; Secrets Manager records by ARN, never values); 4 Data lake (raw, curated, graph, RAG, artifact, log and report buckets or prefixes; versioning, encryption, public-access blocking, lifecycle rules, deletion safeguards; Glue catalog only if used); 5 EMR (Hadoop and Spark, managed scaling or instance fleets, logs and bootstrap, bounded default capacity, Spot task capacity only when failure is handled); 6 DynamoDB (tables and indexes, on-demand or autoscaled capacity with justification, point-in-time recovery); 7 Neptune (cluster or serverless, subnet and parameter groups, encryption, backups, deletion protection for non-ephemeral environments, loader role and read-only runtime role); 8 S3 Vectors (vector buckets, an index for every required index, encryption, tags, access policies; current provider resources, pinned); 9 optional OpenSearch (only if an implemented and evaluated tier uses it); 10 Runtime compute (ECR with immutable Git SHA tags and scan-on-push, ECS cluster and Fargate tasks, services or a justified consolidation, internal discovery and approved ingress); 11 Workflow and messaging (Step Functions, SQS with dead-letter queues, EventBridge when used); 12 Observability (CloudWatch log groups, dashboards and alarms, metrics for EMR, ECS, SQS, Neptune, DynamoDB, S3 Vectors clients, API latency, LLM usage, errors); 13 Cost and safety (bounded defaults, environment variable files without secrets, deletion protection for stateful resources in persistent environments, explicit cleanup mode for the course environment).

Required scripts (spec 1840-1846): `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh`. Script requirements (1848-1857): bash strict mode; no interactive prompts inside agent-run scripts; refuse dirty source trees before deployment; tag images by Git SHA; greppable step markers; verify the deployed revision; fail loudly with evidence; never hide `terraform plan` output; cleanup requires explicit human invocation and lists affected resources before deletion. **Scripts are authored in Phase 12; they enter the approved registry only by a constitutional diff from factory-engineer after human ratification (`docs/agents.md` section 8). Authoring a script does not approve it, and nobody runs `deploy.sh`, `rollback.sh` or `cleanup.sh` in Phase 12.** Phase 13 finalizes the automation (`check.sh`, `package.sh`, `archive-evidence.sh`, `run-experiment.sh`).

Checks the spec asks for (1859-1860): `terraform fmt -check`, `terraform validate`, a non-destructive plan, shell syntax checks, security scans selected by the team; then present the complete plan summary, add/change/destroy counts, estimated high-cost resources, stateful replacements, IAM changes and required human actions. **Do not apply.** Without a read-only profile the plan cannot be produced (decision 2): report that honestly instead of fabricating a plan summary.

### 3.2 Adversarial read-only review (code-reviewer, nothing written)

Review the complete infrastructure diff in focused passes, each a separate report, in this order: (1) IAM scope, trust policies, separation of runtime and deployment permissions, wildcard actions and resources; (2) network exposure, public subnets, security group chaining, endpoints and egress; (3) stateful resources: replacement or destroy risk, deletion protection, PITR, backups, versioning, lifecycle rules, state design; (4) encryption, secrets, public access, anything that could put a secret in source or plan output; (5) cost: default capacity, NAT, Neptune and EMR sizing, scaling bounds, Spot handling, cleanup mode; (6) scripts: strict mode, dirty-tree refusal, no prompts, greppable markers, no auto-apply, no hidden plan output; (7) consistency with the application contracts of section 1 (names, TTL, buckets, ports, loopback bind); (8) documentation claims not supported by the code. Each finding: severity, file and line, concrete failing input, impact, owning agent. Verdict `APPROVE` or `REQUEST_CHANGES`. The reviewer edits nothing.

### 3.3 Repair loop

1. Orchestrator groups verified findings by owner (almost all are infra-engineer). 2. The owner fixes its artifacts and reruns `terraform fmt -check` and `terraform validate` (and the plan if a profile exists). 3. A fresh code-reviewer rereads the diff. 4. Repeat to two rounds (decision 6), then ask the human. Every repair is recorded as a section of `repairs.md`.

### 3.4 Gate (spec lines 1863-1871)

- Terraform plan contains no unexplained destroy or replacement of stateful resources.
- IAM policies are scoped to actual resources and actions.
- Buckets and databases are not public.
- Default capacity is bounded.
- Secrets do not appear in source or plan output.
- Human reviews and signs the plan before any apply.
- Code reviewer approves the infrastructure diff.

Plus the repository rules: reports use the required contract, reviewer verdicts are recorded, the evidence package of section 9 exists. The first gate item (a plan) and the last-but-one (a human-signed plan) cannot be met without a read-only AWS profile: if the human decides to author offline (decision 2), record these two gate lines as OPEN, not passed.

## 4. Step 0: before any Phase 12 implementation

1. `git status --short`, `git log --oneline -5`, confirm no sbt JVM runs (`ps -axo pid,command | grep "[j]ava.*sbt"`), `ls infra scripts` (expect: not found), `command -v terraform aws docker`, and report the results. Create `docs/agent-runs/phase-12/STATE.md` (the orchestrator's evidence ledger, as in Phases 7 to 11).
2. Read the infra-engineer role file `.claude/agents/infra-engineer.md` and the permission rules (`.claude/settings.json` allow, ask and deny lists; `.claude/hooks/guard-dangerous.sh` rules D1, D6, D9; `guard-write-scope.sh` rows for `infra/terraform/**`, `scripts/**`, `.github/workflows/**`) and report in `STATE.md` what the agent may and may not run: `terraform fmt` and `validate` allowed, `terraform plan` on the ask list, `terraform apply` and `destroy` denied, `scripts/` writes only by infra-engineer. If a needed command is blocked, that is evidence (rule 16.4), not something to route around.
3. Tool check with the human (decision 1): Terraform must be installed by the human before `fmt` and `validate` can run; list what else is missing (AWS CLI, `uvx` for the MCP servers, a security scanner). Do not install anything without the human.
4. Extract the application contract of section 1 into a short table in `STATE.md` for the brief: bucket keys and name grammars, the eight DynamoDB tables with TTL attributes, Neptune keys, S3 Vectors indexes (read `docs/embeddings.md` for the index names and dimensions), the services port and bind rule, the EMR job jars (`sbt packageJobs`), the container image. Cite the file and line for each; mark anything not read as UNKNOWN.
5. Optional constitutional diff (factory-engineer): none planned. Registering scripts in `docs/agents.md` section 8 is a later step (Phase 13 to 14).

## 5. Decisions the human must give before implementation

The orchestrator asks these first and records the answers verbatim in `STATE.md`, as in Phases 7 to 11. Each has a recommendation.

1. **Terraform install and version.** Terraform and (optionally) a security scanner are not installed. Recommended: the human installs the current stable Terraform (and the AWS provider version is pinned by the agent), then the orchestrator records `terraform version` in `tool-versions.md`'s successor note. Alternative: a container image. Without Terraform, `fmt` and `validate` cannot run and the Phase 12 exit evidence is incomplete.
2. **AWS account use in Phase 12.** Recommended: **offline authoring**: no account, no profile; `fmt`, `validate` and script syntax checks only; the plan and signed-plan gate lines stay OPEN and move to the start of Phase 14. Alternative: the human supplies a read-only profile (named by its environment variable only, never a value in a file or prompt) so a real `terraform plan` and read-only inspection become possible; the human approves the account, Region and a cost ceiling first.
3. **Region and environment names.** Which Region, and the environment names (for example `course`, `bounded`)? Names must follow the grammar of section 1 (no 12-digit token, no `amazonaws`). Recommended: one Region, one bounded environment, ephemeral (`cleanup` allowed), plus a documented persistent variant with deletion protection that is not created.
4. **Remote state.** Recommended: document the design (S3 backend with locking and encryption, in a separate bootstrap) but do not create it in Phase 12; local state files are denied-read to agents and are git-ignored.
5. **Network egress.** NAT gateways are a standing cost. Recommended: gateway endpoints for S3 and DynamoDB, interface endpoints only where justified, and no NAT unless a requirement demands it; the agent states the cost trade-off in its report.
6. **Neptune.** Recommended: Neptune Serverless with a low maximum capacity and deletion protection off only in the ephemeral environment. Alternative: a single small instance. The human confirms the cost ceiling.
7. **OpenSearch.** Recommended: not deployed (no implemented and evaluated hot tier exists; the Phase 8 topic index is empty).
8. **Runtime compute.** The repository has one deployable service module (`services`). Recommended: one ECS Fargate service with a documented consolidation justification, since the spec allows "a justified consolidation that preserves independent scaling where needed"; independent scaling of query workers is a later option.
9. **The loopback-only bind.** The services container cannot be reached by a load balancer as built (section 1). Options: (a) Phase 13 adds a configuration switch for the bind host behind a fronting load balancer or private service discovery, as a service-engineer change with a security review; (b) upgrade to Pekko HTTP 1.4.x; (c) a sidecar proxy in the task. Recommended: record it as a Phase 13 BLOCKED-ON for service-engineer; Phase 12 only defines the network and ECS skeleton and states in its report that the service is not reachable until this is resolved.
10. **Script registry.** Recommended: author all six scripts now; register none; the registry stays EMPTY until the human ratifies a constitutional diff in Phase 13 or 14.
11. **Security scan.** The spec says "security scans selected by the team". Recommended: pick one (for example `tfsec` or `checkov`, installed by the human) and `shellcheck` for scripts; if none is installed, report the scan as NOT RUN.
12. **Cost ceilings.** The human gives numbers (for example a monthly total, and per-service defaults for EMR, Neptune, Fargate) that the defaults must stay under. Recommended: write them as variable defaults and as budget resources; do not guess a number.
13. **Review pass structure and repair rounds.** Recommended: the eight passes in 3.2 (as separate reports) or three merged passes (identity and network; stateful and cost; scripts and docs); two repair rounds then ask the human.
14. **Sbt check for this phase.** Phase 12 changes no `.scala` or `.sbt` file. Recommended: no new full `sbt check`; the orchestrator proves with `find -newer .claude/.last-test-run` that no source changed and records the Phase 11 check as still valid; if any Scala or sbt source changes, run the one full check by the last owner. (`CLAUDE.md`: "A change is done only when `sbt check` passes on it"; Terraform is not part of `sbt check` until Phase 13's `scripts/check.sh`.)

## 6. Routing (one owner per artifact, `docs/agents.md` section 3)

| Step | Owner | Deliverable |
|---|---|---|
| 0 | orchestrator / human | Section 4. |
| a1 | infra-engineer | Foundation, network, identity and encryption modules (spec 1 to 3) in `infra/terraform`; `fmt` and `validate` output. |
| a2 | infra-engineer | Data lake, DynamoDB, Neptune, S3 Vectors (spec 4, 6 to 8; OpenSearch only if decided). Names from the application contract. |
| a3 | infra-engineer | EMR, runtime compute, workflow, observability, cost and safety (spec 5, 10 to 13), environment variable files without secrets. |
| a4 | infra-engineer | The six scripts under `scripts/` plus `shellcheck` or syntax checks; no execution of `deploy`, `rollback` or `cleanup`. |
| b | code-reviewer (passes in 3.2) | Read-only review reports, one per pass. |
| c | orchestrator | Group findings by owner, record them in `STATE.md` and `review-findings.md`, ask the human about escalation and scope. |
| d | infra-engineer (and others only for their own artifacts) | Repairs, then `fmt` and `validate` again. |
| e | code-reviewer (fresh) | Re-read of the whole diff; verdict. Repeat d and e to the round limit. |
| f | documentation-engineer | Docs only: `docs/infrastructure.md` (module map, variables, cost estimate, the unresolved bind issue, human actions), README rows; NOT `docs/agent-runs/**`. |
| g | orchestrator (evidence), human (decisions) | Section 9. |
| h | the human | Plan review and signature when a plan exists; otherwise record the gate lines OPEN. |

No agent reviews its own work. Reviewers never write. Each infra step is a separate invocation with a saved brief and report (steps a1 to a4 write different directories, but one owner: run them one after another, not in parallel, so reports and diffs stay reviewable).

## 7. Operating rules (from Phases 7 to 11; put them in every work order)

`docs/agents.md` section 16 binds every agent. In short:
1. **One full `sbt check` per phase, only if source changes** (decision 14). Owners of Scala run only `sbt <project>/test`.
2. **Never two sbt JVMs** (`ps -axo pid,command | grep "[j]ava.*sbt"`). Terraform commands are not sbt, but do not run two Terraform processes in the same directory.
3. **Long commands** use a launch script written with the Write tool, run under `nohup`, logging to the literal absolute path `target/phase12-logs/<name>.log` with a final `EXIT=<code>` line, polled with until-loops (a foreground `sleep` is refused). Do not log to the scratchpad.
4. **A hook block is evidence.** Never rephrase, restructure or use another tool to reach the blocked result; report it verbatim and stop on that path.
5. **Stop-hook loop.** The main-session Stop hook blocks only when a `.scala` or `.sbt` source is newer than the marker; this phase should not trigger it. If it does, a source file changed: find which and report it.
6. Use a fresh agent per step, pointed at `docs/agent-runs/phase-12/STATE.md`, which the orchestrator maintains. Use Opus for infrastructure and review.

**Lessons from Phases 8 to 11 to put in every brief:**
- Edit with the Edit and Write tools only (no `sed`, python or perl rewrites). Guard S1 blocks any command whose text mentions words such as `.env`, `.key`, `credentials`, Terraform state or secret directories: keep audit greps free of those words (say "token"), and never read `*.tfstate`, `*.tfvars` holding secrets or `.terraform/` provider caches. Never write `rm` in any command; do not delete files (move aside or ask). `terraform destroy`, `terraform apply` and destructive AWS CLI calls are denied.
- No `$VAR` write targets in commands; literal absolute paths only; no optional backup steps in a brief. The guard D9 blocks Bash writes to `scripts/` by any agent except infra-engineer, and D8 blocks writes to constitutional files.
- Review before the single check, and do not edit source after it passes. Documentation and `docs/agent-runs/**` are not source.
- **One handback per agent run.** Tell every agent: send the ONE structured final report at the very end, after all checks; if resumed, the next final message is again the single report. If a report is lost, the orchestrator recovers it from the transcript and says so in the evidence.
- **Design for the reviewer's usual findings:** every claim needs evidence (file, line, log); shown or logged text must not carry secrets or internals; derive expected values independently; a test or check must fail on the broken behaviour. For Terraform: no `*` in IAM actions or resources without a written reason; every stateful resource has an explicit lifecycle decision; every default capacity has a number and a reason; every output that could carry a secret is marked sensitive or absent.
- The orchestrator reads each log tail itself (`Success`/`Error` lines and `EXIT=`) before recording a step as done, and writes in `STATE.md` what it observed and what an agent reported. It never writes "validate passed" for a command it did not see pass, and never fabricates a plan summary.

## 8. Hard limits

- **No `terraform apply`, no `terraform destroy`, no deploy, no cleanup, no cloud mutation** by any agent, ever (floor invariants, `docs/agents.md` sections 7 and 13). The human applies, outside agent sessions, in Phase 14.
- **No credentials in any file, prompt, plan output or log.** An AWS profile, if supplied, is named by its environment variable only. Account IDs, ARNs with account numbers and endpoints must come from variables and data sources, not literals (this also keeps resource names free of a 12-digit token, decision 16).
- **Constitutional files** (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) change only through factory-engineer and human ratification. Registering a script or an environment is such a change.
- **No destructive data operation; no force push; no history rewrite.** Commit or push only when the human asks in that session.
- A reviewer never writes. An owner never reviews its own work.
- Record only commands actually run, with their real outcomes. Separate observed output from assumptions. Report failures. An agent report that claims a command that was not run is a graded deduction (spec line 3073): the orchestrator spot-checks each report's central claim against the log before recording it.
- Phase 12 creates no resource. If the human supplies a profile for a read-only plan, that is the only cloud contact allowed, and it is read-only.

## 9. Evidence and report requirements (graded: read this before starting)

The professor grades `docs/agent-runs/` (spec lines 2786-2815, 3015 and the rubric row "Agentic factory and agent reproducibility"; deductions at lines 3068-3073 and 3082). Phase 12 must leave the evidence below, written as the work happens.

### 9.1 Per-step capture (orchestrator, during the phase)

- After EVERY agent invocation: save the agent's final report verbatim under `docs/agent-runs/phase-12/reports/NN-<agent>-<slug>.md` with the header used in Phases 9 to 11 (Source line saying it is verbatim model output assembled by the orchestrator, handback number, first line of the brief, UTC timestamp or "not recorded"). If the report did not reach the conversation, extract it from the transcript and say so. Do this immediately, not in a batch.
- Save the exact brief given to each agent under `docs/agent-runs/phase-12/briefs/NN-<agent>-<slug>.md`.
- Keep `STATE.md` current: every human decision verbatim (option label as chosen), every step with "observed by the orchestrator" versus "agent-reported", log paths, EXIT lines.
- Keep raw logs under `target/phase12-logs/` and copy the evidence-bearing lines (command line, `Success`/`Error` and `EXIT=` lines, the `terraform plan` summary line if a plan exists) into `command-output.md`, with the exact command above each excerpt, verbatim (a small script that copies with `grep`, as in Phase 11, avoids retyping). `target/` is git-ignored, so the excerpt is the durable evidence.

### 9.2 Phase 12 files (end of phase, before the commit)

In `docs/agent-runs/phase-12/`: `prompt.md` (this file, with the human's ratification noted), `overview-phases-0-11.md`, `STATE.md`, `briefs/`, `reports/`, `command-output.md`, `review-findings.md` (every verified finding with severity, file and line, failing input, impact, owner, status fixed / recorded as limit / escalated, rerun evidence), `repairs.md` (one section per repair), `human-decision.md` (human-owned; the orchestrator prepares the blank form at phase start and fills only factual lines with the human's permission), `evidence-index.md` mapping the spec's names to these files (agent-report to `reports/`, review-report to `review-findings.md` and the reviewer reports, test-report to the command output of `fmt`, `validate`, `plan` and syntax checks, human-gate to `human-decision.md`, repair-NN to `repairs.md`, commit.txt to `commit.md`), and `commit.md` (after the human approves; the hash goes in a follow-up commit). Also update `docs/agent-runs/provenance-ledger.md` with the Phase 12 agents and `docs/agent-runs/tool-versions.md` (or a successor note) with the observed `terraform version`.

The `human-decision.md` gate must state (spec lines 2800-2806): what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash. The orchestrator fills these from recorded facts and leaves every tick to the human.

### 9.3 Integrity rules

- Reports and records separate observed output from assumptions; cite the log file and line; never present an agent claim as an observed fact.
- No hidden model reasoning is stored anywhere in the evidence.
- No secret value appears in any evidence file; scan the files you assemble (pattern grep for AWS key ids, private-key headers, GitHub, Slack and `sk-` token shapes, and for 12-digit account numbers; say it was a pattern grep).
- Manual edits by the human or the orchestrator to anything an agent produced are disclosed in the phase files (what, why, when).
- The commit of the evidence goes in the same phase commit (spec: one commit per phase; the hash is recorded in a follow-up commit, as in Phases 6 to 11).

## 10. Definition of done for Phase 12

- Section 4 reported; decisions of section 5 recorded.
- `infra/terraform` and `scripts/` exist with all required modules and the six scripts; `terraform fmt -check` and `terraform validate` pass with the output observed by the orchestrator (or the phase is reported BLOCKED-ON the Terraform install, not claimed done).
- Review passes returned APPROVE (or REQUEST_CHANGES with all verified critical and major findings fixed and re-reviewed); no reviewer wrote code.
- A non-destructive plan and its summary exist and the human signed it, OR (decision 2, offline) those two gate lines are recorded OPEN with the reason; they are never marked passed without a plan.
- No `terraform apply`, no cloud resource, no secret in any file; the constitutional files are unchanged unless the human ratified a diff.
- Section 9 evidence complete and committed; the open items (the loopback bind, the cloud composition gap, the registry still EMPTY) are listed in `STATE.md` and in `docs/infrastructure.md`.
