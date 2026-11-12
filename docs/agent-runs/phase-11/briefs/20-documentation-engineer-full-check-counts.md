# Brief 20: documentation-engineer, record the full `sbt check` result in the docs (step g2)

Phase 11 (S19). Given by the orchestrator on 2026-11-11 after the one full `sbt check` passed (`reports/20-test-engineer-full-sbt-check.md`, log `target/phase11-logs/check.log`). Docs only, same rules as brief 18 (no sbt, no code or test edits, not `docs/agents.md`, `docs/agent-runs/**` or `docs/incidents/**`, `CLAUDE.md`, `.claude/**`, `.mcp.json`). Docs are not source, so this does not make the test marker stale.

---

Use the documentation-engineer agent. Update only statements that said the full check had not run, and the counts.

Facts you may use (re-read them in `target/phase11-logs/check.log` yourself and cite the lines): nine `Tests:` lines, all `failed 0`: L1272 1236, L1521 150, L1641 104, L1771 67, L2198 324 with `canceled 4`, L2469 249, L2690 79, L3761 738, L3813 43 (2990 succeeded, 4 canceled; the project mapping is inferred from the `build.sbt` run order, say so); 0 `[error]`, 0 `[warn]`, 0 `*** FAILED ***`; L3815 `markTestRun: wrote ...`; L3816 `Total time: 1611 s (0:26:51.0)`; L3818 `EXIT=0`. The Phase 10 full check was 2897 passed in 1418 s. The four canceled tests are AWS-tagged and nothing ran against real AWS.

Files: `docs/adversarial-testing.md` (section 3 test counts and every "full check has not run" sentence; the crossModuleTests count is now 738 = 731 + 7 from the targeted step e2 tests listed in `reports/18`; update the coverage matrix only where `reports/18` closed a "weak test" note), the Phase 11 status paragraphs you added to `docs/storage.md`, `docs/services.md`, `docs/runtime-agents.md`, `docs/hadoop-jobs.md`, `docs/entity-resolution.md`, `docs/spark-jobs.md`, and the Phase 11 status in `README.md`. Say in each status line that Phase 11 is still UNCOMMITTED and the human gate is open. Do not claim the review verdict is final: G1 and G2 were APPROVE WITH FINDINGS by reading and the post-review test tightening (`reports/18`) was not reviewed. Keep all residual limits; do not remove any. Check each relative link you add by reading. ONE final report at the end (same fields as before), listing every sentence you changed.
