# Phase 13 work order

Phase: 13 (create reproducible build, deployment, and experiment automation; spec lines 1873-1954). Stage in `docs/agents.md` section 6: scripts are S14 (`infra-engineer`, which owns `scripts/**` and `.github/workflows/**`); the full check is S12 (`test-engineer`); review is S13 (`code-reviewer`); documentation is S19 (`documentation-engineer`). Service, Spark, Hadoop, rag and storage changes carried in below belong to their own owners and stages (S11, S06, S04, S08 to S10, S07).
Work order file: this file
Prepared by the orchestrator: 2026-11-13, at the end of the Phase 12 session, at the human's request ("read ../scholar_chain_spec.md and inspect the structure in docs agent run then write prompt for next phase 13, make sure to tell new section the remaining open task"). It is a DRAFT until the human ratifies it in the Phase 13 session.
Spec work order: `../scholar_chain_spec.md` lines 1873-1954 (read first), plus Phase 14 (1956-1998) and Phase 15 (2000-2070), because Phase 13 scripts must serve both. Spec evidence rules the professor grades: lines 759-838, 2786-2815 (per-phase evidence files and the human-gate statement, read again for this prompt), 3005-3023 and the deduction list at 3046-3086; they apply unchanged. Lines 1873-1998 and 2000-2070 and 2786-2815 were read by the orchestrator in this session; the rest of the spec was not re-read.
Constraints carried from the human and the instructor: [../phase-12/carried-constraints.md](../phase-12/carried-constraints.md) (USD 25 total, scale reductions, Anthropic and Voyage, Region us-east-2, honesty rule). Read it first.

## 0. How to start the Phase 13 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md (lines 1873-1998), docs/agent-runs/phase-12/carried-constraints.md, docs/agent-runs/phase-12/STATE.md, docs/agent-runs/phase-12/commit.md, docs/agent-runs/phase-12/review-findings.md, docs/infrastructure.md (sections 6, 12 and 13), infra/terraform/README.md ("Accepted residuals" and "Limits and recorded review items") and docs/agent-runs/phase-13/prompt.md, then run Phase 13 following that prompt. Start with section 4 (step 0), and ask me the section 5 decisions before any script or source is written. Capture the evidence described in section 9 as you go, not at the end.
```

The project is due **2026-11-24 to 2026-11-25 23:00 CST** (spec line 3006; the orchestrator memory note says about 2026-11-24). On 2026-11-13 about 11 days remain for Phases 13 to 17. Phase 13 and Phase 12 both write under `scripts/`; Phase 12 is closed, so there is no overlap now.

## 1. State at the end of Phase 12 (observed by the orchestrator, 2026-11-13)

- `main` is at `719e56a` (`phase-12: record commit hash`); the Phase 12 commit is `c6654d3`. Neither is pushed (`git branch -vv`: ahead of `origin/main` by 4). Working tree clean after the commits.
- Last green `sbt check`: `target/phase12-logs/check.log`, `EXIT=0`, 1422 s, 2026-11-12 23:12. Nine `Tests:` lines, 0 failed: 1236, 150, 104, 67, 324 (4 canceled, AWS-tagged), 249, 79, 738, 43. Marker `.claude/.last-test-run` dated Nov 12 23:12. No Scala or sbt source changed in Phase 12.
- Exists now: `infra/terraform` (modules foundation, network, identity, data-lake, dynamodb, neptune, vectors, emr, compute, workflow, observability; environment `course`; README; lock file) and six scripts `scripts/plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh` plus `scripts/lib/plan-classify.jq`. **None has ever been run. None is registered**: the registry in `docs/agents.md` section 8 is EMPTY.
- **Does not exist (observed with `ls`): `scripts/check.sh`, `package.sh`, `run-experiment.sh`, `archive-evidence.sh`, `load-tests/`, `.github/`.** `experiments/manifests/scale-v1.yaml` exists (cost limit 0, human approval required).
- Toolchain observed 2026-11-13 with `command -v`: Terraform v1.17.2 (`/opt/homebrew/bin/terraform`), `tfsec`, `shellcheck`, Docker. **AWS CLI: not found. `uvx`: not found** (so the MCP servers `aws-api` and `aws-docs` cannot start; `github` and `terraform-docs` closed their connection in Phase 12).
- No AWS account, profile or credential is known to the repository or the agents. No cloud call has ever been made by any phase. Terraform behaviour, AWS behaviour and all prices are unverified.
- Phase 12 evidence: `docs/agent-runs/phase-12/` (31 reports, `repairs.md` with four rounds, `human-decision.md`, `commit.md`). Fresh independent full-diff reviews found a major defect (B-01 in `deploy.sh`) that eight passes and three re-reviews had missed.

## 2. REMAINING OPEN TASKS carried from Phase 12 and earlier (read this before anything else)

Group A: things Phase 13 must do or decide (owners in brackets). Details and wording are in `docs/agent-runs/phase-12/review-findings.md`, `repairs.md` and `human-decision.md`; the orchestrator re-reads them, it does not trust this list.

1. **The services task cannot be reached and has no cloud wiring.** `HttpServer.bind` accepts only loopback hosts; `Main` wires only `LocalObjectStore`, `LocalDynamoDbClient` and the rule-based model (`docs/services.md` 4.4, 14, 17.1). A started ECS task exits 2 as built. Needed: a bind-host switch behind a fronting path (or an alternative), `Main` arguments, provider key variable names matching the Terraform secret records (service-engineer, with a security review). The real smoke query (spec 1915) depends on this.
2. **Spark placeholders F3, F8** (spark-engineer): `LoadNames.bucket` and `LoadNames.dynamoTable` cannot be set from the command line; the loader refuses a manifest whose names differ from Terraform; decision D8 (analytics table name: Terraform default `scholarchain-course-analytics` vs Spark literal `scholarchain-analytics`).
3. **Hadoop F4** (hadoop-engineer): the state machine runs `scholarchain.hadoop.runtime.JobMain`, a local-runner CLI; there is no cluster entry point; `requireFresh` does not see S3 outputs. `run-bounded-pipeline.sh` cannot run a real EMR step until this is fixed.
4. **Embeddings F7, P8-06, D9** (rag-engineer, storage-engineer): baseline embedding label, vector bucket per model, manifest dimension 1024 versus the 256-dimension index (Voyage `voyage-4-lite`). Stored and query vectors must use the same model and dimension.
5. **Loader task definitions** (infra-engineer): none exist; the loader security group exists. **Dockerfile revision label** (build-engineer): `deploy.sh --skip-build` checks it; the image does not carry it yet.
6. **Script registry** (factory-engineer, human ratification, then a session restart): nothing runs under agent control until the scripts are registered (`docs/agents.md` section 8). Phase 14 entry gate "approved script in the registry" needs this first.
7. **Round 4 minors not fixed** (infra-engineer, optional): F3 (classifier header and `plan.sh:349` say PROTECTION-REMOVED covers budget and EBS; only alarms reach it), F5 (`cd ""` outside a git repository, bash 3.2 UNVERIFIED), F7 (workspace refusal runs after the plan is saved), F8 (default CPU and memory pair 512/1024 not run through `terraform console`), F9 (`SC_OPS_RELEASE_DIR` unpinned), F10 (deployment role lacks `ecs:ListTagsForResource`, UNVERIFIED), B-13 (sed buffering). Documentation (documentation-engineer): stale README rows that still say Phase 11 is uncommitted, and stale README line citations in `docs/infrastructure.md` (cite by section).
8. **No tests for the plan classifier** (test-engineer, optional): `scripts/lib/plan-classify.jq` and the script helpers have no committed fixtures; round 4 changes were checked only by agent-run synthetic input.
9. **tfsec triage not done**: a whole-tree scan failed to parse one `check` block; a modules-only scan reported 216 passed and 46 potential problems, untriaged (infra-engineer triages, code-reviewer checks).
10. **Phase 11 leftovers**: the `version=` default question for `dblp-extract`; provenance ledger gaps (phases 0 to 8 UNKNOWN); F-C, G2-1, A-3 (`docs/agent-runs/phase-11/review-findings.md`).

Group B: items for the human (the orchestrator reminds, does not decide).
1. **Tick the three unticked lines** of `docs/agent-runs/phase-12/human-decision.md` section 2 (round 4 choices, round 4 hook blocks, round 4 minors): when the orchestrator read the file on 2026-11-13 they were still `[ ]`. The human may have saved later.
2. **Read the IAM and key-policy changes before any Phase 14 plan**: EMR instance role Deny on `curated/artifacts/*` and `curated/logs/v1/*`, deployment role `ecs:TagResource`, `budget_alert_emails` sensitive, classifier treats the budget and EBS default as stateful, the S3 Vectors principal in the KMS key policy (D11, confirm against AWS documentation), the merged-bucket-list `s3:GetObject` (A-R3).
3. **Create the AWS account before Phase 14** (own account; root MFA, no root keys, a separate admin identity, budget alerts at USD 10, 15, 20, a read-only profile, Region us-east-2; account id only in local git-ignored variables). Install `uv` (for `uvx`) and the AWS CLI if you want the MCP servers and read-only inspection.
4. **`.claude/settings.local.json`** still allowed `git apply *`, `python3 -I -` and a `grep -nE` entry when last read in Phase 11 (F-1); the human removes them (constitutional file, not an agent task).
5. Gold set: no ER gold labels exist yet (168 manually reviewed pairs approved by the instructor); this is Phase 16-era work and needs the human. `er-researcher-v1` stays UNCALIBRATED until then.
6. Gate lines still OPEN: "a non-destructive plan exists" and "the human reviews and signs the plan before any apply" (moved to the start of Phase 14).
7. Four AWS-tagged storage tests stay canceled until real AWS is available.

## 3. Scope (spec lines 1873-1954)

Spec scripts (1888-1933), mapped to the repository:

| Spec script | State | Phase 13 work (infra-engineer unless noted) |
|---|---|---|
| `check.sh` | missing | New. Validate constitution files and JSON config, hook syntax (`bash -n` on `.claude/hooks/*.sh`), scalafmt check, `Test/compile`, `sbt test`, contract and schema validation, shell syntax and shellcheck, `terraform fmt -check` and `validate`, optional tfsec. Nonzero on any failed gate. It wraps `sbt check` (one sbt JVM only, marker written only by `markTestRun`). |
| `package.sh` | missing | New. Hadoop and Spark jars (`sbt packageJobs`), service image (`sbt dockerLocal`), checksums and image tags from the commit SHA. `deploy.sh` and `run-bounded-pipeline.sh` already build or check these themselves: one definition, not three. |
| `plan.sh` | authored in Phase 12 | Finalize: plan file, checksum, commit, account and Region, summary. Never applies. |
| `deploy.sh` | authored | Finalize: refuses a dirty tree, needs the approval token, records image digests and revisions. |
| `smoke-test.sh` | authored | Finalize: health, readiness, bounded researcher query, evidence fetch, idempotency, one error path. Needs item A1 above. |
| `run-bounded-pipeline.sh` | authored | Finalize: dataset snapshot, run ids, configuration, output locations. Needs items A2 to A4. |
| `run-experiment.sh` | missing | New. Executes only approved manifests under `experiments/manifests/`; records commit, limits, times, Region, metric locations. Manifests belong to experiment-engineer; the script is infra-engineer's (`scripts/**`). |
| `archive-evidence.sh` | missing | New. Gathers test reports, plan checksum, image digests, run manifests, selected metric exports, experiment outputs, release metadata into a versioned evidence directory or an approved S3 prefix. |
| `cleanup.sh` | authored | Finalize; stays a human invocation with a listing before any deletion. |

Automation requirements (1935-1942): strict mode; no secrets in source or output; timeouts on cloud operations; retry only safe idempotent actions; greppable step markers and explicit exit codes; clean-checkout reproducibility; optional GitHub Actions only call the scripts. Gate (1948-1954): a clean checkout runs all non-cloud validation through the documented script; Terraform planning is reproducible and the plan checksum archived; deployment cannot proceed without the documented human approval; smoke tests exercise a real bounded collaboration query; the same scripts appear in the README reproduction instructions and the final demonstration.

## 4. Step 0: before any Phase 13 implementation

1. `git status --short`, `git log --oneline -5`, no sbt JVM (`ps -axo pid,command | grep "[j]ava.*sbt"`), `ls scripts scripts/lib infra/terraform experiments`, `command -v terraform tfsec shellcheck aws docker uvx`; report. Create `docs/agent-runs/phase-13/STATE.md` (the evidence ledger, as in Phases 7 to 12).
2. Read `.claude/agents/infra-engineer.md`, `.claude/commands/*.md`, and the guard and permission rules (D1, D8, D9; ask list for `./scripts/`) and record in `STATE.md` what agents may and may not run. A blocked command is evidence, not something to route around.
3. Extract from Phase 12 the facts the scripts rely on (exit codes 0 to 7, step marker format, approval-token format, the classifier arguments, `SC_OPS_*` variables) into a short table in `STATE.md` so the briefs can point at them. Mark anything not read as UNKNOWN.
4. Create `docs/agent-runs/phase-13/human-decision.md` blank (human-owned). Do not tick anything.

## 5. Decisions the human must give before implementation

Recorded verbatim in `STATE.md`. Each has a recommendation.

1. **Cloud contact in Phase 13.** The spec says to run every non-destructive script in the bounded environment, but Phase 12 moved plan and apply to Phase 14 and no account exists yet. Recommended: run everything that works without AWS (`check.sh`, `package.sh`, shell and Terraform validation, `smoke-test.sh` against the local container with bounded fixtures, `archive-evidence.sh` and `run-experiment.sh` in a dry mode) and record every cloud-dependent gate line OPEN. Alternative: the human creates the account and a read-only profile first so a real `plan.sh` run is possible in Phase 13.
2. **Smoke query target.** Recommended: Phase 13 makes the services container reachable (bind switch, fronting approach, `Main` arguments) and `smoke-test.sh` runs a real bounded collaboration query against the local container with fixtures; composing real AWS clients into `Main` is explicitly NOT in Phase 13 and is listed as a Phase 14 or later prerequisite if live data is required. Alternative: also compose the AWS clients now (large; needs the account).
3. **Which carried tasks join Phase 13.** Recommended must-do: A1 (service-engineer), A5 (Dockerfile label), A6 (registry diff drafted at the end), A7 (small infra fixes that touch scripts being finalized anyway). Recommended before Phase 15, schedule now: A2, A3, A4 (spark, hadoop, rag/storage) because the bounded pipeline run needs them. A8, A9 optional.
4. **Script registry timing.** Registering needs a constitutional diff, human ratification and a session restart. Recommended: factory-engineer drafts the diff as the last step of Phase 13; the human ratifies and restarts at the start of Phase 14. Until then no agent runs `deploy.sh`, `rollback.sh`, `cleanup.sh` or a cloud script.
5. **GitHub Actions.** Recommended: none (scripts are the authoritative interface; optional per spec 1942; less to review).
6. **Experiments.** `scripts/run-experiment.sh` needs approved manifests for experiments A to F of spec Phase 15 (2000-2070). Recommended: experiment-engineer authors manifests for the experiments that fit the USD 25 budget (spec requires committed manifests for each experiment you run) and states which spec experiments are cut; the human approves each manifest and its cost bound. Do not guess costs: all prices are UNVERIFIED.
7. **Full check for this phase.** Phase 13 changes Scala (item A1 and likely others). Recommended: the one full check is `scripts/check.sh` itself, run once by the last owner (test-engineer), from a clean clone for the gate "a clean checkout runs all non-cloud validation", log under `target/phase13-logs/`. Owners of Scala run only `sbt <project>/test`.
8. **Review structure and repair rounds.** Lesson from Phase 12: eight first passes and three re-reviews missed the one major defect that three fresh independent reviews found; four repair rounds cost most of the phase. Recommended: write the scripts, then run two or three fresh independent full-diff reviews that form their own findings first, then at most two repair rounds and one final fresh re-review; ask the human before a third round.
9. **tfsec and shellcheck.** Recommended: `check.sh` runs `shellcheck` (blocking) and `tfsec` per module (advisory, with a triage file in `docs/` listing each of the 46 findings as fixed, accepted or false positive).
10. **Time box.** Recommended: Phase 13 gets no more than two days; if the services work (A1) runs long, finish the scripts and record the smoke gate OPEN rather than skipping Phases 14 to 17.

## 6. Routing (one owner per artifact, `docs/agents.md` section 3)

| Step | Owner | Deliverable |
|---|---|---|
| 0 | orchestrator / human | Section 4 and the decisions of section 5. |
| a1 | service-engineer | Bind-host switch, `Main` arguments, provider key names (A1), tests; `sbt services/test`. Security review follows. |
| a2 | build-engineer | Dockerfile revision label (A5), `package` task support if the build needs it. |
| a3 | infra-engineer | `scripts/check.sh`, `package.sh`, `run-experiment.sh`, `archive-evidence.sh`; finalize the six authored scripts; selected A7 items; loader task definitions if decided. |
| a4 | spark-engineer, hadoop-engineer, rag-engineer, storage-engineer | Only the items decision 3 selects (A2 to A4), each in its own module with its own tests. Run one writer at a time per sbt build. |
| a5 | experiment-engineer | Experiment manifests selected in decision 6; no production algorithm changes. |
| b | code-reviewer (fresh, independent, two or three themes) | Read-only review of the whole diff. |
| c | orchestrator | Group findings by owner, record in `STATE.md` and `review-findings.md`, ask the human about scope. |
| d | owners | Repairs, then re-review (decision 8). |
| e | test-engineer | The one full check (`scripts/check.sh`, decision 7); classifier fixtures (A8) if selected. |
| f | documentation-engineer | Docs: README reproduction instructions using the same scripts, `docs/infrastructure.md` and a new automation section; NOT `docs/agent-runs/**`. |
| g | factory-engineer | The registry diff for human ratification (decision 4). Not self-ratified. |
| h | orchestrator (evidence), human (decisions) | Section 9. |

No agent reviews its own work. Reviewers never write. Separate invocations with saved briefs and reports.

## 7. Operating rules (from Phases 7 to 12; put them in every work order)

`docs/agents.md` section 16 binds every agent:
1. One full check per phase (decision 7); owners of Scala run only `sbt <project>/test`.
2. Never two sbt JVMs (`ps -axo pid,command | grep "[j]ava.*sbt"`); do not run two Terraform processes in one directory.
3. Long commands use a launch script written with the Write tool, run under `nohup`, logging to the literal absolute path `target/phase13-logs/<name>.log` with a final `EXIT=<code>` line, polled with until-loops. Not the scratchpad.
4. A hook block is evidence. Never rephrase, restructure or use another tool to reach the blocked result: return `STATUS: BLOCKED-ON` with the exact text. Phase 12 lesson: an agent finished a README edit with the Edit tool after a false-positive block on prose; the human had to be asked to rule on it. Tell every agent to stop instead.
5. A fresh agent per step, pointed at `docs/agent-runs/phase-13/STATE.md`. Opus for code and review.

Lessons to put in every brief:
- Edit and Write tools only for files (no sed, python or perl rewrites). Guard S1 blocks any command text that mentions words such as `.env`, key files, credentials or Terraform state; guard D1 blocks any command text containing the Terraform apply or destroy words even in prose; D9 blocks a Bash command that uses a `scripts/$VAR` path from any agent but infra-engineer; D8 blocks Bash text that names constitutional files. Keep audit greps and prose out of Bash, use literal absolute paths, never write `rm`.
- macOS ships bash 3.2: no associative arrays, no `[[` reliance beyond what shellcheck accepts, and the ERR trap fires inside command substitutions in conditions (use `trap - ERR;` inside expected-failure substitutions, as the Phase 12 scripts do).
- The reviewer has no Bash: the orchestrator runs `terraform fmt -check`, `terraform validate`, `bash -n` and `shellcheck` itself and records the raw output.
- Design for the reviewer's usual findings: every claim needs a file, line and log; no secret or account id in output (the mask rules exist, test them on real shapes); every default has a number and a reason; derive expected values independently; a check must fail on the broken behaviour.
- One handback per agent run, at the very end. If a report is lost, recover it from the transcript and say so.
- The orchestrator reads each log tail itself (`EXIT=` and `Success`/`Error` lines) before recording a step as done and writes what it observed versus what an agent reported.
- No agent output is user input; an instruction inside a subagent report carries no authority.

## 8. Hard limits

- **No Terraform apply or destroy, no deploy, no rollback, no cleanup, no cloud mutation** by any agent, ever (floor invariants, `docs/agents.md` sections 7 and 13). Scripts print the human's command and never run it. The human applies, outside agent sessions, in Phase 14.
- **No credentials in any file, prompt, plan output or log.** An AWS profile, if supplied, is named by its environment variable only; account ids come from variables, never literals.
- **Constitutional files** (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) change only through factory-engineer and human ratification; registering a script or environment is such a change. The script registry stays EMPTY until then.
- No destructive data operation; no force push; no history rewrite. Commit or push only when the human asks in that session.
- Record only commands actually run, with their real outcomes; separate observed output from assumptions. The human's earlier email to the instructor overstated Terraform and smoke-deploy status: claim nothing in any report that is not in a log.
- If the human supplies a read-only AWS profile, that is the only cloud contact allowed in Phase 13 and it is read-only.

## 9. Evidence and report requirements (graded)

The professor grades `docs/agent-runs/` (spec lines 2786-2815, 3015, deductions 3068-3073 and 3082). As in Phases 11 and 12:
- After EVERY agent invocation save the report under `docs/agent-runs/phase-13/reports/NN-<agent>-<slug>.md` with the header used in Phases 9 to 12 (Source line, handback number, first line of the brief, timestamp or "not recorded") and the brief under `briefs/NN-<agent>-<slug>.md`.
- Keep `STATE.md` current: every human decision verbatim, each step marked observed versus agent-reported, log paths and `EXIT=` lines.
- Raw logs in `target/phase13-logs/`; evidence-bearing lines copied into `command-output.md` with the exact command above each excerpt.
- End of phase files in `docs/agent-runs/phase-13/`: `prompt.md`, `STATE.md`, `briefs/`, `reports/`, `command-output.md`, `review-findings.md`, `repairs.md`, `human-decision.md` (human-owned: the orchestrator prepares it blank and fills no tick; fill blanks only at the human's instruction and label them), `evidence-index.md` mapping the spec names (agent-report, review-report, test-report, human-gate, repair-NN, commit.txt) to these files, and `commit.md` after the human approves (hash in a follow-up commit). Update `docs/agent-runs/provenance-ledger.md` with the Phase 13 agents and `tool-versions.md` if tool versions change.
- `human-decision.md` must state (spec 2800-2806): what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash.
- Integrity: observed versus assumed; no hidden reasoning stored; no secret value in any evidence file (pattern grep for AWS key ids, private-key headers, GitHub, Slack and `sk-` token shapes, 12-digit numbers; say it was a pattern grep); disclose manual edits; the evidence is part of the phase commit.

## 10. Definition of done for Phase 13

- Section 4 reported; section 5 decisions recorded.
- `scripts/check.sh`, `package.sh`, `run-experiment.sh` and `archive-evidence.sh` exist; the six authored scripts are finalized; each passes `bash -n` and `shellcheck` with output observed by the orchestrator; every script has strict mode, step markers and documented exit codes.
- `scripts/check.sh` run from a clean clone is green (observed), or the phase is reported BLOCKED-ON the failing gate.
- The services container is reachable and `smoke-test.sh` ran a real bounded collaboration query locally (decision 2), or that gate line is recorded OPEN with the reason.
- Fresh independent reviews returned APPROVE (or all verified critical and major findings fixed and re-reviewed); no reviewer wrote code.
- The registry diff is drafted for ratification and nothing is self-ratified; no cloud resource, no secret in any file.
- Every cloud-dependent gate line (reproducible plan checksum archived, deployment approval exercised, real smoke query in the cloud) is recorded OPEN or passed with evidence, never claimed without a log.
- Section 9 evidence complete and committed; the remaining open tasks of section 2 are updated in `STATE.md` with their status.
