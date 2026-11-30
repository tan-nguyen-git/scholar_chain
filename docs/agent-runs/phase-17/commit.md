# Phase 17 commit record

Assembled by the orchestrator, 2026-11-29. The human ratified on Nov 28, 2026 ("Approved", `human-decision.md`); that ratification predates the third clean-clone run and `1ea04e3`.

Push (OBSERVED, 2026-11-29): branch `phase-13` (50c94ec -> 7acdbf85b4b76f827cdec0f3a62d4c2e881e2dce) and tag `phase-17-final` (target 7acdbf8, same hash) were pushed to origin, a PRIVATE GitHub repository. Instructor access is not set up. Later on 2026-11-29 the branch was pushed again (7acdbf8 -> 6f15718, commit "record the push ... fix tag target wording"), and the human force-moved tag `phase-17-final` to 6f1571869450cea64f4d478f7d8ab28b7c6e0f63 locally and on origin (OBSERVED, `git ls-remote origin`: branch and tag both at that hash). The commit that records this follows the tag, so the tag sits one docs-only commit behind the branch head; read the head with `git rev-parse phase-13`.

Visibility (2026-11-29): the repository was private when first pushed. The human then changed it to PUBLIC (RELAYED, as the way to give the instructor access; no collaborator invite or instructor username recorded). OBSERVED: `gh repo view --json visibility` printed PUBLIC. The instructor has not confirmed access. No secret scan of the public repository was run; the secrets policy of CLAUDE.md is the only control stated.

Re-review (code-reviewer, 2026-11-29): APPROVE WITH FINDINGS on the post-second-review clean-checkout edits; numbers consistent, caveats present; findings F1 to F3 (stale push status, tag target, "HEAD" wording) routed to documentation-engineer; F4 (human addendum accepting the third run) is the human's to decide.

| Commit | Content | Notes |
|---|---|---|
| `8589c15` | Phase 17 documentation, release manifest (first version), review records | Docs only. The only green full check ran on `7c7e0b5` plus these docs (tree dirty): 3388 succeeded, 0 failed, 4 canceled |
| `7c3b067` | Manifest SHA, README status, `human-decision.md` draft | Docs only |
| `d404074` | `BoundedDoiEnrichmentIntegrationSpec` cancels when the git-ignored ORCID samples are absent | One test file, 17 insertions, no assertion changed. code-reviewer: APPROVE WITH FINDINGS |
| `7d9ef05` | Ratified human decision record | Records only |
| `1ea04e3` | 8 `datasetValidation` tests cancel when the git-ignored ORCID samples are absent | Four test files under `datasets/validation`, no assertion changed. code-reviewer: APPROVE WITH FINDINGS. The third fresh-clone check passed on this commit |
| final commit, tagged `phase-17-final` (local tag, not pushed; moved onto it on 2026-11-29, it earlier pointed at `7d9ef05`) | Clean-checkout result documented in README, manifest, final report, index, evaluation, demo script; `repairs.md`, `human-decision.md`, this file | Its own hash is not written here (a commit cannot contain its own hash): read it with `git rev-parse phase-17-final^{commit}` |

## Gates

- Full check (dirty tree, before `d404074`): exit 0, 3388 succeeded, 0 failed, 4 canceled. Log `target/phase17-logs/check.log`, sha256 `67ed6e80ada8ed87d09f9106cc4cb64fa697b1819ec7048710aede06bb37def0` (git-ignored).
- Clean-clone check 1 (`7c3b067`): FAILED, exit 5.
- Clean-clone check 2 (`d404074`): FAILED, exit 5, 8 `datasetValidation` failures, 56 canceled.
- Per `docs/agents.md` section 16 rule 1 the orchestrator stopped after the second failure; the human first chose to accept and document, then authorized a test repair and a third run as a logged override of rule 1 (relayed 2026-11-28/29).
- Clean-clone check 3 (`1ea04e3`): PASSED, `exit=0`, `tree=clean`, 3328 succeeded, 0 failed, 64 canceled, script tests 95/0/1, tfsec 0 high. Log `target/phase17-logs/cleancheck3.log`, sha256 `c8887e12db2e0325c3ad7c729b2e49ce83d35c31ef3273c2b41a207b47beccbe`. The clean-checkout gate is MET WITH CAVEATS: the 64 canceled tests include the ORCID sample checks and the ORCID DOI enrichment test, which run only where the git-ignored files exist. It was `scripts/check.sh` (one `sbt --batch check` inside), not a literal `sbt clean check`.
- Code reviews: two on the documentation (APPROVE WITH FINDINGS), one on the test fix (APPROVE WITH FINDINGS). The final documentation edits after the second clean-clone run were not re-reviewed.
- `.claude/.last-test-run` in the main tree is stale for the `d404074` test change. No agent wrote it. The human may run `sbt check` in their own terminal.

## Not done

D19 demo video, D20 cleanup inventory, push, instructor access, cloud gates (archived-plan comparison, bounded-pipeline rerun, cleanup rehearsal). Student name and university email: waived by the human, handle only.
