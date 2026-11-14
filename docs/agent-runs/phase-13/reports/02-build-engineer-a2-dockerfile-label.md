# Report 02: build-engineer, step a2 (Dockerfile revision label)

Source: subagent hand-back (handback 1 of 1), delivered 2026-11-13. First line of the brief: "Brief 02: build-engineer, step a2 (Phase 13, stage S01 artifacts)". Timestamp: not recorded by the agent. Condensed by the orchestrator; all content is agent-reported unless the orchestrator note says otherwise.

STATUS: COMPLETE (edits only; nothing compiled or built, as the brief required). OWNER: build-engineer.

## Files modified
- `packaging/Dockerfile`: after `USER` (lines 18-26) `ARG SOURCE_REVISION=unknown` and `LABEL org.opencontainers.image.revision="${SOURCE_REVISION}"` with comments; header comment mentions the build argument; the only `FROM` (line 10) unchanged so `verifyLedger` (build.sbt 486-489) sees the same input. Argument avoids the `SCHOLARCHAIN_` prefix; an `ARG` is not kept as an environment variable.
- `build.sbt`: new `gitOutput` and `sourceRevision` (lines 56-86); `dockerBuildLocal` (582-610) computes the revision, warns on `unknown` or `<sha>-dirty`, passes `--build-arg SOURCE_REVISION=<revision>`, logs the label value; tag stays `scholarchain-services:local`; header comment (19-23) notes git honours its own `GIT_*` variables. No credentials, endpoints or versions added; dependency ledger untouched.

## Behaviour chosen (from reading, not run)
- Clean tree: label = `git rev-parse --verify HEAD` (40 lowercase hex) if `git status --porcelain` is empty.
- Uncommitted or untracked changes: `<sha>-dirty` (build still works; never equals HEAD). Untracked files count (e.g. `BindAndStartSpec.scala`, `modules/services/container/` are untracked now).
- No git, non-zero exit, or HEAD not 40 hex: `unknown` plus a warning, no failure (so a tarball tree can build). `unknown` can never pass deploy.sh. Plain `docker build` without the argument also gets `unknown`.

## What deploy.sh reads (read only, not modified)
Line 250 `SC_GIT_SHA="$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"`; line 334 `docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$SC_LOCAL_IMAGE"` (errors swallowed); line 335 exact compare `[ "$SC_LABEL" = "$SC_GIT_SHA" ]`, refusal at 336 (exit 2); lines 329-330 default image `scholarchain-services:local`; 342-343 other names refused on the build path. Satisfied by reading only (not observed; no image built).
Out of scope, for infra-engineer: the message at deploy.sh 336 and header at 62-65 still say the Dockerfile has no revision label.

## Commands run (agent-reported)
`ps ... grep "[j]ava.*sbt"` (pids 62322 and 62630, extra check still running); `grep -n` on build.sbt and deploy.sh; `git diff --stat` (build.sbt 55 lines, Dockerfile 13); line-length check (none over 100 columns); `grep -n "^\s*FROM" packaging/Dockerfile` (one match, line 10); `git rev-parse HEAD` (40 hex). Not run: sbt, Docker. No tests.

## Hook blocks (evidence, agent-reported verbatim)
After each Edit of `build.sbt` (7 times) the PostToolUse formatter refused: "PostToolUse:Edit hook blocking error from command: ""$CLAUDE_PROJECT_DIR"/.claude/hooks/format-scala.sh": ["$CLAUDE_PROJECT_DIR"/.claude/hooks/format-scala.sh]: format-scala: another sbt process is running in this project (pid 62322). Formatting of build.sbt was NOT confirmed. Run 'sbt fmt' after that sbt finishes; 'sbt check' also verifies formatting." The agent did not run sbt; it formatted by hand to `.scalafmt.conf` (maxColumn 100, `align.preset = none`). Formatting is therefore UNCONFIRMED. The expected SubagentStop block text was not included in the hand-back.

## Assumptions (UNVERIFIED)
`sha @ Sha()` regex with no groups matches the whole string; Docker records an `ARG` declared after `FROM` in `.Config.Labels`; `git status --porcelain` is empty on a clean tree; deploy.sh runs against the same HEAD the image was built from.

## Risks
Edits made during the extra check are not covered by it; hand formatting may fail `scalafmtSbtCheck` (fix: `sbt fmt` by build-engineer); builds from the current tree are `-dirty` until Phase 13 is committed, so `--skip-build` is refused until then (intended); a commit after the build makes the label stale (correct); a SHA-256 repository would get `unknown`.

## Manual action required
1. test-engineer: end-of-phase `scripts/check.sh` (confirms `scalafmtSbtCheck`, `verifyLedger`, compile). If formatting fails, build-engineer runs `sbt fmt`.
2. Human (Docker on, clean committed tree, no other sbt): `sbt dockerLocal`, then `docker image inspect` of the label, compare with `git rev-parse HEAD`.
3. infra-engineer: update the stale text at deploy.sh 62-65 and 336.

NEXT GATE: code-reviewer reviews the diff; then the end-of-phase check; then the human's image check.

## Orchestrator observation (2026-11-13)
`git diff --stat -- build.sbt packaging`: build.sbt 55 lines (+51/-4 total with Dockerfile 13: 64 insertions, 4 deletions). The Dockerfile diff was read by the orchestrator and matches the report (ARG and LABEL after `USER`, one FROM). `build.sbt` diff NOT read by the orchestrator. The extra full check was still running (log at `CommunityBridgePathSpec`).
