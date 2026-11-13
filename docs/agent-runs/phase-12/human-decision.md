# Phase 12 human decision (human-owned form)

Prepared blank by the orchestrator on 2026-11-12. Under `docs/agents.md` section 3 this file is human-owned: the orchestrator fills no tick and no decision. The lines under "Facts the human may check" are the orchestrator's pointers to records, not conclusions.

Spec gate (lines 2800 to 2806): state what was reviewed, what was accepted or rejected, any manual changes, any remaining risk, and the accepted commit hash.

## 1. What was reviewed (human)

_Filled by the orchestrator on 2026-11-13 at the human's chat instruction ("check and modify the human decision if needed and commit and create new commit.md"). The human did not write this section._ Reviewed: the Terraform under `infra/terraform`, the six scripts under `scripts/`, the `.gitignore` change, `docs/infrastructure.md` and the root `README.md` edits, by eight first-round read-only reviews, three repair rounds with their re-reviews, a documentation pass, three fresh independent full-diff reviews, repair round 4 (infra-engineer, build-engineer, documentation-engineer) and a fresh narrow re-review of round 4 (verdict APPROVE WITH FINDINGS). One full `sbt check` passed on 2026-11-12 (EXIT=0; no Scala changed afterwards). The orchestrator itself observed only `terraform fmt -check`, `terraform validate`, `bash -n` and `shellcheck` (all EXIT 0, re-run after round 4); everything else is agent-reported or read by reviewers.

Facts the human may check (orchestrator pointers, not a verdict):
- Authoring reports 01 to 04, eight read-only review reports 05 to 12, repair reports 13, 14, 18, 20, 27, 28, 29, 30, re-review reports 15 to 17, 19, 21, 31, documentation report 22, the `sbt check` report 23, fresh review reports 24 to 26: all under [reports/](reports/), each with an orchestrator header saying it is verbatim (or, for 28 to 31, condensed) model output.
- Findings and their groups: [review-findings.md](review-findings.md). Repairs and their status: [repairs.md](repairs.md).
- What the orchestrator observed: [command-output.md](command-output.md). What is only agent-reported or only read by reviewers is labelled there and in [STATE.md](STATE.md).
- `infra/terraform/**`, `scripts/**`, `.gitignore`, `docs/infrastructure.md`, `docs/storage.md` (one line), root `README.md` edits, and the evidence files in this folder were uncommitted when this form was prepared; they are committed by the Phase 12 commit (see `commit.md`).

## 2. Accepted or rejected (human)

Tick or write each line. Status on 2026-11-13: the human ticked the eleven original lines below (21 to 31) and wrote "Approved" in section 5 (as found in the file by the orchestrator; the orchestrator ticked none of them). The human then told the orchestrator to check and modify this form and commit. The orchestrator ADDED the five lines marked "added by the orchestrator" (round 4 items that did not exist when the human ticked). It left those five UNTICKED: the human's "reuse all recommanded" covers the recommendations, but no one has ticked these lines individually. The commit is not a plan or an apply; no AWS action follows from it. The IAM and key-policy lines remain to be read by the human before the Phase 14 plan.

- [x] D1: the optional deployment role can reach the runtime role's data access and the three injected secret values indirectly (README "Accepted residuals" in `infra/terraform/README.md`)
- [x] R2-4: one shared EMR bucket list feeds the endpoint policy and the EMR instance role and includes the ECR layer bucket (accept, or ask for a separate list)
- [x] A-R3 IAM change: the EMR instance role's `s3:GetObject` on the merged AWS-owned bucket list (security review, `docs/agents.md` section 7)
- [x] D11: the S3 Vectors indexing principal statement in the KMS key policy (confirm against AWS documentation before apply, or set AES256)
- [x] Other security changes to review: states role `sqs:SendMessage`; the third secret record `services-query-token`; account-wide EBS default encryption off by default
- [x] C5-3: the EMR busy-too-long alarm has no notification target (supply an SNS topic, or accept a console-only alarm)
- [x] D7: the scripts print the apply command text and never run it (accept the reading of docs/agents.md section 14, or ask for rewording)
- [x] A-R6, A-R5, A-R7, B-N2, B-N6, R3-1, R3-2, R3-3, S6-12, S6-13: recorded limits (accept or schedule)
- [x] Extra repair round 3 was beyond the two-round limit by the human's own instruction ("Run the small fix")
- [ ] (added by the orchestrator) Extra repair round 4 was beyond the two-round limit by the human's own instruction ("Yes, targeted repair", 2026-11-13)
- [ ] (added by the orchestrator) Round 4 security and behaviour changes, to review before the Phase 14 plan: the EMR instance role Deny on `curated/artifacts/*` and `curated/logs/v1/*` (A3-1); the deployment role `ecs:TagResource` with `ecs:CreateAction` (A3-3); `budget_alert_emails` marked sensitive (A3-4); the classifier now refuses plans that delete the budget or the account-wide EBS encryption default (B-04)
- [ ] (added by the orchestrator) Round 4 choices, recommended as built: an alarm delete is a notice, not a refusal (B-04); a missing earlier release record prints `UNKNOWN`, not a refusal (B-06); no S3 checksum check of the jar (A3-1); no interface-endpoint policy (A3-6)
- [ ] (added by the orchestrator) Round 4 hook blocks (texts in reports 27 and 29): the infra-engineer made the same README edits with the Edit tool after a D1 false positive on README prose (docs/agents.md section 16 rule 4 arguably breached; recorded as an irregular event, not ruled a breach, on the orchestrator's recommendation); the documentation-engineer's D9 block (no write) was not retried; the orchestrator's own D8 and S1 blocks were not retried (the Edit tool was used for the evidence on the human's instruction)
- [ ] (added by the orchestrator) Unfixed round 4 minors recorded as limits: F3, F5, F6, F7, F8, F9, F10 of report 31
- [x] Cross-owner follow-ups not started: spark-engineer (F3, F8), hadoop-engineer (F4), rag-engineer and storage-engineer (F7, P8-06), service-engineer (bind, `Main` arguments, provider key names), loader task definitions, Dockerfile revision label (decide which become Phase 13 work)
- [x] The two gate lines that cannot be met offline stay OPEN: "a non-destructive plan exists" and "the human reviews and signs the plan before any apply" (human decision 2: moved to the start of Phase 14)

## 3. Manual changes (human)

_Orchestrator draft, 2026-11-13; the human may replace it._ The orchestrator knows of no manual edit by the human to anything an agent produced in Phase 12. The orchestrator edited its own run records and, on 2026-11-12, the Terraform, tfsec and shellcheck rows of `docs/agent-runs/tool-versions.md` and the Phase 12 section of `docs/agent-runs/provenance-ledger.md` (disclosed in the ledger). On 2026-11-13 it also edited this form (sections 1 to 4) at the human's chat instruction.

## 4. Remaining risk (human)

_Orchestrator draft, 2026-11-13; the human may replace it._ Nobody has run a plan, a script, or any AWS call; no AWS account is set up yet. The four AWS-tagged storage tests were canceled in `sbt check` and stay unrun. The services task is unreachable as built (loopback bind, in-memory backends). Prices are all UNVERIFIED (about USD 5.1 per month standing, about USD 13.0 worst case for one run, against the USD 25 total). Cross-owner follow-ups have not started. Pointers: `docs/infrastructure.md` sections 7, 9 and 12 and `infra/terraform/README.md` "Limits and recorded review items". Everything about AWS behaviour, prices, tfsec triage, the scripts' runtime behaviour and the agents' synthetic tests is unverified (nobody has run a plan, a script, or any AWS call).

## 5. Accepted commit hash (human)
Approved (written by the human). The commit was requested in chat on 2026-11-13; its hash is recorded in `commit.md` by a follow-up commit, as in Phases 6 to 11.