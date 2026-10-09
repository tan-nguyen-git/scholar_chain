---
description: Roll one ScholarChain environment back to a recorded previous release through an approved script. Routes to deploy-engineer. Limited autonomy, human approval required.
argument-hint: <environment> <previous-git-sha>
---

Routing: the orchestrator sends this request to `deploy-engineer` (stage S17). incident-responder may propose a rollback through the orchestrator, but it does not execute one (`docs/agents.md` section 4, carve-out 8).

Responsible agent: `deploy-engineer`, execution only, through a registered rollback script.

Inputs: the environment and the previous release SHA from `$ARGUMENTS`. The SHA must match a release record in `reports/deployments/`.

Autonomous limits. This command never does the following, under any circumstances:

- deletes data, indexes, buckets, tables, or images
- runs `terraform destroy` or `terraform apply`
- changes schemas or stored graph and vector data
- changes IAM, KMS, or Secrets Manager configuration

Gates. Every gate must pass. Any failure returns `STATUS: BLOCKED-ON`:

1. Human approval for the rollback in this environment is recorded, or an approved incident runbook in `docs/incidents/` names this exact rollback. Otherwise the owner is the human architect.
2. The target SHA is a release recorded in `reports/deployments/` and is not newer than the current release.
3. The working tree is clean.
4. The rollback runs only through a script registered in `docs/agents.md` section 8. If none is registered, the owner is infra-engineer.
5. Smoke tests pass after rollback. A failed smoke test is reported as FAILED with evidence. It is not retried silently.

Output: a rollback record in `reports/deployments/` with the before and after SHAs and the smoke test output.
