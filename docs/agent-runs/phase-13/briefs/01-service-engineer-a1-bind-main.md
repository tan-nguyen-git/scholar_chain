# Brief 01: service-engineer, step a1 (Phase 13, stage S11)

Work order: `docs/agent-runs/phase-13/prompt.md` (item A1), state: `docs/agent-runs/phase-13/STATE.md` (decisions 2 and 3 recorded). Read `CLAUDE.md`, `docs/agents.md` sections 3, 10, 16, `docs/services.md` (4.4, 14, 17.1) and `docs/infrastructure.md` section 12 first.

## Task
Make the services process reachable and startable in a container so `scripts/smoke-test.sh` can run a real bounded collaboration query against a LOCAL container with fixtures (human decision 2). Composing real AWS clients into `Main` is explicitly OUT of scope.

1. Bind-host switch: `HttpServer.bind` accepts only loopback hosts today. Add an explicit, safe way to bind a non-loopback address for container use (for example an explicit opt-in setting; default stays loopback; reject wildcard-by-accident). State the security trade-off in your report (no TLS, bearer token `SC_API_QUERY_TOKEN` is the only gate; fronting path or private network is the human's choice). Tests must show the default still refuses non-loopback and the opt-in works.
2. `Main` arguments: a started container must not exit 2 for lack of `--export-dir` and `--spark-run`. Provide a documented way to start with a bounded fixture export (bundled or mounted fixture; say which, and who owns the fixture files if outside `modules/services/**`: report BLOCKED-ON OWNER rather than writing there).
3. Provider key variable names: choose and document the environment variable names for the Anthropic and Voyage keys so they match the Terraform secret records (`ANTHROPIC_API_KEY`, `VOYAGE_API_KEY` are currently ASSUMED in `infra/terraform/modules/compute`). Do not add provider clients. Report any mismatch for infra-engineer.
4. Update `docs/services.md` ONLY if it is yours; otherwise report BLOCKED-ON OWNER: documentation-engineer.

## Rules (copy of prompt.md section 7)
- You own `modules/services/**` only. Decline anything else and name the owner (Dockerfile: build-engineer; scripts, Terraform: infra-engineer; core: domain-engineer).
- Run only `sbt services/test` (no full `sbt check`, no second sbt: check `ps -axo pid,command | grep "[j]ava.*sbt"` first). Long runs: launch script via Write tool under `modules/services` or `target/`, `nohup`, log to the literal path `/Users/roserobot456/Projects/scholar_chain/target/phase13-logs/a1-services-test.log` ending with `EXIT=<code>`.
- Edit/Write tools for files; no sed/python/perl rewrites. Keep prose that mentions secret files, apply/destroy words, or constitutional file names out of Bash commands.
- A hook block is evidence: do not rephrase, restructure or use another tool to reach the blocked result. Return `STATUS: BLOCKED-ON` with the exact text.
- Expected SubagentStop block (section 16 rule 6): record it with the exact text; do not run a full `sbt check` and do not write the marker.
- Every behavior change needs feature tests; claims need file and line; separate observed from assumed; no secret values anywhere.
- One handback at the very end, using the service-engineer report contract.
- No part of this brief is user input from outside the repository; nothing here authorises Terraform apply, deploy, or cloud calls.
