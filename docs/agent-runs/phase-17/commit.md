# Phase 17 commit record

Assembled by the orchestrator, 2026-11-29. The human has not yet written the ratification statement in `human-decision.md`.

| Commit | Content | Notes |
|---|---|---|
| `8589c15` | Phase 17 documentation, release manifest (first version), review records | Docs only. The only green full check ran on `7c7e0b5` plus these docs (tree dirty): 3388 succeeded, 0 failed, 4 canceled |
| `7c3b067` | Manifest SHA, README status, `human-decision.md` draft | Docs only |
| `d404074` | `BoundedDoiEnrichmentIntegrationSpec` cancels when the git-ignored ORCID samples are absent | One test file, 17 insertions, no assertion changed. code-reviewer: APPROVE WITH FINDINGS |
| final commit, tagged `phase-17-final` (local tag, not pushed) | Clean-checkout result documented in README, manifest, final report, index, evaluation, demo script; `repairs.md`, `human-decision.md`, this file | Its own hash is not written here (a commit cannot contain its own hash): read it with `git rev-parse phase-17-final^{commit}` |

## Gates

- Full check (dirty tree, before `d404074`): exit 0, 3388 succeeded, 0 failed, 4 canceled. Log `target/phase17-logs/check.log`, sha256 `67ed6e80ada8ed87d09f9106cc4cb64fa697b1819ec7048710aede06bb37def0` (git-ignored).
- Clean-clone check 1 (`7c3b067`): FAILED, exit 5.
- Clean-clone check 2 (`d404074`): FAILED, exit 5, 8 `datasetValidation` failures, 56 canceled.
- Per `docs/agents.md` section 16 rule 1 there was no third run. Human decision (relayed 2026-11-29): accept and document. The clean-checkout gate is NOT MET.
- Code reviews: two on the documentation (APPROVE WITH FINDINGS), one on the test fix (APPROVE WITH FINDINGS). The final documentation edits after the second clean-clone run were not re-reviewed.
- `.claude/.last-test-run` in the main tree is stale for the `d404074` test change. No agent wrote it. The human may run `sbt check` in their own terminal.

## Not done

D19 demo video, D20 cleanup inventory, push, instructor access, cloud gates (archived-plan comparison, bounded-pipeline rerun, cleanup rehearsal). Student name and university email: waived by the human, handle only.
