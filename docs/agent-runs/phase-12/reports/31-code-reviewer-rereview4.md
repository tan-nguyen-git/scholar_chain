# Report 31: code-reviewer, fresh narrow re-review of repair round 4

Source: model output of the code-reviewer subagent, assembled by the orchestrator (condensed: per-fix table and findings kept, file listing shortened). Handback number: 1. Brief: `briefs/31-code-reviewer-rereview4.md`. Timestamp: not recorded. Read-only; the reviewer ran nothing. Findings are claims from reading.

STATUS: COMPLETE. VERDICT: APPROVE WITH FINDINGS. Every in-scope round 4 finding is CLOSED by reading or KNOWN-ACCEPTED as disclosed. No new defect found that makes a script refuse a default run, breaks an exit code, regresses the ERR trap, leaves an unquoted variable, corrupts a SHA with the mask, errors on real plan JSON shapes, or breaks a write the EMR role needs. No Terraform apply or destroy subcommand call and no `rm`, `mv`, `-delete` in scripts/ (only comments and the two human-handoff printf lines, KNOWN-ACCEPTED D7).

PER-FIX VERDICTS
- CLOSED: B-01 (deploy.sh:329-343), B-02 (rule in all six scripts), B-03 (five scripts pin the root), B-05, B-06 (deploy.sh:386-408), B-07 (run-bounded-pipeline.sh:476-482), B-08, B-09, B-14, A3-2 (plan.sh:217-230, cleanup.sh:198-211; `.gitignore:42-43`), A3-4, A3-5/6/7 as recorded, C-1 to C-6, C-8, C-10, C-11.
- CLOSED with a disclosed deviation: B-04 (alarms are a PROTECTION-REMOVED notice, not a refusal; plan-classify.jq:96-97).
- CLOSED, cosmetic gap: B-10 (F5).
- PARTLY CLOSED, as disclosed: B-11 (workspace refusal only), B-12 (forget count only). B-13 KNOWN-ACCEPTED.
- CLOSED by reading, UNVERIFIED on AWS: A3-1 (roles_emr.tf:99-118), A3-3 (roles_deploy.tf:78-92), C-5.
- PARTLY CLOSED: C-7, C-9 (see F6).

IAM ANALYSIS (Deny `DenyWriteToJarsAndEvidence`): applies to the EC2 instance role only; names `<curated>/artifacts/*` and `/logs/v1/*`; EMR logs go to `logs/emr/`, Hadoop output to `runs/`, Spark checkpoints under `scratch/`, none matched; no current code writes `logs/v1` or `artifacts/`; jar read is GetObject, not denied. No breakage found. Caveat: the jar is still trusted by user metadata (README, disclosed). Whether EMRFS or S3A writes marker objects under the jar prefix is UNVERIFIED.

NEW FINDINGS (none critical or major)
- F1 minor (process): the infra-engineer's README edit after the D1 block via the Edit tool may breach docs/agents.md section 16 rule 4; the orchestrator must rule and record. The documentation-engineer's D9 split looks acceptable but is the same kind of call.
- F2 info: no round 4 section with raw verification output in repairs.md, command-output.md, STATE.md; classifier changes have no committed fixture.
- F3 info: plan-classify.jq:29-34 and plan.sh:349 say PROTECTION-REMOVED covers budget, EBS default and alarm; in code only alarms reach it. Wording fix.
- F4 info, KNOWN-ACCEPTED: alarm delete is a notice (human decision to make it a refusal).
- F5 info, UNVERIFIED: outside a git repository `cd "$(git rev-parse --show-toplevel)"` behaviour on bash 3.2 (misleading refusal or ERR exit 1).
- F6 info: README rows still say "uncommitted/untracked" for Phase 11 and line 11 says `5a6f4cc`; docs/infrastructure.md README line citations are stale (disclosed).
- F7 info: plan.sh:363-369 workspace refusal runs at step 8, after the plan is saved; no `.meta` written.
- F8 info, UNVERIFIED: the default pair 512/1024 was not among the console cases; true by reading.
- F9 info: `SC_OPS_RELEASE_DIR` not pinned (small exposure).
- F10 info, UNVERIFIED: deployment role has no `ecs:ListTagsForResource` for the rollback tag read.

UNVERIFIED POINTS: all AWS behaviour (TagResource with CreateAction, ListTagsForResource, EMRFS/S3A markers, `terraform output` on empty state), Terraform wording for forget, bash 3.2 runtime behaviour, the sed mask on real plan output, jq on real plan JSON, console results, tfsec after repair.

MANUAL ACTION REQUIRED: human review of the four round 4 security changes; orchestrator rules on F1 and records round 4 evidence.
BLOCKED-ON: none.
