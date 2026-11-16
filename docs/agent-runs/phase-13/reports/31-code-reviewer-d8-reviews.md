# Report 31: code-reviewer, D8a / D8b / dashboard text (assembled by the orchestrator)

Date 2026-11-15. Agent: code-reviewer (read-only: Read, Grep, Glob). Commit reviewed: `d45d61c` (diff base `c6654d3`). Brief: given in the orchestrator's spawn prompt (diffs in `target/phase13-review/d8a-roles-deploy.diff`, `d8b-services-main.diff`, `d8c-dashboard.diff`). Static read only: the reviewer ran no command and no test. Every claim below is reviewer-from-reading; the orchestrator verified none of it.

The reviewer formed its findings before opening `review-findings.md` and `STATE.md`, and found no earlier verdict on these items.

## Verdicts
| Item | Verdict |
|---|---|
| D8a `ReadTaskDefinitionTags` (`ecs:ListTagsForResource`, `roles_deploy.tf` 94-102) | APPROVE WITH FINDINGS |
| D8b non-loopback bind opt-in (`--allow-non-loopback-bind`, `NonLoopbackWarning`, `Main.launch`) | APPROVE WITH FINDINGS |
| Dashboard text (`modules/observability/main.tf` markdown) | APPROVE |

## Findings (reviewer's words condensed)
D8a
- info: read-only action; resource `task-definition/${name_prefix}-services:*` matches this environment's family only; same pattern as the existing `TagRegisteredTaskDefinitions` statement (lines 78-92).
- info: no new escalation path. The residual path is the already accepted D1 path (RegisterTaskDefinition on `*`, PassRole, UpdateService; lines 69-129). Trust policy needs explicit principals plus MFA (lines 18-34); session capped at 1 hour (line 142).
- minor: that `describe-task-definition --include TAGS` needs this action on the task-definition ARN is the author's own UNVERIFIED comment. If wrong, `rollback.sh` step 6 fails with AccessDenied under this role (a failure, not a security issue; the scripts run under the human's profile).

D8b
- info: default stays loopback (`ServiceSettings.scala` 248, flag false at 140); non-loopback refused without the flag; with the flag the host must be a literal non-loopback IP (lines 222-240); `HttpServer.bind` rechecks (81-82).
- info: a token is always required (`BearerAuth.fromEnvironment` before load and bind, `Main.scala` 225); empty value filtered; 32 to 512 characters; read and write tokens differ.
- info: unauthenticated routes are `/healthz` and `/readyz` only; `/metrics` needs the Read scope; the warning discloses no TLS and the unauthenticated routes.
- info: no token value reaches a log; every refusal exits 2.
- info: nothing in Terraform sets the flag (grep under `infra/` finds comments and docs only); `container_command` defaults to `[]`, so a task exits 2; no load balancer or ingress. The flag reaches a deployed task only if a human sets `services_container_command`.
- info: the only real use is `scripts/smoke-test.sh:674`, with the host port published to loopback only (line 666).
- minor: "listening on" prints before the warning; the warning wording rests on the author's claims in docs/services.md 17.1, not cross-checked line by line.
- minor: plain HTTP and `/readyz` exposure remain by design; nothing enforces human review of `services_container_command` once a fronting layer exists.

Dashboard
- info: text matches the repo (no ingress, empty command default, no export or configuration in the image). HCL safe: only intended interpolations, no `%{`, `join` unchanged.
- minor: cites `docs/services.md` 4.4 and 17.1; 4.4 exists (line 189), the rest of 17.1 not read.

## ASSUMED / NOT VERIFIED (reviewer)
AWS behaviour of `ListTagsForResource` with `--include TAGS`; IAM action name and ARN format in a real account (no plan or validate output seen); `BindAndStartSpec` and the services tests (not read, no test output); that the container start command always comes from the Dockerfile and the variable (Dockerfile not read); the rendered dashboard JSON; section 17.1 beyond its summaries.

## Reviewer recommendation
All three items can be treated as reviewed before the first `terraform plan`. The only open point is the offline-unverifiable AWS behaviour of D8a (finding 3), to be checked at the first real rollback or plan.
