# Report 27: code-reviewer, narrow fresh review of repair round 3

Source: subagent hand-back (1 of 1), 2026-11-13, brief `briefs/27-code-reviewer-narrow-review-round3.md`. Condensed by the orchestrator. Everything below is the reviewer's claim from READING only (Read, Grep, Glob; nothing executed, nothing hashed; no round 3 diff exists, so it compared current files with the round 2 diff, the re-review reports and the logs).

STATUS: COMPLETE. VERDICT: APPROVE WITH FINDINGS (APPROVE for proceeding to the one full check). No critical or major finding. No floor invariant weakened (no `terraform apply`/`destroy` command in `scripts/`, no recursive rm, no secret value, no `.claude/**` change).

## Closure of round 3 targets (reviewer, from reading)
- CLOSED: R1-N1 (check-log revision and failed-gate checks, revision labels, exit 8, honest header; tests D1-D3 would fail on round 2 code), R1-N2 (`type -P` in deploy, rollback, run-bounded-pipeline, smoke-test cloud mode; runtime refusal not observed), R1-N3, R1-N5, R1-N6, R1-N8, R1-N9, R1-N10, R1-N12; theme 3 findings 1-5, 8, 9, 10; theme 2 doc entries N1, N2, N3, N4, N6.
- R1-N4 round 3 part CLOSED, residual open: deploy/rollback digest capture against the fake aws and `check.sh` gate counting are untested; C13b and C15 test bash semantics, C16 is a static text check.
- Terraform: no remaining "loopback-only"/"only gate" claim except the README change-log entry; dashboard string change alters `dashboard_body` (in-place update if ever applied). "Comment or text only" verified only for the regions read.
- Section 3 (experiment-engineer, unread work): items 1, 2, 3, 5 DONE (names not line numbers; stop on exit 6/7 in exp-a line 157 and exp-f line 165; B figure about USD 3.5 or 4.3 in README 11 and 39; README 24 says scale-v1 has no `raw_archiving`; D7 wording, `data_class: fixture_data` unchanged, no "NOT real DBLP"; ceilings, `execution_scope`, approvals, inputs unchanged). Item 4 PARTLY: no agent report or sha256 values; the orchestrator's r3b dry runs compensate.

## New findings (reviewer)
- MINOR NEW-1 (infra-engineer): `archive-evidence.sh` 526-547 copies `*.tfplan.meta` without `sc_label_revision`, though `plan.sh` writes `git_sha=` into it; a plan from commit A archived at B shows no INFO-REVISION-NOT-HEAD.
- MINOR NEW-2 (documentation-engineer): `docs/infrastructure.md` 359 and 270 still cite script and `variables.tf` line numbers that moved (deploy.sh 550-551 now 553-554, rollback.sh 367-368 now 370-371, archive-evidence.sh 381, variables.tf 540 now 543); disclosure at 316 covers only 14.1, 14.3, 14.4.
- MINOR NEW-3 (documentation-engineer): `docs/infrastructure.md` 3 and 341 still say `archive-evidence.sh` is "NOT run by anyone"/tests A1-A9 only; 339 says 72 tests (harness now 96); 326 lacks exit 8.
- MINOR NEW-4 (experiment-engineer): exp-a 126-141, exp-f 135-153, exp-d-local 95-111 say `archive-evidence.sh` "has never been run" and omit `*.tfvars` exclusion, revision labels and exit 8 (exp-f step 3 precondition should treat a refusal as a failure). Re-sync before any approval.
- INFO NEW-5 (service-engineer): `Main.scala` 57 still says "OBSERVED TO PASS once"; `docs/services.md` 11 "started once" and `README.md` 121 "None has been run" are stale.
- INFO NEW-6 (infra-engineer): `archive-evidence.sh` 485-502, a symlinked `SC_OPS_EVIDENCE_DIR` can leave an empty directory in a source before the physical overlap check; harmless.
- INFO NEW-7 (experiment-engineer): exp-f `stopping_rule` has no explicit stop on exit 2 of step 1 (exp-a has one).
- INFO NEW-8: `named-hex64-token` allows at most 20 name characters; longer names are missed (disclosed).
- Carried open (not round 3 scope): R1-N7, R1-N11, theme 2 N5, N7, N8.

## Not checked by the reviewer
Any runtime behaviour; Terraform edits outside the regions read; the `bash -n` output lines; whether real full-check logs trip `named-hex64-token`; behaviour on a clean clone; the agent's own r3-dryrun logs; most of STATE.md.

NEXT GATE (reviewer): the one full `scripts/check.sh` from a clean clone by test-engineer, quoting the canceled-test count; afterwards one observed `archive-evidence.sh` run on real evidence.

## Orchestrator note (2026-11-13)
Not re-verified by the orchestrator: the reviewer's line citations. Decision needed from the human: fix NEW-1 to NEW-4 now (a fourth repair round, beyond decision 8 and the human's earlier third-round instruction) or carry them as disclosed limits.
