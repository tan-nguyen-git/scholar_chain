# Phase 1 review findings

No `code-reviewer` run over the Phase 1 diff has taken place. The only code-reviewer invocation was the pre-ratification fence probe (see `command-output.md`), which reviewed nothing.

The human gate is the review: the human reads the complete constitutional diff.

## Open observations from the orchestrator (not reviewer verdicts)

1. Formatter hook blocks loudly when no formatter exists. Until Phase 2 adds `build.sbt` and scalafmt, every Scala write reports an error. Matches the spec's "do not silently skip", but is noisy. Owner of any change: factory-engineer. Decision: pending, human.
2. Guard rule D8 blocked a `cp` into `docs/agent-runs/` because the source path contained `.claude/`. Probable false positive. Owner of any change: factory-engineer. Decision: pending, human.
3. `guard-write-scope.sh` is an extra hook beyond the spec's list. It depends on the hook input carrying an `agent_type` field, which is unverified.
4. Probe 1 of the spec names `feature-implementer`, which is not in the matrix. build-engineer is used instead.
5. All items marked UNVERIFIED in `docs/agents.md` section 14 are open: MCP package names, version pins and entry points, the AWS read-only variable, the `description` key in `.mcp.json`, whole-server MCP grants in infra-engineer's frontmatter, permission rule glob syntax, and scalafmt invocations.
