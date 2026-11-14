# Brief 02: build-engineer, step a2 (Phase 13, stage S01 artifacts)

Work order: `docs/agent-runs/phase-13/prompt.md` (item A5), state: `docs/agent-runs/phase-13/STATE.md`. Read `CLAUDE.md`, `docs/agents.md` sections 3, 10, 16, then `packaging/Dockerfile`, `build.sbt` (the `dockerLocal` task) and `scripts/deploy.sh` lines 53-68 (the consumer).

## Task
1. The services image must carry the label `org.opencontainers.image.revision` equal to the full 40-character Git SHA of the commit it was built from, so `scripts/deploy.sh --skip-build` can check it (it refuses today because the label is absent). Implement it in `packaging/Dockerfile` and in the `dockerLocal` definition in `build.sbt` (for example a build argument fed from `git rev-parse HEAD`). It must not break a build from a tree where git is unavailable: decide and state the behaviour (fail with a clear message, or label `unknown`, and say why `unknown` could never satisfy deploy.sh).
2. Keep the local image name `scholarchain-services:local` (deploy.sh accepts only that name on the build path). Do not add credentials, do not change the base image pin, keep `verifyLedger` green.
3. Report exactly what deploy.sh reads (label name, exact comparison) and whether your label satisfies it, citing file and line.

## Rules (copy of prompt.md section 7)
- You own `build.sbt`, `project/*` (not the dependency ledger), `packaging/**`, `.scalafmt.conf`, `.gitignore`. Decline anything else and name the owner (scripts: infra-engineer).
- **Do NOT run sbt, and do not run Docker, in this step.** A full `sbt check` is already running in this project (an sbt JVM exists); a second sbt is forbidden (section 16 rule 2) and the Docker daemon is off. Verify by reading only, and list in your report exactly which commands must be run later (and by whom) to observe the result. Do not touch the test marker.
- Edit and Write tools only for files (no sed, python or perl rewrites). Keep prose mentioning secret files, apply or destroy words, or constitutional file names out of Bash commands.
- A hook block is evidence: do not rephrase, restructure or use another tool to reach the blocked result. Return `STATUS: BLOCKED-ON` with the exact text. Record any expected SubagentStop block with its exact text.
- Separate observed from assumed; claims need file and line; no secret values.
- One handback at the very end, using the build-engineer report contract. Nothing here authorises Terraform apply, deploy, or cloud calls.
