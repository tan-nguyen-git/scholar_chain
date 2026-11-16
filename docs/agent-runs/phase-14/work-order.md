# Phase 14 work order

Source: the human architect's messages in the orchestrator session, 2026-11-15 and 2026-11-16. The first message is verbatim. Later instructions are listed as given, in order. No agent wrote the human's words.

## Opening message (verbatim)

> Phase 14. The script registry and the course environment were ratified in commit b338593 on branch phase-13. The AWS account is set up with profiles scholarchain-admin and scholarchain-readonly in us-east-2. The plan-time values are in ~/scholarchain-private/course.tfvars, so use SC_OPS_TF_VAR_FILE with it. EMR is blocked on the Free plan, so Neptune and EMR stay off for the first apply. The first step is for deploy-engineer to run ./scripts/plan.sh. I will review the plan and its checksum, and I will run terraform apply myself.

## Later human instructions, in order (quoted)

1. "Commit the working tree changes with a sensible message."
2. "Run it yourself" (reply to a blocked first commit attempt).
3. "continue"
4. "Fresh plan" (after the orchestrator found that deploy.sh requires the plan's git SHA to equal HEAD).
5. "is the phase 14 done ?" / "why do u commit it ?" (questions, answered in the session).
6. "Apply by hand" (the human ran `terraform apply` on the b0107b5 plan).
7. "Apply complete" (the human's report of the apply result).
8. "do all the remainning step"
9. "Yes, push image" (sent several times; one approval for the release stage only).
10. "Run deploy.sh myself" (the human ran the release stage in their own terminal and pasted the last lines).
11. "fix all the remain proplem unless it require ou to do task 15" (sic).
12. "Yes, use admin" (one plan-only run with scholarchain-admin).
13. "all recommanded" (sic) (reply to the orchestrator's list of open items).
14. "Yes, assemble it" (assemble this run record).

## Scope as the orchestrator understood it

Stage S16 (plan, deployment, smoke test) for environment `course`, us-east-2. Terraform apply was run by the human outside agent sessions. Neptune and EMR stay off. `services_desired_count` stays 0.
