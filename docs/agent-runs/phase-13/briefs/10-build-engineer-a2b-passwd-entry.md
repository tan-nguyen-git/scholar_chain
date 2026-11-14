# Brief 10: build-engineer, step a2b (Phase 13): give the services image's runtime user an account entry

Work order: `docs/agent-runs/phase-13/prompt.md`, state and evidence: `docs/agent-runs/phase-13/STATE.md` (section "Local smoke rerun after a1c and a3d": READ IT FIRST), your earlier report `reports/02-build-engineer-a2-dockerfile-label.md`. Human decision (dialog, 2026-11-13): "Add passwd entry".

## Problem (observed by the orchestrator, inferred cause)
The services container (`scholarchain-services:local`, user `10001:10001` from `packaging/Dockerfile`) exits at start-up: `not started: [UNDERLYING_FAILURE] ... listStatus failed with IOException`, right after the log line `UserGroupInformation -- Hadoop login`. In the image `id -un` prints `id: cannot find name for user ID 10001`, `getent passwd 10001` and `getent group 10001` print nothing, and `stat -c %U:%G` prints `UNKNOWN:UNKNOWN`. Hadoop's `UserGroupInformation` login needs a user name for the process uid; with none, login fails (hypothesis, not proven: the loader hides the real exception text). `HADOOP_USER_NAME=...` did not help (observed). The image's `/etc/passwd` ends with `nobody:x:65534:65534:Kernel Overflow User:/:/sbin/nologin` and `/etc/group` ends with `nobody:x:65534:` (observed).

## Task (`packaging/Dockerfile` only, plus `build.sbt` only if the build truly needs it)
1. Add an account entry for uid 10001 and gid 10001 so the name resolves, WITHOUT installing a package and keeping the image minimal: a root `RUN` before `USER` that appends one line to the passwd file and one to the group file (for example user and group name `scholarchain`, home `/tmp` or `/nonexistent`, shell `/sbin/nologin`), no password, no login shell, no sudo. Keep the numeric `USER 10001:10001`, the base image pin (the single `FROM` line must stay as it is: `verifyLedger` reads it), the revision label and `ENTRYPOINT`. Update the comment that says no user-management package is installed so it states what is true.
2. Do not add credentials, ENV values, or ports. The home directory must be a path that exists and is not writable data storage (state your choice and why; Hadoop may want a writable home or tmp: check the options by reading, do not guess: report if you cannot decide, and say what you assume).
3. State what you expect to change and what you do not know (the cause is a hypothesis); list the exact commands to verify later and who runs them.

## Rules (copy of prompt.md section 7)
- You own `build.sbt`, `project/*`, `packaging/**`, `.scalafmt.conf`, `.gitignore`. Decline anything else and name the owner.
- **Do NOT run sbt or Docker in this step** (the orchestrator rebuilds with `package.sh` and reruns the smoke test after your report). Verify by reading. If you edit `build.sbt`, the format hook may refuse while another sbt runs: none runs now, but you must not start one; report an unconfirmed format.
- Edit and Write tools only for files. Keep Bash text free of secret-file words, Terraform apply or destroy words, constitutional file names, recursive-delete forms, and `$VAR` redirect targets.
- A hook block is evidence: do not rephrase, restructure or use another tool to reach the blocked result; return `STATUS: BLOCKED-ON` with the exact text.
- Observed versus assumed; claims with file and line; no secret values. One handback at the end using the build-engineer contract. Nothing here authorises Docker, sbt, cloud calls or registering scripts.
