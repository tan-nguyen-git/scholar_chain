# Phase 11 work order

Phase: 11 (adversarial testing and full repository review; spec lines 1660-1746). There is no S-number for the whole phase in `docs/agents.md` section 6; the work falls under S12 (test-engineer: adversarial and cross-module tests) and S13 (code-reviewer: read-only review), with the owning agents repairing findings, and documentation-engineer plus the orchestrator on the evidence package.
Work order file: this file
Prepared by the orchestrator: 2026-11-11, at the end of the Phase 10 session, at the human's request ("prepare prompt for phase 11, make sure it writes the report and evidence, pay close attention to the docs agent-runs because the professor grades it"). It is a DRAFT until the human ratifies it in the Phase 11 session.
Spec work order: `../scholar_chain_spec.md` lines 1660-1746. Spec evidence rules the professor grades: lines 759-838 (how to execute the agentic build, report fields, agent submission and reproducibility, the README catalog and the `Reproducing the agentic workflow` subsection), lines 2786-2815 (agent-generated deliverable evidence), lines 3005-3023 (submission contents), and the deduction list at lines 3046-3086 (read it: several deductions are about evidence, see section 9 of this file). Not re-read when this file was written beyond those line ranges.

## 0. How to start the Phase 11 session

Start a fresh orchestrator session (rule 9, `docs/agents.md` section 2) and paste:

```text
Read ../scholar_chain_spec.md, docs/agent-runs/phase-10/STATE.md, docs/agent-runs/phase-10/commit.md, docs/services.md, docs/runtime-agents.md and docs/agent-runs/phase-11/prompt.md, then run Phase 11 following that prompt. Start with section 4 (step 0), and ask me the section 5 decisions before any implementation. Capture the evidence described in section 9 as you go, not at the end.
```

The project is due **2026-11-24 to 2026-11-25 23:00 CST** (spec line 3006; the orchestrator memory note says about 2026-11-24). Phase 11 should take at most about two days; Phase 12 (Terraform, infra-engineer, `infra/terraform/**`) shares no files with Phase 11 tests and can run in a second session at the same time if the human wants. Phases 13 to 17 follow.

## 1. State at the end of Phase 10 (observed by the orchestrator, 2026-11-11)

- `main` is at `f55d39d` (phase-10: record commit hash); the Phase 10 implementation commit is `52eaa35`. Everything through `f55d39d` is pushed to `origin/main`. The working tree was clean.
- The last green `sbt check`: `target/phase10-logs/check.log`, `EXIT=0`, 1418 s, 2026-11-11 18:38. Nine `Tests:` summaries, 0 failed: 1228, 150, 104, 67, 324 (4 canceled, AWS-tagged), 249, 79, 653, 43 (2897 in all; project mapping from the `build.sbt` run order). Marker `.claude/.last-test-run` dated 18:38.
- Modules that exist: core, hadoop, entity-resolution, spark, storage, rag, services (`modules/*`), `datasets/validation`, `tests/` (crossModuleTests: adversarial, contracts, end-to-end, integration, resources, datasets). `docs/` holds `agents.md`, `embeddings.md`, `entity-resolution.md`, `hadoop-jobs.md`, `runtime-agents.md`, `services.md`, `spark-jobs.md`, `storage.md` and `agent-runs/`. **There is no root `README.md`** (observed with `ls`, 2026-11-11). No `infra/terraform`, no `scripts/`, no approved script or environment (registry EMPTY, `docs/agents.md` section 8).
- Existing adversarial tests (observed by listing `tests/adversarial`): XML, Unicode, duplicate, identity, team, missing-field, Spark input, storage load, ER (identity, blocking, adjudication, label leakage), embedding, claim verification, rendering, prompt injection, semantic pointer, abstention, Spark oracle, and Phase 10 service HTTP and socket specs. Contract tests are in `tests/contracts`. Whether each of the spec's 21 required categories (section 3 below) is covered, and by which test, is NOT yet known: step 0 produces that matrix.
- Open items carried from Phase 10 (all in `docs/services.md` section 17 and `phase-10/human-decision.md`): Pekko HTTP 1.3.0 parser gaps, vulnerability review incomplete, review #2 MEDIUM-1/2 and LOW-1 to LOW-8, review #1 L4/L6, stale comment in `ServiceSettings.scala` lines 89-92, unused `ApiErrorCode.InvalidHeader`, nothing run against real AWS.

## 2. Carried conditions that bind every Phase 11 number and claim

- `er-researcher-v1` is untuned and unvalidated; identity confidence is UNCALIBRATED.
- The local rule model and hash embedder show no real-model or semantic quality; every runtime test runs on fakes and local in-memory clients. No Neptune, DynamoDB, S3 or S3 Vectors call was ever made. The four AWS-tagged storage tests stay canceled unless the human approves a bounded AWS profile (decision 3 below).
- Reviews so far were by reading; reviewers ran nothing.
- A hook block is evidence (section 7). Nothing in Phase 11 may weaken a floor invariant (`docs/agents.md` section 13).

## 3. Scope (spec lines 1660-1746)

### 3.1 Adversarial tests (test-engineer, `tests/**`, no production edits)

The spec's required categories. Step 0 must map each to existing tests (file and test name) or mark it a gap; only gaps get new tests, and new tests must add something the existing ones do not:

1. Malformed and truncated DBLP XML.
2. Unicode normalization and confusable characters.
3. Duplicate and conflicting DOI records.
4. Common author names and reordered author lists.
5. Very large blocking groups.
6. Coauthor edges with unresolved or conflicting researcher endpoints.
7. Empty and disconnected graphs.
8. Distinct-degree, component, shortest-path, bridge and k-core known-graph cases.
9. Large-team pair expansion and common-name researcher-resolution cases.
10. Missing topic, institution, abstract or researcher-profile metadata.
11. Duplicate vector keys and stale model versions.
12. Prompt injection in title, abstract and full-text chunks.
13. LLM malformed JSON and fabricated identifiers.
14. Unsupported answer claims.
15. Neptune timeout.
16. DynamoDB conditional-write conflict.
17. S3 Vectors throttling or transient failure.
18. Replayed workflow and idempotency.
19. API authentication, authorization, malformed bodies and timeouts.
20. Logging redaction (needs a test that captures the logs of the services and storage code paths and asserts no token, key, bucket-internal text or request body appears).
21. Configuration omissions (missing or malformed required configuration keys fail closed with a safe message).

Rules from the spec: run all tests that do not require live AWS; run bounded AWS integration tests only under an approved profile; **leave any production defect exposed by a failing test failing and report it to the owner**; report exact test counts, failures, coverage by requirement and residual risks. Also required by the rubric: at least 25 meaningful tests (the repo has thousands, but the coverage matrix must show them by category), and a test inventory by type (`../scholar_chain_spec.md` from line 3088).

### 3.2 Adversarial read-only review (code-reviewer, nothing written)

Review the complete repository and the full current diff, in this order, verifying every candidate finding against the actual files: (1) correctness and data loss; (2) contract and schema drift; (3) artifact ownership violations; (4) security, secrets, IAM assumptions and injection risks; (5) Hadoop and Spark distribution mistakes; (6) entity-resolution over-merging and unreported uncertainty; (7) storage idempotency and provenance; (8) RAG grounding and unsupported claims; (9) API behaviour and failure handling; (10) tests that would pass even if the behaviour were broken; (11) documentation claims not supported by implementation; (12) cost and cleanup risks. Each finding: severity, file and line, concrete failure input, expected impact, owning agent. Verdict `APPROVE` or `REQUEST_CHANGES`. The reviewer edits nothing. Because the repository is large, run the review in focused passes (one code-reviewer invocation per pass, each with its own report), not one giant call; passes suggested: A hadoop+datasets+ER, B spark+storage+embeddings, C rag+runtime agents, D services+core+API, E tests (item 10), F ownership, secrets and documentation claims (items 3, 4, 11, 12). Each pass is a separate report file.

### 3.3 Repair loop (spec lines 1729-1738)

1. Orchestrator groups verified findings by owner. 2. Each owner receives only its findings plus necessary context. 3. The owner fixes its artifacts and runs its project test. 4. test-engineer reruns the relevant adversarial tests. 5. code-reviewer rereads the diff. 6. Repeat until APPROVE or human escalation. Under `docs/agents.md` 16.1: one full `sbt check` per phase, at the end, by the last owner; if it fails, one fix, one review, one more check; a second failure stops and asks the human. Every repair is recorded as a `repair-NN` file (section 9).

### 3.4 Gate (spec lines 1740-1746)

No critical or major verified finding remains; every production behaviour has a relevant test; all tests pass under their declared profiles; no reviewer wrote production code; repair records identify owners and rerun evidence. Plus CLAUDE.md: `sbt check` passes on the final tree, behaviour changes have feature tests, reports use the required contract, reviewer verdicts are recorded.

## 4. Step 0: before any Phase 11 implementation

1. `git status --short`, `git log --oneline -5`, `git fetch` is NOT needed; confirm no sbt JVM runs (`ps -axo pid,command | grep "[j]ava.*sbt"`), the marker `.claude/.last-test-run` is newer than every source file, and report the results. Create `docs/agent-runs/phase-11/STATE.md` (the orchestrator's evidence ledger, as in Phases 7 to 10).
2. **Evidence audit of `docs/agent-runs/phase-00` to `phase-10`** (this is a required deliverable of this phase, section 9.3): list, per phase, which of the required evidence files exist and which are missing, observed with `ls` (the orchestrator already saw, 2026-11-11: phases 0-3, 5, 6 have `command-output.md`, `review-findings.md`, `repairs.md` (5 has no repairs.md; 4 has no `reports/`); phases 7-10 have `STATE.md` + `reports/` but no `review-findings.md`/`repairs.md`/`command-output.md` in 8-10; the spec itself names `prompt.md`, `agent-report.md`, `review-report.md`, `test-report.md`, `human-gate.md`, `repair-NN.md`, `commit.txt`). Report the gap list to the human with a proposed mapping BEFORE editing any evidence file (decision 1).
3. **Coverage matrix** (read-only, test-engineer or Explore): for each of the 21 categories in 3.1, the existing tests (file, test name) and the gaps. Write it to the Phase 11 evidence (section 9) and report it to the human before new tests are written.
4. **Tool and client version record** (spec line 816): collect the values that can be observed (`claude --version`, `java -version`, `sbt --version` through the existing sbt launcher without starting a second JVM, Scala/JVM from the ledger, Docker and AWS CLI if present, `terraform version` if present) and report which are not installed. Do not guess a version. Decision 2 says where it lives.
5. Optional constitutional diff (factory-engineer): the deferred guard follow-up (F1-F4, `>&word`). Needs its own review, human ratification, a commit and a session restart. Decision 8 asks again; recommended: defer.

## 5. Decisions the human must give before implementation

The orchestrator asks these first and records the answers verbatim in `STATE.md`, as in Phases 7 to 10. Each has a recommendation.

1. **Evidence layout normalisation.** `docs/agent-runs/README.md` (the in-repo contract, section "Directory layout for one phase") names `work-order.md`, `reports/`, `command-output.md`, `review-findings.md`, `repairs.md`, `human-decision.md`, `commit.md`; the spec (lines 2788-2798) names `prompt.md`, `agent-report.md`, `review-report.md`, `test-report.md`, `human-gate.md`, `repair-01.md`, `commit.txt`; the phases actually use `prompt.md` and `human-decision.md` and `commit.md`. Options: **(a)** add, per phase 0-10 and for Phase 11, a small index file `evidence-index.md` that maps each spec-required file name to the real file(s) in the directory (no file renamed, nothing human-owned edited), plus a `README.md` update for the mapping; **(b)** rename/copy files to the spec names in every phase (churn, touches human-owned decision files); **(c)** leave as is and explain in the README. Recommended: (a). Index files are orchestrator-assembled evidence under `docs/agent-runs/**` (human-owned directory; the spec lets the orchestrator assemble final reports there); `docs/agent-runs/README.md` is a documentation-engineer file after the Phase 2 diff, but `docs/agents.md` section 3 still lists factory-engineer as its Phase 1 seed owner, so the human decides who edits it: factory-engineer (constitutional diff, session restart) or documentation-engineer.
2. **Where the version record lives** (spec line 816, deliverable D02): recommended `docs/agent-runs/tool-versions.md` (orchestrator-assembled from observed commands) linked from the README in Phase 17; alternative `docs/tool-versions.md` (documentation-engineer). The record states only observed values and marks the rest `NOT INSTALLED` or `UNKNOWN`.
3. **Bounded AWS integration tests** (spec line 1700): "only under the approved profile". There is no approved profile and no approved environment. Recommended: none in Phase 11 (local only); the four AWS-tagged tests stay canceled and are reported as not exercised. If the human wants them, the human enables a read-only/bounded profile in writing first.
4. **Provenance classification** (spec lines 2808-2813): the final report must say, per artifact, which were agent-generated and accepted unchanged, agent-generated and repaired by another agent, agent-generated and manually edited, or human-authored. Recommended: start a `provenance-ledger.md` in Phase 11 (orchestrator-assembled), one line per phase and agent, from the phase records plus `git log`; the human adds manual edits and human-authored items. Phase 11 builds the ledger for Phases 0 to 11; later phases append.
5. **Review pass structure**: recommended the six focused passes in 3.2. Alternative: one pass per module group fewer. A pass is a separate report either way.
6. **How many repair rounds** before escalation: recommended two rounds, then ask the human (the spec says repeat until APPROVE or human escalation); one full `sbt check` at the end under 16.1.
7. **Scope cuts to protect the deadline**: findings that are LOW, or deployment-only (before-deploy items already recorded as limits), are recorded not fixed. Recommended: fix every verified critical or major finding; fix medium findings only when they affect correctness, security or the graded rubric (evidence, identity, claims, secrets); record the rest as limits in the Phase 11 review record and `docs/`.
8. **Guard follow-up diff** (step 0 item 5): recommended defer.
9. **Parallel Phase 12** (Terraform, infra-engineer): recommended yes if the human has a second session free; no shared files.

## 6. Routing (one owner per artifact, `docs/agents.md` section 3)

| Step | Owner | Deliverable |
|---|---|---|
| 0 | orchestrator / human | Section 4, including the evidence audit and the coverage matrix. |
| a | test-engineer | New adversarial tests for the gaps only (`tests/**`), one gap group at a time; `sbt crossModuleTests/test` (about 10 minutes per run, run sparingly with `testOnly` while developing); a test report listing exact counts, failing tests (production defects stay failing, with owner and evidence) and coverage by requirement. |
| b | code-reviewer (passes A-F) | Read-only review reports, one per pass, each with verdict APPROVE or REQUEST_CHANGES and verified findings (severity, file:line, failing input, impact, owner). |
| c | orchestrator | Group verified findings by owner, record them in `STATE.md` and the review record, ask the human about escalation. |
| d | owning agents (domain-, hadoop-, entity-resolution-, spark-, storage-, rag-, service-engineer; build-engineer; dependency-updater) | Repairs of their own artifacts only; each runs only `sbt <project>/test`; each report lists the findings fixed, the tests that prove it (written by test-engineer, not by the owner reviewing itself), and what was not done. |
| e | test-engineer | Rerun of the relevant adversarial tests; update tests only where the decided behaviour changed. |
| f | code-reviewer (fresh) | Re-read of the complete diff; verdict. Repeat d-f until APPROVE or escalation (decision 6). |
| g | documentation-engineer | Docs only: `docs/**` claims corrected where the review found unsupported claims (review item 11); the Phase 11 test and coverage report (`docs/` file); NOT `docs/agent-runs/**`. |
| h | orchestrator (evidence), human (decisions) | Section 9: the Phase 11 evidence package, the cross-phase evidence index/ledger files agreed in decisions 1, 2 and 4. |
| i | test-engineer (last owner) | The ONE full `sbt check` (section 7), after all reviews and after formatting is confirmed. |

No agent reviews its own work. Reviewers never write; test-engineer never edits production code; owners never write the tests that prove their own repairs (a different agent does).

## 7. Operating rules (from Phases 7 to 10; put them in every work order)

`docs/agents.md` section 16 binds every agent. In short:
1. **One full `sbt check` per phase**, by the last owner. Owners run only `sbt <project>/test`. If the full check fails: the owner fixes it, code-reviewer reviews the fix, one more full run; if that also fails, stop and ask the human.
2. **Never two sbt JVMs.** Check with `ps -axo pid,command | grep "[j]ava.*sbt"`. A java process whose parent is the sbt JVM is a forked test JVM.
3. **Long sbt runs** use a launch script written with the Write tool, run under `nohup`, logging to the literal absolute path `target/phase11-logs/<name>.log` with a final `EXIT=<code>` line, then polled with until-loops (a foreground `sleep` is refused). Do not log to the scratchpad. The cross-module suite takes about 10 minutes, the full check about 24 minutes.
4. **A hook block is evidence.** Never rephrase, restructure or use another tool to reach the blocked result; report it verbatim and stop on that path.
5. **Stop-hook loop.** While a subagent holds sbt, do not start a competing sbt and do not repeat status messages every turn; wait for the report.
6. **SubagentStop stays strict** (16.6): an owner that changes Scala and runs only its project test records the expected stale-marker block.
7. Use a fresh agent per step, pointed at `docs/agent-runs/phase-11/STATE.md`, which the orchestrator maintains. Use Opus for code and review.

**Lessons from Phases 8 to 10 to put in every brief:**
- **Format before the check.** Every owner who writes Scala runs `sbt <project>/scalafmtCheck` and `<project>/Test/scalafmtCheck`, formats files with `<project>/scalafmtOnly <absolute path>` (never the root-scoped task), and shows no "isn't formatted properly" line. The `tests/` project: `crossModuleTests/scalafmtCheck` and `crossModuleTests/Test/scalafmtCheck`.
- **Edit with the Edit/Write tools only.** No `sed`, python or perl rewrites of source (they skip the formatter hook). Guard S1 blocks commands whose text mentions words like `.env`, `.key`, `credentials`; keep audit greps free of those words (say "token"). Never write `rm` in any command, even `rm -f /dev/null`; do not delete files (move aside or ask).
- **No `$VAR` write targets**; literal absolute paths only; no optional backup steps in a brief.
- **Review before the single full check, and do not edit any source after it passes.** A source edit, even a two-line assertion, makes `.claude/.last-test-run` stale and costs a second full check of about 24 minutes. Documentation under `docs/**` and `docs/agent-runs/**` is not source and may be written after the green check.
- **One handback per agent run.** The harness accepts exactly one `SubagentHandback` per run. In Phase 10 a test-engineer spent its single report on step f, and its step f2 and socket-rerun reports could not be delivered (recovered from the transcript). Tell every agent in the brief: send the ONE structured final report at the very end, after all reruns and format checks; if the orchestrator resumes you with a follow-up, your next final message is again your single report, so do all work first and report once. If a report is lost, the orchestrator recovers it from the transcript and says so in the evidence.
- **Design for the reviewer's usual findings.** Shown or returned text must come from verified data, never cut mid-sentence or mid-id; every error body and log line must be free of secrets and internals; every number or path in a response needs its evidence ids; derive expected values in tests independently of the production code (finding L4); a test must fail on the broken behaviour (ask the test-engineer to show, or to reason explicitly and say so, why each new test would fail on the pre-fix code).
- **Order matters across modules.** A core signature change breaks storage, rag, services and tests until each owner updates its call sites; sequence core, storage, rag, services, tests and run one sbt at a time.
- The orchestrator reads each log tail itself (`Tests:` and `EXIT=` lines) before recording a step as done, and writes the result in `STATE.md`, saying what it observed and what an agent reported. It does not tick `human-decision.md`, does not flip statuses in files the human owns without permission, and never writes "tests passed" for a command it did not see pass.

## 8. Hard limits

- **No cloud.** No AWS resource, no deploy, no paid model call, no real credentials in any session (unless the human approves a bounded profile in writing, decision 3). A server started in a test binds to localhost only and is stopped by the test.
- **Constitutional files** (`CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json`) change only through factory-engineer and human ratification. `docs/agent-runs/README.md` changes only as decided in decision 1.
- **No destructive data operation; no force push; no history rewrite.** Commit or push only when the human asks in that session.
- **No secret value** in any file, log, report, prompt, response body or header. Environment-variable names only.
- Request text, headers, path segments and query strings are untrusted data (as in Phase 10).
- A reviewer never writes production code, a test never changes production code, and an owner never reviews or tests its own repair.
- Record only commands actually run, with their real outcomes. Separate observed output from assumptions. Report failures. An agent report that claims a command or test that was not run is a graded deduction (spec line 3073): the orchestrator spot-checks each report's central claim against the log before recording it.

## 9. Evidence and report requirements (graded: read this before starting)

The professor grades `docs/agent-runs/` (spec lines 2786-2815, 3015, rubric row "Agentic factory and agent reproducibility", 3.0 points; deductions at lines 3068-3073 and 3082). Phase 11 must leave the evidence below, written as the work happens, not reconstructed at the end.

### 9.1 Per-step capture (orchestrator, during the phase)

- After EVERY agent invocation: save the agent's final report verbatim under `docs/agent-runs/phase-11/reports/NN-<agent>-<slug>.md` with the header used in Phases 9-10 (Source line saying it is verbatim model output assembled by the orchestrator, handback number, work-order first line, UTC timestamp). Extract from the subagent transcript if the report did not reach the conversation, and say so in the header. Do this immediately after each agent returns (not in a batch at the end).
- Save the exact work order given to each agent (the brief) too: `docs/agent-runs/phase-11/briefs/NN-<agent>-<slug>.md`, so a grader can replay a step (spec line 829). (New in Phase 11; Phases 8 to 10 saved reports but not the briefs.)
- Keep `STATE.md` current: every human decision verbatim (option label as chosen), every step with "observed by the orchestrator" versus "agent-reported", log paths, test counts, EXIT lines.
- Keep the raw logs under `target/phase11-logs/` and copy the evidence-bearing parts (command line, `Tests:` lines, `EXIT=`) into `command-output.md` with the exact command above each excerpt, verbatim (the in-repo contract, `docs/agent-runs/README.md`). `target/` is git-ignored, so the excerpt in `command-output.md` is the durable evidence.

### 9.2 Phase 11 files (end of phase, before the commit)

In `docs/agent-runs/phase-11/`: `prompt.md` (this file, with the human's ratification noted), `STATE.md`, `reports/` (all agent reports, verbatim), `briefs/`, `command-output.md`, `review-findings.md` (every verified finding with severity, file:line, failing input, impact, owner, status fixed / recorded as limit / escalated, and the rerun evidence), `repairs.md` (one section per repair: finding, owner, change, tests that prove it and who wrote them, rerun result), `human-decision.md` (human-owned; the orchestrator prepares the blank form at phase start and fills text only with the human's permission, from recorded choices, as in Phases 9-10), `commit.md` (written after the human approves; includes the commit hash recorded in a follow-up commit). If decision 1 is (a): `evidence-index.md` mapping the spec's names to these files (agent-report -> `reports/`, review-report -> `review-findings.md` and the reviewer reports, test-report -> the test-engineer reports and the docs coverage report, human-gate -> `human-decision.md`, repair-NN -> `repairs.md` sections, commit.txt -> `commit.md`).

The `human-decision.md` gate must state (spec lines 2800-2806): what was reviewed; what was accepted or rejected; any manual changes; any remaining risk; the accepted commit hash. The orchestrator fills these from recorded facts and leaves every tick to the human.

### 9.3 Cross-phase package (Phases 0 to 11)

- **Evidence audit** (step 0 item 2): a table of what exists per phase, the gaps, and the agreed fix; the audit result is saved as `docs/agent-runs/evidence-audit.md` and not hidden even where it shows a gap. Fix gaps only by adding index or missing-record files that state honestly what was and was not recorded at the time; never back-date, never rewrite a human decision, never invent a report that was not produced (Phase 4 has no `reports/`; Phases 8 to 10 have no `review-findings.md`; say so and index the review reports that do exist).
- **Provenance ledger** (decision 4): `docs/agent-runs/provenance-ledger.md`, per phase and agent: agent-generated and accepted unchanged / repaired by another agent / manually edited / human-authored; built from `git log`, the phase records and the human's statements. Mark UNKNOWN where the record does not say, and ask the human for manual edits and human-authored items.
- **Tool and client version record** (decision 2).
- **Agent catalog input**: a table of every `.claude/agents/*.md` file (18 agents) with purpose, owned artifact paths, tool fence, an exact example orchestrator instruction (`Use the spark-engineer agent to ...`), the deterministic verification command, and the expected report fields (spec line 818). Phase 11 prepares the data from the agent files and `docs/agents.md`; documentation-engineer places it in the README in Phase 17. **The repository has no root `README.md`** (a spec requirement and the home of `Reproducing the agentic workflow`, lines 820-836): record this as an open gap in `STATE.md` and the audit so it is not forgotten; Phase 17 owns it.
- **Replay exercise**: write down one bounded replay a grader can run without cloud access (for example: validate the agent system, replay one small test-hardening step from a phase `prompt.md` on a branch, run `sbt check`, compare the report with the archived one). Phase 11 should itself be replayable in this way: its `prompt.md`, briefs, reports and logs are the example.

### 9.4 Integrity rules

- Reports and records separate observed output from assumptions; cite the log file and line; never present an agent claim as an observed fact.
- No hidden model reasoning is stored anywhere in the evidence.
- No secret value appears in any evidence file; scan the files you assemble (pattern grep, said to be a pattern grep).
- Manual edits by the human or the orchestrator to anything an agent produced are disclosed in the phase files (what, why, when).
- The commit of the evidence goes in the same phase commit (spec: one commit per phase; the hash is recorded in a follow-up commit, as in Phases 6 to 10).

## 10. Definition of done for Phase 11

- Coverage matrix delivered; gaps closed with tests; every production defect found is fixed by its owner or recorded with the human's decision.
- Review passes A-F returned APPROVE (or REQUEST_CHANGES with all verified critical/major findings fixed and re-reviewed); no reviewer wrote production code.
- The one full `sbt check` passes on the final tree and `EXIT=0` is observed by the orchestrator in the log.
- Section 9 evidence complete and committed; the evidence audit shows the final gap list honestly.
