---
description: Deploy a reviewed ScholarChain build to one approved environment through an approved script. Routes to deploy-engineer. Human approval is required.
argument-hint: <environment> <git-sha>
---

Routing: the orchestrator sends this request to `deploy-engineer` (stage S16). The orchestrator does not run deployment steps inline. Subagents do not call one another.

Responsible agent: `deploy-engineer`, execution only. It never authors Terraform or scripts, and it never runs `terraform apply`.

Inputs: the environment name and git SHA from `$ARGUMENTS`. A human-recorded approval of the Terraform plan and its cost estimate for this environment.

Gates. Every gate must pass. Any failure stops the command and returns `STATUS: BLOCKED-ON`:

1. Human approval for this environment and SHA is recorded in `docs/agent-runs/`. Missing approval means BLOCKED-ON, owner: human architect.
2. The working tree is clean and HEAD equals the approved SHA.
3. `sbt check` passed on this SHA, and the marker is newer than every source file.
4. The approved plan is referenced by the human. `terraform apply` is run by the human architect outside agent sessions (`docs/agents.md` section 7). deploy-engineer does not run apply.
5. A rollback target, the previous release SHA, is recorded before deployment starts.
6. The deploy step runs only through a script registered in `docs/agents.md` section 8. If none is registered, the result is BLOCKED-ON, owner: infra-engineer.
7. Smoke tests run through the registered smoke-test script after deployment. A failed smoke test triggers the rollback command, which needs its own human approval.

Escalation: deployment, cost-bearing changes, and any security change go to the human architect before execution.

Output: a deployment record in `reports/deployments/`, using the agent report contract.
