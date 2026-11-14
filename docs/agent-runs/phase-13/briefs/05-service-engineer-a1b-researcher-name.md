# Brief 05: service-engineer, step a1b (Phase 13): a known-answering researcher name for the local smoke test

Work order: `docs/agent-runs/phase-13/prompt.md` (item A1), state: `docs/agent-runs/phase-13/STATE.md`, your own earlier report `docs/agent-runs/phase-13/reports/01-service-engineer-a1-bind-main.md`, and `scripts/smoke-test.sh` (`--local` mode, header section "The researcher name": it currently requires `--researcher-name` because no name known to answer is documented).

## Task
Your `BindAndStartSpec` real-export test asks five questions over `target/phase8-spark/dblp-1000/analytics/v1/_load/graph=graph-v1-er-researcher-v1/run=run-8d1e2f3a-0301-4000-8000-000000000301`; four were ANSWERED and one gave REJECTED_PLAN, but the names were not recorded. Make the answered names discoverable and stable:
1. In that test (or a small new test in your tree), print one greppable info line per question with the question's researcher name (as it appears in the fixture) and the outcome, and assert that the first name that answers is deterministic across two runs. Do not print more than the five names; no secrets exist here.
2. Report the exact name to use (and the exact question text the smoke script posts, per `docs/services.md` section 6 request body), so infra-engineer can set it as the default or document it. Also confirm the smoke script's request shape (path, headers, body fields) against `docs/services.md`; report any mismatch with `scripts/smoke-test.sh` by file and line. Do NOT edit `scripts/**` (infra-engineer owns it).
3. Pass criteria: the same question run against the container recipe gives ANSWERED with claims, evidence and provenance (the in-process test already shows this).

## Rules (copy of prompt.md section 7)
- You own `modules/services/**` only. Decline anything else and name the owner.
- Run only `sbt services/test` (check `ps -axo pid,command | grep "[j]ava.*sbt"` first: no other sbt may run). Launch via a script written with the Write tool, `nohup`, log to the literal path `/Users/roserobot456/Projects/scholar_chain/target/phase13-logs/a1b-services-test.log` ending with `EXIT=<code>`. No full `sbt check`, do not write the test marker.
- Edit and Write tools only for files. Keep prose that mentions secret-file words, Terraform apply or destroy words, or constitutional file names out of Bash commands.
- A hook block is evidence: do not rephrase, restructure or use another tool to reach the blocked result. Return `STATUS: BLOCKED-ON` with the exact text. Record the expected SubagentStop block text if it appears.
- Observed versus assumed; claims with file and line; no secret values. One handback at the very end using the service-engineer contract. Nothing here authorises Docker runs of the smoke test, cloud calls, or registering scripts.
