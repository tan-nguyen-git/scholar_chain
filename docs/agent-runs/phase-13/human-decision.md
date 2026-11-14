# Phase 13 human decision (human-owned)

DRAFT PREPARED BY THE ORCHESTRATOR on 2026-11-13 at the human's request ("prepare human decision file"), then completed by the orchestrator on 2026-11-13 at the human's request ("can you fill those in"). It was blank before because the orchestrator fills nothing here except at the human's instruction. Boxes ticked `[x]` were ticked by the human; the orchestrator ticked nothing and made no ruling. Lines marked "ORCHESTRATOR-FILLED" record facts or the absence of a statement, not human decisions. Only the human ticks, edits or overrules. Recommendations in brackets are the orchestrator's and are not decisions.

Required by spec lines 2800-2806.

## 1. What was reviewed
Orchestrator draft (facts from `STATE.md`, `reports/`, `command-output.md`):
- Three fresh independent reviews (reports 11-13), re-reviews (21-23) and a narrow review of round 3 (report 27: APPROVE WITH FINDINGS, no critical or major; reading only, nothing executed).
- The one full `scripts/check.sh` (report 28): exit 0, `failed_blocking_gates=0`, 3016 tests succeeded, 0 failed, 4 canceled, harness 96/96, on a DIRTY tree at HEAD 29f010ac (not a clean clone).
- The README reproduction section (report 29) and the DRAFT registry diff (report 30, `target/phase13-logs/registry-diff-draft.md`, nothing registered).
- Human reviewed (ORCHESTRATOR-FILLED, from what the human did in this session): the human answered the section 5 decision dialogs, ticked the rulings below in this file, and chose "Full check now". The human did NOT state that they read the diffs of the scripts, the Terraform change or any report line by line; the orchestrator does not assume it.

## 2. What was accepted or rejected
ORCHESTRATOR-FILLED, from the ticked rulings below (human-ticked): ACCEPTED: gate G3 for local-only cost-0 manifests (D5); the process rulings D6a, D6b, D6c; carrying NEW-1 to NEW-4 as disclosed limits with no fourth repair round; that round 3 ran beyond decision 8 by the human's instruction; deferring the registry diff (ratification and executors R7) and the tfsec triage to Phase 14; committing Phase 13 as an offline phase without a push. NOT ruled: the observability dashboard text change (box unticked). Nothing was rejected in the ticks. By the orchestrator's own limit, no claim of cloud, deployment or release evidence is made by this phase.

## 3. Manual changes made by the human
ORCHESTRATOR-FILLED: none recorded. The orchestrator knows of no manual change by the human to any repository file other than ticking this file. If the human changed anything else, add it here.

## 4. Remaining risk
Orchestrator draft, from the reports:
- All cloud gates OPEN: plan checksum, deployment approval, cloud smoke, cloud timeouts. No AWS contact happened.
- The check ran on a dirty tree; committed HEAD alone is unproven.
- 4 AWS tests canceled; "skipped by default" is an inference.
- `archive-evidence.sh` never run on real evidence; `plan/deploy/rollback/cleanup/run-bounded-pipeline` never run.
- tfsec: 45 untriaged advisory results (24 high in data-lake, 1 high in identity); hooks shellcheck advisory 13.
- Minors carried: NEW-1 (plan `.meta` not labelled by revision), NEW-4 (stale `raw_archiving` text), NEW-5 to NEW-8; R1-N4 residual, R1-N7, R1-N11; theme 2 N1, N3, N4, N5, N8; scale-event experiment gap.
- All five experiment manifests UNAPPROVED; the experiment-engineer was stopped in round 3 with no report.

## 5. Accepted commit hash
ORCHESTRATOR-FILLED at the human's "yes" (2026-11-13): `d45d61c` on branch `phase-13`, not pushed (see `commit.md`). The human may overrule.

## Rulings requested (all UNTICKED; recommendation in brackets)
- [x] D5: gate G3 allows `cost_limit_usd: 0` only for manifests with `execution_scope: local_only` (implemented; scale-v1 fails G3 by design). [accept]
- [x] D6a: T3-F5, my narrower read-only follow-up commands after the D9 guard block (possible section 16 rule 4 breach). [accept and record, as in Phase 12]
- [x] D6b: T3-F10, orchestrator ran specialist diagnosis probes inline. [accept and record]
- [x] D6c: documentation-engineer switched to the Edit tool after a D9 false positive on the text `scripts/` in a README heredoc (report 29). [accept; consider a hook fix by factory-engineer]
- [x] D7: fixture provenance of `target/phase8-spark/dblp-1000`: fixture or real DBLP cohort? Orchestrator does not know. Answer: ORCHESTRATOR-FILLED: the human ticked the box but gave no answer, so PROVENANCE REMAINS UNCONFIRMED (the manifests keep `data_class: fixture_data`, wording "provenance unconfirmed"; the orchestrator does not label it either way).
- [x] D8a: T3-F13, review the new `ecs:ListTagsForResource` permission in `infra/terraform/modules/identity/roles_deploy.tf`. [review before any plan] ORCHESTRATOR-FILLED: ticked; the human did not say whether the review is done or is accepted as a pending step. Recorded as PENDING: this review must happen before any Phase 14 plan.
- [x] D8b: review the non-loopback bind opt-in (`--allow-non-loopback-bind`) and its docs. [review before any plan] ORCHESTRATOR-FILLED: same as D8a, recorded as PENDING before any plan.
- [ ] Review the observability dashboard text change (`modules/observability/main.tf`; changes `dashboard_body`). ORCHESTRATOR-FILLED: left unticked, no ruling by the human; carried into Phase 14 as an open review item together with D8a and D8b.
- [x] Carry NEW-1 to NEW-4 as disclosed limits (no fourth repair round). [accept]
- [x] Round 3 was run beyond decision 8 by the human's own instruction. [record]
- [x] Registry diff: nothing registered; ratify in Phase 14; decide executors R7. [defer to Phase 14]
- [x] tfsec triage (decision 9): defer to Phase 14. [defer]
- [x] Commit Phase 13 as an offline phase, no push. [yes after the rulings above]
