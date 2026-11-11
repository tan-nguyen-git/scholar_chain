# ScholarChain

ScholarChain is a Scala 3, Hadoop, Spark, AWS, Graph-RAG project. Hadoop MapReduce on Amazon EMR parses and normalizes scholarly publication records. Entity resolution links researcher name variants to canonical identities. Spark on EMR builds a temporal coauthorship graph and its analytics. Storage adapters load Amazon S3, Neptune, DynamoDB, and S3 Vectors. A Graph-RAG runtime answers collaboration questions with auditable evidence paths, exposed as independently scalable RESTful microservices.

Status: this file is constitutional. It is a draft until a human ratifies it and the session is restarted.

## Module dependency boundaries

sbt projects and source roots:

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

Rules:

- core holds shared domain records, stable identifiers, serialization, and configuration contracts. It has no dependency on any other ScholarChain module.
- hadoop, entityResolution, sparkAnalytics, storage, and rag depend on core and on nothing else in ScholarChain. They must not depend on each other.
- sparkAnalytics consumes Hadoop outputs as files under contracts defined in core. It must not import hadoop module code and must not reparse raw data.
- rag reaches storage only through ports defined in core. It must not import storage classes.
- services is the only composition root. It may depend on storage and rag, but holds no Hadoop or Spark algorithm.
- Tests may depend on any module. Test code never enters a production dependency.
- crossModuleTests (test-engineer) and datasetValidation (dataset-engineer) are test-only projects. They have no production sources, are never published or packaged, and no project depends on them.
- Hadoop and Spark dependencies use the Provided scope when the runtime supplies them.
- Dependency cycles are forbidden.

## Commands and definition of done

- `sbt check` is the repository definition of done. It runs format checking, compilation, tests, module contract tests and cross-module contract tests that need no AWS, and `markTestRun`.
- Module contract tests are the serialization, schema-version, and wire-format tests of the shared records. They live in `modules/core` and belong to domain-engineer. Cross-module contract tests check producer and consumer agreement across modules. They live in `tests/contracts` and belong to test-engineer.
- `sbt fmt` formats the code. `sbt packageJobs` and `sbt dockerLocal` package artifacts locally.
- `sbt markTestRun` writes `.claude/.last-test-run` only after tests pass. No agent writes that marker by hand.
- Each phase runs one full `sbt check`, by the last owner in the phase. Every other owner runs only `sbt <project>/test` for its own project. Every phase also gets an independent code review. If the full check fails, the owner fixes it, code-reviewer reviews the fix, and one more full `sbt check` runs. If that also fails, the orchestrator stops and asks the human architect. See `docs/agents.md` section 16.
- A change is done only when `sbt check` passes on it, every behavior change has feature tests, the owner's report uses the required contract with STATUS COMPLETE, and reviewer verdicts are recorded for implementation work.
- Never report a command as successful unless its successful output was observed.
- Build and tooling commands exist only after Phase 2. Before then, no Scala or sbt source exists, and the Stop hook passes.

## Ownership

- One owner per artifact. The ownership table is in `docs/agents.md` section 3, and it is authoritative.
- An agent asked to change another owner's artifact declines and names the owner.
- Subagents do not invoke one another. All routing passes through the orchestrator.
- Reviewer agents never write. Implementation agents never review their own work.

## Tests and provenance

- Every behavior change ships with feature tests in the owning module's tree, or with tests under `tests/` for test territory.
- Every data transformation records provenance: source dataset identifier and version, pipeline run identifier, and transformation identifier.
- Every graph element and every runtime claim (an answer, an evidence path, a metric) carries provenance back to the source record and the pipeline run that produced it. A claim without provenance fails the module contract tests, and the cross-module contract tests check that provenance survives each producer and consumer boundary.
- Reports separate observed output from assumptions. Never present an assumption as an observation.

## Secrets

- Secrets live only in AWS Secrets Manager, encrypted with KMS, or in approved local placeholders (`docs/agents.md` section 12).
- No secret value appears in the repository, logs, reports, prompts, or MCP configuration. Environment variable names are allowed. Values are not.
- Reads of `.env*` files, key files, credential stores, Terraform state, and secret directories are denied to every agent.

## Infrastructure

- All AWS infrastructure is defined in Terraform under `infra/terraform`.
- Terraform `apply` and `destroy` are denied to every agent. The human architect runs apply through the path in `docs/agents.md` section 7.
- Direct cloud-console mutation is forbidden as an implementation path. A console change is undocumented drift. It is recorded as an incident and reconciled through Terraform.
- Read-only inspection is allowed for infra-engineer through the read-only AWS API server, AWS CLI describe and list calls, and Terraform documentation.
- Destructive AWS CLI and SDK operations are denied to every agent.

## Autonomy and safety floor

- Autonomy widens only through the authority matrix in `docs/agents.md`, after human ratification.
- The floor invariants are: dangerous-command guard, test-stop hook, formatter behavior, secret-read denial, Terraform apply and destroy denial, destructive AWS denial, and force-push denial. They are listed in `docs/agents.md` section 13. A change that weakens one is a blocked diff.

## Memory layers

1. Role rules are timeless and live in `.claude/agents/<name>.md`.
2. Shared project memory is stable facts and conventions. It lives in this file and in `docs/agents.md`.
3. Task details belong to one run. They go in the work order and the task output, and into `docs/agent-runs/` as phase evidence. They never go into role files or shared memory.

Phase evidence format is defined in `docs/agent-runs/README.md`. Hidden model reasoning is never stored.

@docs/agents.md
