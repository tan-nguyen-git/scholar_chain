# Phase 15 work order

Phase: 15 (run the data pipeline and elasticity experiments; spec lines 2000-2070). Stages in `docs/agents.md` section 6: S14 `infra-engineer` (Terraform and script authoring), S15 and S16 `deploy-engineer` (bounded pipeline runs and deploys), S18 `experiment-engineer` (experiments and load tests), S13 `code-reviewer` (review). The orchestrator routes. It does not do their work.
Work order file: this file
Prepared by the orchestrator: 2026-11-16, at the end of the Phase 14 session, at the human's request ("prepare a prompt for phase 15").
Spec work order: `../scholar_chain_spec.md` lines 2000-2070 (read first), plus the evidence rules the spec says the professor grades. Read lines 1956-1998 (Phase 14 gate) to see what Phase 14 left open.
Constraints carried from earlier phases: `docs/agent-runs/phase-12/carried-constraints.md` (USD 25 total across AWS, Anthropic and Voyage, Region us-east-2, honesty rule). Phase 14 evidence: `docs/agent-runs/phase-14/` (`evidence-index.md`, `human-decision.md`, `repairs.md`, `review-findings.md`, `reports/`) and `reports/deployments/`.

Nothing in section 1 was re-verified when this file was written unless it says "observed". The new orchestrator session re-checks what it relies on.

## 0. How to start the Phase 15 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md (lines 1956-2070), docs/agent-runs/phase-12/carried-constraints.md, docs/agent-runs/phase-14/evidence-index.md, docs/agent-runs/phase-14/human-decision.md, docs/agent-runs/phase-14/repairs.md, docs/agent-runs/phase-15/prompt.md, and the memory notes. Then follow section 4 of the Phase 15 prompt one step at a time. Start with step 0 (human decisions) and do not start any step that costs money, applies Terraform, or turns Neptune or EMR on without the human's written approval in chat. Report observed output separately from assumptions.
```

The project is due about **2026-11-24** (memory note, from the human on 2026-11-10; the spec puts the deadline at 2026-11-24 to 2026-11-25 23:00 CST at line 3006, per the Phase 13 prompt; not re-read). About 8 days remain on 2026-11-16 for Phases 15, 16 and 17.

## 1. State at the end of Phase 14 (as recorded on 2026-11-16)

Deployed (the human applied; agents observed with read-only calls; see `docs/agent-runs/phase-14/evidence-index.md`):
- The `course` environment, us-east-2: the 135-resource plan applied (reported, not observed; per-type counts matched). Neptune and EMR clusters are **off**. The ECS service `scholarchain-course-services` is ACTIVE with desired count **0**, on task definition revision 1.
- ECR image tag `b0107b54406217de8a3f2dd7011b48b22548dcab` is present (digest `sha256:1eae309a68458c5546668559bba4129fb3f6f2c04e4971bbb75bbc5d1822fc6a`). The release stage was run by the human. Previous release SHA is UNKNOWN (no rollback target).
- Smoke test: OK exit 0, 0 failed checks, HTTP check NOT RUN (no ingress, empty container command).
- Secrets Manager: `voyage-api-key` and `services-query-token` have a current version. `anthropic-api-key` is empty (the human is waiting for the key). Values never read by any agent.
- HEAD is `be4bfb3` plus the commit that adds the Phase 14 run record and this file (check with `git log`). Nothing has been pushed. Branch `phase-13` holds Phase 13 and 14 work.

Account and budget:
- The human upgraded the account to the Paid plan and set a USD 20 monthly spend limit in the upgrade flow (reported, screenshots). After the upgrade `aws emr list-clusters` returned an empty list (observed once, readonly profile). Before it, a service control policy denied EMR. **Creating an EMR cluster is untested.**
- The human saw AWS cost as $0 (reported). Whether AWS credits count toward the USD 25 cap is an open question to the professor.
- The professor's reduced-scale reply to a classmate approved: runs at about 10.5k and 50k DBLP works, up to 10,000 voyage-4-lite vectors, a smaller elasticity experiment, and kept the USD 25 cap. The human emailed the professor to ask whether the same applies here and is **waiting for the answer**. Until then the human plans on those reductions as an assumption. The report must say so. The human's own earlier approved items stay: 168-pair gold set, per the project memory.

Scripts and plans:
- Registered scripts (`docs/agents.md` section 8) and the one approved environment `course`. `deploy.sh` needs a plan whose `.meta` git SHA and image tag equal HEAD, a clean tree, and `TF_VAR_allowed_account_ids` in the environment. `plan.sh` pins the image tag to HEAD, so any plan taken at a HEAD other than the released commit shows a replacement of `module.compute.aws_ecs_task_definition.services`. The plans made at b338593, b4412d8 and 89b1ea5 are not approved for apply. The one applied plan is the b0107b5 plan. All plan files are under `target/terraform-plans/` (gitignored).
- Terraform `apply` and `destroy` stay with the human, outside agent sessions (section 7).

## 2. Gaps between the spec's Phase 15 and what exists (to verify first)

Observed on 2026-11-16 unless noted:
1. **No autoscaling resources.** A grep of `infra/terraform` for `aws_appautoscaling` found no resource, only a comment in the DynamoDB module. The spec's scaling-rules table (EMR managed scaling, ECS target tracking, SQS backlog scaling) has nothing to show yet. DynamoDB is on-demand.
2. **One ECS service,** `scholarchain-course-services`. The spec names separate embedding workers, graph retriever, vector retriever, and rank and synthesis services. Whether the single service can stand in for them is a design decision, not an observed fact.
3. **No ingress.** The smoke test says no load balancer or ingress exists and the task has no container command, so the service is not reachable. HTTP checks run only in the smoke script's `--local` mode. The Phase 13 notes say the service's HTTP bind accepts only loopback hosts and wires only local clients (carried from Phase 12, not re-read in this session). Check whether Phase 13 fixed that.
4. **Code does not call Anthropic or Voyage yet.** `ServiceSettings.scala` only defines the environment variable names (`ANTHROPIC_API_KEY`, `VOYAGE_API_KEY`); the file says nothing reads them. Experiments C (embedding backlog), D (LLM latency) and E (retrieval modes) need real provider clients. Confirm in the code.
5. **No data in the cloud.** The data lake, tables and vector indexes are empty. Neptune is off. EMR has never run.
6. **Anthropic key not available yet.** Synthesis and LLM-latency measurements wait for it.
7. **Gold set.** None exists per the Phase 13 notes (Phase 16 work). Not a Phase 15 blocker.

## 3. What each experiment needs at reduced scale

| Experiment | Needs that does not exist yet | Cost drivers | Can run before the Anthropic key? |
|---|---|---|---|
| A Hadoop and Spark baseline | EMR creation untested; the state machine runs a local-runner entry point, not a cluster one (Phase 12 note F4, to verify); a bounded corpus in S3 | EMR hours | Yes |
| B Burst | Experiment A done; EMR managed scaling configured and evidenced | EMR hours | Yes |
| C Embedding backlog | A queue consumer that embeds (Voyage client), ECS scaling on SQS backlog | Voyage tokens, Fargate hours | Voyage key exists; the consumer does not |
| D Query load | Ingress, a reachable service, loaded graph and vectors, Anthropic key | Neptune about USD 0.30 per hour (a classmate's figure, unverified), Fargate, LLM tokens | No |
| E Retrieval modes | Loaded graph and vectors, Anthropic key for answers | Neptune, vector queries | No |
| F Failure and recovery | A safe failure to inject (worker kill, poison message), a dead-letter queue exists | Small | Partly |

At the reduced scale the human proposes (10.5k and 50k works), run only what yields the strongest evidence within USD 25 and state what was not run and why.

## 4. Steps for the Phase 15 orchestrator

Do one step at a time. Every step ends with a report that separates observed from assumed. Section 16 rules of `docs/agents.md` apply (one sbt JVM, hook blocks are evidence, no rephrasing around a block).

**Step 0. Human decisions first (orchestrator asks; the human answers in chat).**
1. Has the professor replied? What exactly did the reply say (paste it)? If the reply refuses a reduction, rescope.
2. Do AWS credits count toward the USD 25? Current actual spend per provider (AWS, Anthropic, Voyage): ask the human to read the billing pages and report the numbers.
3. Which AWS early cost controls did the human enable in the upgrade flow? (None were recorded.)
4. Has the Anthropic key arrived and been stored? (Never ask for the value.)
5. Which experiments, in priority order, within budget? Suggested default: A and a reduced B, then F, then C, and D and E only if the key and ingress exist.
6. The Phase 14 pending items in `docs/agent-runs/phase-14/human-decision.md` (rule 4 ruling, ratification). Not blockers for Phase 15, but remind the human.

**Step 1. Verify the starting state (orchestrator, read-only).** `git status`, `git log -3`, that nothing is running that costs money (ECS desired count 0, no Neptune, no EMR, using read-only calls), and the gaps in section 2. Record what was observed.

**Step 2. Scope the missing infrastructure (infra-engineer, S14).** Work order: author the smallest Terraform change set that the chosen experiments need, as a plan and not an apply. Likely candidates (confirm against step 0): a way to reach the service for HTTP checks (for example a load balancer or a public task address, with the cost stated), ECS and EMR scaling policies with bounded minimums and maximums, and the Neptune enablement. Each item carries a monthly or hourly cost estimate and a teardown path. Do not edit application code. Output: a diff, `terraform fmt` and `validate` results, a read-only plan through the registered script, a security note (IAM, security groups), and a cost table. The plan is made at the HEAD that will be deployed, with a clean tree.

**Step 3. Review (code-reviewer, S13).** Independent review of step 2 before the human sees it. Findings routed to the owner. If the full check fails, section 16 rule 1 applies.

**Step 4. Human approval and apply.** The human reviews the plan, its checksum and the cost table, confirms the budget remaining, and runs the apply themselves. The orchestrator never runs apply. Record the plan checksum and the apply result as reported.

**Step 5. Deploy and verify (deploy-engineer, S16).** Registered scripts only. Raise the desired count only with the human's approval and a stated cost for the run window. Smoke test. Gate from the spec: services healthy, digests match the commit, a smoke query returns an evidence-backed response, no critical alarm.

**Step 6. Run the approved experiments (experiment-engineer, S18).** One committed manifest per experiment (YAML or JSON), raw metrics immutable, derived plots reproducible from scripts, commit SHA and dataset snapshot and resource limits and start and end time recorded, failed runs reported. Tear down Neptune, EMR and extra tasks right after each run (the human approves any teardown that deletes data). The elasticity gate: at least one scale-out and one scale-in event with synchronised timestamps.

**Step 7. Cost ledger and limitations (documentation-engineer later, S19).** Record cost per experiment, dataset sizes, results, and everything that could not be evaluated, as the professor asks. Say plainly which sizes rest on the classmate's reply if the professor has not confirmed.

**Step 8. Close.** Independent review of the phase evidence, then the human ratifies. Assemble `docs/agent-runs/phase-15/` as in Phase 14 (work order, numbered reports, command output, review findings, repairs, evidence index, and the human-owned decision and commit files).

## 5. Rules and escalations (from `docs/agents.md` section 7, repeated for this phase)

- Terraform `apply` and `destroy` are the human's. Destructive AWS operations are denied.
- Ask the human before any of: turning on Neptune, EMR or ECS above the baseline; large Bedrock or LLM usage; a spend-limit change; any security change (IAM, KMS, secrets, security groups, public access); deleting data (including ECR images, buckets, tables, vector indexes); any new environment.
- Keep the USD 25 total across AWS, Anthropic and Voyage, and track each provider separately. AWS also has a USD 20 monthly hard limit set by the human; treat reaching it as a stop condition, because AWS pauses the project (the effect of the pause on running resources and stored data is unknown).
- Do not tune the implementation during a run and report it as one experiment. Do not edit production algorithms to fit results.
- Never claim success without observed output. Never present an assumption as an observation.
- Secrets: never read, print or request values.

## 6. Human tasks to remember

- Wait for the professor's answer and relay it verbatim.
- Store the Anthropic API key when it arrives (`aws secretsmanager put-secret-value` with a hidden prompt).
- Confirm the AWS Budgets alerts and the early cost controls you enabled.
- Review and apply any Terraform plan yourself. Approve each run window with a cost.
- Phase 14 leftovers: the rule 4 ruling, the ratification lines, and the accepted commit hash in `docs/agent-runs/phase-14/`.
