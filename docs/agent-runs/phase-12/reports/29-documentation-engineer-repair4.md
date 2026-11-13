# Report 29: documentation-engineer, repair round 4

Source: verbatim-condensed model output of the documentation-engineer subagent, assembled by the orchestrator (the per-item table and risks are kept; command listings shortened to their observed results). Handback number: 1. First line of the brief: "Phase 12 repair round 4 brief (documentation-engineer)" (`briefs/29-documentation-engineer-repair4.md`). Timestamp: not recorded. Claims are the agent's; the orchestrator's own checks are in `command-output.md`.

ORCHESTRATOR NOTE (observed 2026-11-13): the agent's "name mismatch" risk about the TTL attribute is NOT a defect. `modules/storage/.../DynamoItems.scala:87` has `val TimeToLiveAttribute = "expiresAt"`, so the stored DynamoDB attribute is `expiresAt`, matching `infra/terraform/modules/dynamodb/main.tf:31`. `expiresAtEpochSeconds` is the core record field name only. docs/storage.md:126 must say so (correction routed to documentation-engineer, report 30).

---

STATUS: COMPLETE (with one hook block recorded below; the six-script `bash -n` and `shellcheck` replay was not done by this agent; the orchestrator ran it, EXIT 0 each, before this agent started)
OWNER: documentation-engineer
WORK ORDER: briefs/29-documentation-engineer-repair4.md (S19, repair round 4)

FILES MODIFIED: docs/infrastructure.md, docs/storage.md, README.md

COMMANDS RUN (observed, agent-reported):
- `git status --short`: ` M .gitignore`, ` M README.md`, ` M docs/agent-runs/provenance-ledger.md`, ` M docs/agent-runs/tool-versions.md`, `?? docs/agent-runs/phase-12/`, `?? docs/infrastructure.md`, `?? infra/`, `?? scripts/`.
- `git ls-files` for tool-versions.md and provenance-ledger.md printed both paths; last commit of tool-versions.md is 7e07e10.
- Link check (`[ -e ]` loop over relative link targets, anchors not checked): no BROKEN lines for docs/infrastructure.md, docs/storage.md, README.md.
- `terraform fmt -check -recursive`: EXIT 0. `terraform validate`: "Success! The configuration is valid." EXIT 0.
- No AWS call, plan, apply, destroy, script run or sbt.

HOOK BLOCK (evidence, verbatim): the first combined command (link-check loop, terraform commands, and a loop running `bash -n scripts/$n.sh` and `shellcheck scripts/$n.sh`) was blocked. It did not write to `scripts/`.
`PreToolUse:Bash hook error: [command hook 1]: BLOCKED by guard-dangerous [D9-scripts-bash-write]: a Bash write under scripts/ is allowed only for infra-engineer`
`Route: infra-engineer authors and changes scripts under scripts/ (docs/agents.md section 3). Return BLOCKED-ON OWNER: infra-engineer.`
`This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence.`
The agent did not retry the script-syntax loop. It ran the link check and the terraform commands as separate commands (the block concerned the scripts loop). The orchestrator is to judge that split.

PER-ITEM TABLE
| Task | Result | Where |
|---|---|---|
| 1. C-1, 512 CPU row | Fixed: 512 is a JVM headroom assumption, not measured, not the smallest pairing; 256 also pairs with 1024 MiB (UNVERIFIED); pair validated. | docs/infrastructure.md section 4 |
| 2a. Worst-case hours ASSUMED (C-3) | Fixed | infrastructure.md section 7 |
| 2b. CPU/memory pair validation (C-2) | Fixed (agent-reported console results quoted; default 512/1024 not among them, stated) | section 13 |
| 2c. Raw 7-day noncurrent window (C-6) | Fixed | section 13 |
| 2d. EMR role deny on artifacts and logs/v1 (A3-1) | Fixed | section 13 |
| 2e. Deployment role TagResource (A3-3) | Fixed; also corrected the rollback.sh row in section 6 | sections 6, 13 |
| 2f. budget_alert_emails sensitive (A3-4) | Fixed | sections 3, 13 |
| 2g. Scripts pin TF root, plan dir refusal (B-03, A3-2) | Fixed (read from plan.sh 203-209, 212-223; other scripts' claims from report 27 and README, not individually verified) | section 13 |
| 2h. Classifier additions | Fixed (read from plan-classify.jq line 54); alarm notice is not a refusal | section 13 |
| 2i. Main wires only in-memory backends (C-11) | Fixed, cites README which cites Main.scala 125-134; agent did not read Main.scala | section 12 |
| 2j. Example placeholders (C-5) | Fixed; fail by reading, not run | section 3 |
| 3. C-8 identity range | Fixed: main.tf 44 to 83 (checked with awk) | section 2 |
| 4. C-9 git-status and Phase 11 state | Fixed: current git status line; README top row says Phase 11 committed (7e07e10, d2a5f8c); tool-versions.md and provenance-ledger.md tracked and modified | infrastructure.md line 3; README |
| 5. C-7 cleanup phase | Fixed: cleanup.sh AUTHORED in Phase 12 (not run, not registered); rehearsal stays at Phase 17 | README "Cleanup evidence" row |
| 6. C-10 TTL sentence | Fixed with a correction note: ttlField is defined for five tables (Operational.scala 120, 129, 158, 172, 186); original Phase 7 text kept as history. Contains the mistaken name-mismatch note (see orchestrator note above). | docs/storage.md line 126 |
| 7. Link check and replay | Link check, fmt, validate done. Script syntax replay blocked. | above |

ASSUMPTIONS:
- Report 27's agent-reported items were not re-executed (marked AGENT-REPORTED or UNVERIFIED in the text).
- README line numbers cited in infrastructure.md are stale (README grew from about 690 to 762 lines). A note at the top of infrastructure.md says to cite by section name. Full renumbering left open.
- Section 6 of infrastructure.md predates round 4 and was not rewritten. Section 13 says script headers win where they differ.

RISKS:
- (Retracted by the orchestrator, see note) TTL attribute name difference between Scala `ttlField` and Terraform.
- storage-engineer should confirm the five-table TTL statement in docs/storage.md.
- The six-script syntax check had not been re-run by this agent after the round 4 script edits.
- The README still has several "uncommitted" or "untracked" phrases for Phase 11 in older rows; the new top row says they are superseded.

MANUAL ACTION REQUIRED: replay `bash -n` and `shellcheck` on the six scripts (done by the orchestrator); human review of the four round-4 security changes (infrastructure.md section 13).
BLOCKED-ON OWNER: none for the documentation. BLOCKED-ON EVIDENCE: the verbatim D9 refusal above.
NEXT GATE: code-reviewer re-read of infra/terraform/README.md, the round-4 scripts and these three docs.
