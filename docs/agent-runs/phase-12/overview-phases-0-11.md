# ScholarChain so far: Phases 0 to 11 in plain language

Written by the orchestrator on 2026-11-11 for the human, before Phase 12. It is a summary, not a new record: every number and statement comes from the repository's own records (`git log`, `README.md`, `docs/*.md`, `docs/agent-runs/phase-NN/`, the Phase 11 logs). Where I did not read a phase's record in this session, I say what the commit message says and nothing more. The detailed evidence for any line is in `docs/agent-runs/phase-NN/` (start with each phase's `evidence-index.md`).

## 1. What the project is, in one paragraph

ScholarChain answers questions like "how many co-authors does Ada Lovelace have?" or "what is the shortest collaboration path between two researchers?" from scholarly publication data (DBLP, with OpenAlex, Crossref and ORCID for matching). It does this in layers: Hadoop jobs clean and normalize the raw records; an entity-resolution step decides which author-name spellings are the same person; Spark builds a co-authorship graph over time and computes measures on it; storage adapters can load the results into AWS services; a "Graph-RAG" runtime plans a question, looks up facts in the graph, writes an answer and checks every claim against evidence; and a REST service exposes all of it. The whole thing is built by a team of 18 AI agents, each owning one part of the repository, while you (the human architect) decide and approve.

```text
raw scholarly data
   -> Hadoop (parse, normalize, join ids, team and pair expansion)      Phases 3-4
   -> Entity resolution (who is the same person?)                       Phase 5
   -> Spark (time-windowed co-authorship graph + graph measures)        Phase 6
   -> Storage adapters (S3, DynamoDB, Neptune, S3 Vectors)              Phases 7-8
   -> Graph-RAG runtime (plan, retrieve, answer, verify claims, audit)  Phase 9
   -> REST service (auth, jobs, evidence, health)                       Phase 10
   -> Adversarial testing and full review                               Phase 11
   -> NEXT: Terraform for the AWS environment                           Phase 12  (you are here)
```

## 2. How the work is organised (the agent system)

- **Orchestrator (this session):** reads your instruction, picks the owning agent, passes a written "work order", reads the agent's report and presents results to you. It does not do specialist work.
- **18 specialist agents**, each with a fenced tool list and a fenced set of files it may write (for example `hadoop-engineer` owns `modules/hadoop`, `infra-engineer` owns `infra/terraform` and `scripts`). An agent asked to edit someone else's files must decline.
- **Reviewers and testers are separate** from the people who write code: `code-reviewer` can only read; `test-engineer` writes tests but never changes production code. No agent approves its own work.
- **Safety rails (hooks):** a guard blocks dangerous commands (secrets, `terraform apply`, destructive AWS calls, force push); a write guard enforces file ownership; a formatter hook formats Scala; a stop hook refuses to end a session if source changed after the last passing test run. These rails are the "floor": nothing may weaken them without your ratification.
- **Your gates:** you decide at the start of each phase (the "section 5 decisions"), you approve the result (the `human-decision.md` form), and you commit.
- **Evidence:** every phase leaves its work order, every agent's report, command output, review findings, repairs, your decisions and the commit hash under `docs/agent-runs/phase-NN/`. The professor grades this directory.

## 3. What each phase did

| Phase | What it produced | Notes from the record |
|---|---|---|
| 0 | The first seed agent (`factory-engineer`) | Commit `eceeca4`. |
| 1 | The agent system: `CLAUDE.md`, `docs/agents.md`, 18 agent files, hooks, permission rules, MCP configuration | You ratified it. It is "constitutional": changing it needs your approval and a session restart. |
| 2 | The build skeleton and the definition of done, `sbt check` | `sbt check` formats, compiles and tests every module and writes a marker that proves tests ran. |
| 3 | Shared data contracts (records, ids, configuration, serialization), dataset manifests and the DBLP/OpenAlex/Crossref/ORCID sample plans | `modules/core` and `datasets/`. Everything else depends on `core`. |
| 4 | Hadoop jobs: parse DBLP XML, normalize, join identifiers, expand teams into author pairs, export for Spark | `modules/hadoop`. |
| 5 | Entity resolution: matching rules, thresholds, an adjudication port for a language model, a review queue, Hadoop blocking | `modules/entity-resolution`. The policy `er-researcher-v1` is **untuned and unvalidated**: there are no gold labels, so identity confidence is shown as UNCALIBRATED. |
| 6 | Spark: a yearly co-authorship graph and measures (degree, components, k-core, communities, bridges, shortest paths) | `modules/spark`. Results were checked against plain reference algorithms on known graphs. |
| 7 | Storage adapters for S3, DynamoDB, Neptune and S3 Vectors, plus local in-memory versions | `modules/storage`. The four tests that would call real AWS are switched off, so these adapters have **never talked to AWS**. |
| 8 | Embeddings and vector-index population | A simple "hash" embedder stands in for a real model, so semantic scores prove the plumbing, not search quality. |
| 9 | The Graph-RAG runtime: ten stages from question planning to a claim-checked, audited answer; abstains when a name is ambiguous or evidence is missing | `modules/rag`. A rule-based local stand-in replaces a real language model. Benchmarks: 39 known-graph and 14 DBLP questions, all passing with that stand-in. |
| 10 | The REST service: query, jobs, evidence, graph, explain, health and metrics endpoints, bearer-token auth, idempotent requests, circuit breaker | `modules/services` (Pekko HTTP). It listens on **loopback only** and keeps everything **in memory**. |
| 11 | Adversarial testing and a full read-only review, then repairs | 85 new adversarial tests found 5 real defects; every MAJOR and MEDIUM review finding was fixed; one full `sbt check` passed. Committed as `7e07e10` (hash recorded in `d2a5f8c`). Not pushed. |

## 4. Numbers you can quote (observed)

- Full `sbt check` at the end of Phase 11: **2990 tests passed, 0 failed, 4 canceled** (the four AWS-integration tests), in 1611 s. Phase 10's check had 2897 passed.
- Roughly: core 1236, hadoop 150, entity-resolution 104, spark 67, storage 324, rag 249, services 79, cross-module tests 738, dataset validation 43 (the order follows the build file; the log does not name the projects).
- 26 commits before Phase 11 and 2 more for it (28 in total at `d2a5f8c`).

## 5. What is real and what is not yet

| Real (done and tested locally) | Not real yet |
|---|---|
| The code for every layer, on fakes, local files and small DBLP samples (bounded cohorts of 1,000, 10,000 and 50,000 records exist) | **Nothing has ever run on AWS.** No account, no EMR cluster, no Neptune, no DynamoDB table, no S3 bucket was created |
| The graph measures, checked against reference algorithms | A **real language model**: answers come from a rule-based stand-in; no Bedrock call was ever made |
| Claim checking, abstention, an audit trail for each answer | **Search quality**: the embedder is a hash function |
| Auth, idempotency, jobs, error handling in the REST service | **Identity accuracy**: `er-researcher-v1` is untuned; chained matches are flagged but not prevented |
| The agent system and its evidence trail | **Terraform, deployment scripts, the final report, the demo video** (Phases 12 to 17) |

## 6. Things Phase 11 left open (from `human-decision.md`)

- **F-1:** `.claude/settings.local.json` still had extra allow entries (`git apply *`, `python3 -I -`, a `grep` entry). You said you would remove them yourself. It is a local, git-ignored file.
- **`version=`:** should the Hadoop `dblp-extract` job also require `version=`? Undecided (it defaults to a fixed snapshot name).
- **Provenance ledger:** `docs/agent-runs/provenance-ledger.md` is a draft; phases 0 to 8 need your input on who edited what by hand.
- **Not pushed:** `main` is two commits ahead of `origin/main`.
- **Known limits (documented):** the extra entity-resolution flags do not reach Spark; the vector-index spec key layout changed (no migration, no cloud data existed); resource names must not contain a 12-digit number or `amazonaws`; the two reviews were by reading, not running.

## 7. What Phase 12 is, and what it needs from you

Phase 12 asks `infra-engineer` to **write** the AWS infrastructure as Terraform code (network, security, storage, EMR, DynamoDB, Neptune, S3 Vectors, ECS, queues, monitoring, cost limits) and six deployment scripts. It writes code and checks it; it **creates nothing in AWS**. Only you can run `terraform apply`, later, in Phase 14.

Before it starts you will be asked:

1. **Terraform:** is it installed? (It is not, today. AWS CLI is not installed either.)
2. **AWS account:** offline authoring (recommended; no account needed) or a read-only profile so a real plan can be produced.
3. Region and environment names, remote state, network egress (NAT or endpoints), Neptune size, runtime shape, cost ceilings (you give the numbers), the security scanner, review structure.
4. **How to deal with the loopback-only service** (the service as built cannot be reached by a load balancer). This is a design question for Phase 13, but Phase 12 will report it.

The full list, with recommendations, is in `prompt.md` section 5. Without Terraform installed, the two checks that prove the code (`terraform fmt` and `validate`) cannot run, so the phase cannot be reported done.

## 8. Short glossary

- **Constitutional file:** `CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`; changes need your ratification.
- **Floor invariant:** a safety rail no agent may weaken (secret-read denial, apply/destroy denial, force-push denial, test-stop hook and so on).
- **Hook block:** the guard refusing a command. It is evidence; the agent reports it and does not work around it.
- **Orchestrator:** the main session that coordinates agents.
- **Owner:** the single agent allowed to write a given part of the repository.
- **STATE.md:** the orchestrator's running ledger for a phase.
- **Gate:** the list of conditions a phase must meet; you tick it in `human-decision.md`.
- **Graph-RAG:** answering from a knowledge graph with retrieval and checked evidence, instead of from a model's memory.
- **Abstain:** the system refuses to answer when evidence or identity is not good enough.
