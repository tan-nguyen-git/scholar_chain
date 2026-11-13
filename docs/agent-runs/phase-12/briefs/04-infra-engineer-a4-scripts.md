# Phase 12 step a4 brief (infra-engineer)

Stage S14, owner infra-engineer. Base commit `d2a5f8c`. Written by the orchestrator 2026-11-12. Steps a1 to a3 are authored (reports 01 to 03 in `reports/`).

## Read first
`CLAUDE.md`, `docs/agents.md` (sections 3, 4 carve-out 4, 7, 8, 10, 16), `.claude/agents/infra-engineer.md`, `.claude/settings.json` allow/ask/deny lists, `docs/agent-runs/phase-12/STATE.md`, `carried-constraints.md`, `prompt.md` sections 3.1, 7, 8, spec lines 1840-1860, and the `infra/terraform` tree (README, `environments/course/variables.tf`, `outputs.tf`, `naming.tf`, `course.example.tfvars`, modules/compute and modules/workflow), `packaging/Dockerfile`.

## Deliverable (a4 only): six scripts under `/Users/roserobot456/Projects/scholar_chain/scripts/`
`plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`, `cleanup.sh`. AUTHORED ONLY: none is run (except `bash -n` and shellcheck), none is registered (registry in docs/agents.md section 8 stays EMPTY; registering needs a constitutional diff by factory-engineer after human ratification).

Spec requirements (lines 1848-1857), each must be visible in the code:
- `#!/usr/bin/env bash`, `set -euo pipefail`, no interactive prompts (`read`, `select`, `-input=true`); terraform always `-input=false`.
- Refuse a dirty source tree before deployment (`git status --porcelain` non-empty means exit non-zero with evidence).
- Images tagged by the full 40-hex Git SHA, never `latest`; `deploy.sh` verifies the deployed revision (task definition image tag equals the SHA) and fails loudly otherwise.
- Greppable step markers such as `STEP <n>/<N> <name> START|OK|FAIL`, one stable prefix across scripts.
- Never hide `terraform plan` output (no `-no-color`/redirect to /dev/null; if tee'd to a log, the output still prints). `plan.sh` writes a saved plan file under `target/` and prints the add/change/destroy summary line; it never applies.
- `deploy.sh` applies ONLY a saved plan file named by the human and only with an explicit confirmation token passed as an argument or environment variable name (a non-interactive guard such as `--i-am-the-human-architect-and-approve-plan <planfile-sha256>`), and refuses without it. Note: `terraform apply` is denied to every agent; the script is for the human to run in Phase 14. Do not run it.
- `rollback.sh`: requires a recorded previous release SHA argument; redeploys that image tag to the ECS service only (no data operations); refuses dirty tree.
- `cleanup.sh`: requires explicit human invocation with a confirmation argument, lists affected resources BEFORE any deletion (from `terraform state list`/plan), honours the `cleanup_mode` two-step (apply cleanup_mode=true then destroy), warns about KMS-key-last ordering and the account-wide EBS setting, never touches any resource not in this environment's state.
- `smoke-test.sh`: read-only checks (describe/list calls only) that the deployed resources exist and the service revision matches; states clearly that the service is not reachable as built (loopback bind) and does not claim an HTTP check passed.
- `run-bounded-pipeline.sh`: starts the Step Functions execution with a bounded input (sample size argument with a hard maximum, enable-variable reminder for EMR), waits with a timeout, records provenance fields (run id, dataset id and version, git SHA), refuses without a budget acknowledgement argument. Never scales above the approved baseline.
- All scripts: fail loudly with evidence (print the failing command and exit code), use a `trap` on ERR, take Region from a variable defaulting to `us-east-2`, take the profile from an environment variable NAME only (never print or hardcode a profile value, account ID or secret). No `aws secretsmanager get-secret-value`. No destructive AWS CLI other than inside `cleanup.sh`, and there only via Terraform, not direct deletion calls.

## Rules
- You are the only agent allowed to write `scripts/`. Create each file with the Write tool at its literal absolute path. A hook block is evidence: report it verbatim, do NOT retry with another tool or restructured command; return BLOCKED-ON.
- Never run `deploy.sh`, `rollback.sh`, `cleanup.sh`, `run-bounded-pipeline.sh`, `smoke-test.sh`, or `plan.sh` (plan.sh calls terraform plan, which needs the human's approval). Checks allowed: `bash -n` on each file and `shellcheck` on each file (installed at /opt/homebrew/bin/shellcheck, 0.11.0). Do not mark scripts executable if `chmod` is blocked; report it instead.
- No `rm`, no sed/python rewrites, no `$VAR` write targets, avoid the words `.env`, `credentials`, `tfstate` in command text.
- Do not touch `infra/`, `modules/**`, constitutional files, or `docs/agent-runs/**`. If a script needs an output or variable that Terraform does not expose, report it as an open item, do not edit Terraform in this step.
- Log `bash -n` and shellcheck to `/Users/roserobot456/Projects/scholar_chain/target/phase12-logs/a4-verify.log` with `EXIT=` lines.
- ONE final structured report at the very end (STATUS, files, commands run with real outcomes, how each spec requirement is met with file and line, assumptions vs observed, open items, BLOCKED-ON). Do not claim any command you did not run.
