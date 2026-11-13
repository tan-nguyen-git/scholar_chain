# Report 22: documentation-engineer, step f (infrastructure guide and README pointers)

Source: verbatim model output of the documentation-engineer subagent, assembled by the orchestrator. Handback number: 1. First line of the brief: "Phase 12 step f brief (documentation-engineer)" (`briefs/22-documentation-engineer-infrastructure.md`). Timestamp: not recorded. This is the agent's claim; the orchestrator's own review is in STATE.md.

---

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-12/briefs/22-documentation-engineer-infrastructure.md (Phase 12 step f, S19)

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/docs/infrastructure.md

FILES MODIFIED:
- /Users/roserobot456/Projects/scholar_chain/README.md. Four edits only:
  (1) Section 2: a new "Phase 12 in progress (2026-11-12; uncommitted)" paragraph with two bullets: what was observed and what was not done.
  (2) Section 2, "Not done yet" table: the Terraform row and the scripts row now say authored, uncommitted, checked offline, no plan, no apply, nothing run, not registered.
  (3) Section 3, Toolchain table: the Terraform row now records the observed `Terraform v1.17.2` and the pins. This row said "Not installed", which is no longer true. It is a status line, but it goes slightly past the brief's "pointer rows" wording, so it is disclosed here.
  (4) Section 10, Reference table: two new rows, for docs/infrastructure.md and infra/terraform/README.md.
  Nothing else in the README was rewritten.

COMMANDS RUN (all read-only or offline; no hook block happened):
- `git rev-parse --short HEAD` -> `d2a5f8c`. `git status --short` -> ` M .gitignore`, `?? docs/agent-runs/phase-12/`, `?? infra/`, `?? scripts/`. `git log --oneline -3`.
- `wc -l` and `ls` of the evidence, infra and scripts trees. `ls -l scripts scripts/lib`.
- `grep` of the module blocks in course/main.tf and of the headings in infra/terraform/README.md.
- `terraform version`, fmt, init -backend=false, validate, `bash -n` and shellcheck (outputs below).
- The link-check loop (below).
- Not run: no sbt, no plan, apply or destroy, no script, no AWS call, no tfsec.

TEST RESULTS (command replay, quoted exactly):
- `terraform version`: "Terraform v1.17.2 / on darwin_arm64"
- In infra/terraform, `terraform fmt -check -recursive`: no output, then "FMT_EXIT=0"
- In environments/course, `terraform init -backend=false -input=false -no-color`:
  - "Initializing modules..."
  - "- Reusing version 6.73.0 of hashicorp/aws from the dependency lock file"
  - "- Using previously-installed hashicorp/aws v6.73.0"
  - "Terraform has been successfully initialized!"
  - "INIT_EXIT=0"
- `terraform validate -no-color`: "Success! The configuration is valid." and "VALIDATE_EXIT=0"
- `shellcheck --version`: "version: 0.11.0"
- `bash -n` and `shellcheck` on each script: "bash -n plan EXIT=0", "shellcheck plan EXIT=0", "bash -n deploy EXIT=0", "shellcheck deploy EXIT=0", "bash -n rollback EXIT=0", "shellcheck rollback EXIT=0", "bash -n smoke-test EXIT=0", "shellcheck smoke-test EXIT=0", "bash -n run-bounded-pipeline EXIT=0", "shellcheck run-bounded-pipeline EXIT=0", "bash -n cleanup EXIT=0", "shellcheck cleanup EXIT=0"
- `ls -l scripts`: all six scripts `-rwxr-xr-x`; plan-classify.jq is `-rw-r--r--`.
- Not replayed: init on a fresh clone with no `.terraform/` (it would download the provider). This is stated in docs/infrastructure.md section 11.

VALIDATION RESULTS (link check, `test -e` on each distinct relative link target, anchors not checked):
- docs/infrastructure.md: 24 targets, 0 missing.
  - OK: ../infra/terraform/README.md, ../infra/terraform/environments/course/, .../course.example.tfvars, .../main.tf, .../variables.tf.
  - OK: ../scripts/, ../scripts/cleanup.sh, deploy.sh, lib/plan-classify.jq, plan.sh, rollback.sh, run-bounded-pipeline.sh, smoke-test.sh.
  - OK: agent-runs/phase-12/STATE.md, briefs/22-documentation-engineer-infrastructure.md, carried-constraints.md, command-output.md, repairs.md, reports/12-code-reviewer-pass8-doc-claims.md, reports/19-code-reviewer-rereview2.md, reports/21-code-reviewer-rereview3.md, review-findings.md.
  - OK: agents.md, services.md.
- README.md changed lines: 5 distinct targets, 0 missing: docs/agent-runs/phase-12/STATE.md, docs/agent-runs/phase-12/command-output.md, docs/agents.md, docs/infrastructure.md, infra/terraform/README.md.

EVIDENCE REVIEW (claim -> source; "README" means infra/terraform/README.md):
- Nothing was created, no plan exists, the plan gate is open until Phase 14: STATE.md human decision 2 (line 45); README 5-7.
- Scripts authored, not registered, registry EMPTY: docs/agents.md section 8; script headers (plan.sh 4, deploy.sh 6-8, rollback.sh 5-8, smoke-test.sh 5-7, run-bounded-pipeline.sh 6-8, cleanup.sh 6-7).
- Scripts print the apply command but never run it: deploy.sh 10-16; cleanup.sh 10-15; README 617-618 (D7).
- Observed fmt, validate, `bash -n`, shellcheck and the classifier in both modes for round 3: command-output.md 68-83. The author's own replay is above.
- No Scala or sbt file changed: command-output.md 82.
- tfsec: command-output.md 59-66 (the parse error on the `check` block; "216 passed, 46 potential problem(s) detected." EXIT=1; not triaged).
- Module map: README 11-27, plus course/main.tf module blocks 22-341 (line ranges cited in the doc).
- Versions: README 29-31, plus the author's init output.
- Plan-time values: README 33-42 and 44-54. allowed_account_ids defaults to null: variables.tf 59-65.
- Variables table: course/variables.tf (line numbers per row).
- Course environment, state and sticky names: README 92-118. Persistent variant: README 593-609.
- Script arguments, refusals and exit codes: the script headers (line ranges cited per row).
- `--sample-size` is not enforced: run-bounded-pipeline.sh 19-22 (S6-14).
- Cost figures copied from README 364-430: standing about USD 5.1/month and USD 3.1 for 18 days (381); hourly items (382-390); worst-case table and about USD 13.0 (392-412); "holds only if a Step Functions timeout cancels the step" (397-399); risks (420-430); USD 12.0 remaining (414).
- Reviewers recomputed the about USD 13.0: STATE.md 107-108 (reports 16, 17). All prices are labelled UNVERIFIED.
- Budget caveat: carried-constraints.md section 1; README 84-90.
- Providers, models and Region: STATE.md 65-73 and carried-constraints.md sections 3 and 5 (the human's pasted text, labelled as not verified); enable_bedrock defaults to false (variables.tf 122-134).
- Human actions 1-5: README 56-80. The security reviews: STATE.md a2 (87), a3 (89), d round 2 (110). C5-3 and R2-4: repairs.md 30, 39. State backup: README 99-103. Secrets before desired count: README 44-49.
- Open items: README 223-227 (F4), 285-291 (bind, exit 2), 490-497 (F3, F8), 538-547 (F7, 256 vs 1024), 233-236 and report 21 (no SNS), 683-690 (cross-owner); review-findings.md section C.
- Residuals: README 611-636 (D1, `.meta`, S6-10, P8-12, R2-3); R2-4 from report 19 and repairs.md.
- UNVERIFIED as written: every price, every AWS behaviour, the indexing principal, the engine and release labels, the Step Functions cancel semantics, IsIdle, bash 3.2 behaviour, and the agents' synthetic tests (all labelled in the doc).

ASSUMPTIONS:
- Line numbers cite the current untracked working-tree files. They may drift when the files change before the commit.
- I read reviewer reports 12, 19 and 21 directly (12 and 19 in part). For reports 05-11, 13-18 and 20 I relied on the orchestrator's summaries in STATE.md, repairs.md and review-findings.md rather than reading each one in full.

RISKS:
- The root README is otherwise stale for Phase 11. It still says Phase 11 is uncommitted, but `git log` shows 7e07e10 and d2a5f8c. The brief limited me to Phase 12 rows, so I did not fix this. It needs a separate README update.
- docs/infrastructure.md and the README rows describe uncommitted files. They must be re-dated when Phase 12 is committed.
- The "worst case" figure is presented as an estimate with its precondition. Anyone who quotes it without the precondition would overstate the bound.

MANUAL ACTION REQUIRED:
- The human checklist in docs/infrastructure.md section 10 (13 items).
- The human decides whether to schedule a README refresh for the Phase 11 commit status.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (no hook block happened)
NEXT GATE: an orchestrator evidence review of docs/infrastructure.md and the four README edits, then the human gate and the Phase 12 commit.
