# Phase 14 repairs and BLOCKED-ON items

Each row is an item an agent or the orchestrator returned as blocked or failed, with the owner and what happened. Refusal text is quoted where the session showed it.

| # | Item | Evidence | Owner | Outcome |
|---|---|---|---|---|
| 1 | Plan 1 staled by the record commit | `deploy.sh` requires the plan's `.meta` git_sha and image tag to equal HEAD. HEAD moved from b338593 to b0107b5 | orchestrator | Fresh plan at b0107b5 (`reports/02`). The orchestrator should have checked this before committing |
| 2 | D8 block on a plan-log diff | `BLOCKED by guard-dangerous [D8-constitution-bash-write]: a Bash write to a constitutional file is allowed only for factory-engineer. Route: factory-engineer, through the orchestrator, after human ratification and a session restart. This is a floor invariant. No agent may waive it. Return BLOCKED-ON with this message as evidence.` The command wrote scratch files through `$NAME` redirect targets | deploy-engineer | Not retried. Per-address plan diff not done. Per-type counts only (`reports/02`) |
| 3 | First smoke test failed (exit 5) | `CHECK ecr-image FAIL ... not found`. The image had not been pushed | deploy-engineer, human | Ordering gap, not a defect. Fixed by the human's release run (see below). Passing smoke result in `reports/05` |
| 4 | D9 block on a record append | `BLOCKED by guard-dangerous [D9-scripts-bash-write]: a Bash write under scripts/ is allowed only for infra-engineer ... Return BLOCKED-ON OWNER: infra-engineer.` The command was a heredoc to `reports/deployments/` whose body mentioned a script path | deploy-engineer | The same content was then appended with the Edit tool (`reports/03`). Whether that breaches `docs/agents.md` section 16 rule 4 is **pending the human architect**. No ruling was made by any agent |
| 5 | D9 block on the orchestrator's commit | Same refusal text as row 4. The commit message mentioned a script path | orchestrator | Not rephrased by the orchestrator. The human replied "Run it yourself". The commit b0107b5 then existed (authorship not verified). Later commit messages avoided script paths |
| 6 | D1 block on the orchestrator's log grep | `BLOCKED by guard-dangerous [D1-terraform-apply-destroy]: terraform apply and terraform destroy are denied to every agent ...` The grep pattern matched the text `terraform apply` | orchestrator | Not retried through another tool. The apply command was given to the human without checking the script's printed line |
| 7 | Release stage blocked on `TF_VAR_allowed_account_ids` | `reports/04`. deploy.sh requires it. The agent was told not to read the tfvars file | human | The human ran the release stage in their own terminal with the variable set (output pasted, exit 0). Agents did not set or read the value |
| 8 | Readonly profile 403 on drift check | `AccessDeniedException ... user/scholarchain_readonly is not authorized to perform: s3vectors:ListTagsForResource` (`reports/08`) | human, infra-engineer | Human approved one admin-profile plan-only run (`reports/09`). No policy change was made or authorised |
| 9 | Task definition replacement in drift plans | `module.compute.aws_ecs_task_definition.services` replaced because `plan.sh` pins the image tag to HEAD (released tag b0107b5, HEAD was b4412d8 then 89b1ea5) | human | Accepted as a tag-pin artifact. Plans from b4412d8 and 89b1ea5 are not approved for apply |
| 10 | Wrong cluster name in an ECS describe call | `ClusterNotFoundException` for `scholarchain-course-services` (`reports/05`) | deploy-engineer | Rerun with cluster `scholarchain-course`. No effect on results |

## Corrections to the orchestrator's own earlier statements

- The orchestrator first said it would commit the record, then had to say the commit made the plan stale. Reason: it did not check `deploy.sh`'s HEAD binding first (row 1).
- The orchestrator first described a "Run it yourself" button as asking the human to run the commit command. The human's reply was read as an instruction for the orchestrator to run it. The command then found the commit already existed (row 5).
- Report `04` was shortened by the orchestrator when copied here: the scratchpad path in its NEXT GATE line was replaced with "out of the repository", and an example export line was removed. See the note at the end of that file.
