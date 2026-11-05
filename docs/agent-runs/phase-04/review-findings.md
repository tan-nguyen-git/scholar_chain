# Phase 4 review findings

## CURRENT STATUS (orchestrator)

- Independent verdict: **S13 code-reviewer, APPROVE WITH FINDINGS** (read-only; it ran nothing and relied on the orchestrator's pasted `sbt check` summary; it did not read hooks, Java adapters, DblpRecordParser, SourceNormalizers, Ingestion.scala, ExactIdentifiers.scala, HadoopExportContractSpec or AdvSupport).
- The spec gate says APPROVE. APPROVE WITH FINDINGS stands only if the human accepts the findings below.
- Orchestrator ownership check after the review: nothing staged; no change under modules/spark, modules/entity-resolution, `.claude`, CLAUDE.md, docs/agents.md or .mcp.json; no ORCID payload in git status.

## UPDATE after round 2 (orchestrator): read this block first, it supersedes the status above

- Round 2 repairs landed (see `repairs.md`). Orchestrator `sbt -batch check` EXIT=0: core 399, hadoop 95, ER 11, spark 2, cross-module 102, dataset validation 43, 0 failed, 0 ignored.
- **Second independent verdict (fresh S13 invocation): APPROVE WITH FINDINGS.** Reviewer verified F1, F4, F5, F6, F-A, F10 fixed in code and found no weakened assertions. It ran nothing and saw only summaries of the sbt output and git state.
- Status of the first-round table below: F1, F4, F5, F6, F-A, F8, F9, F10 are REPAIRED (F9 agent-reported). F2, F7 accepted by recommendation, F3 awaiting the human. Do not read the table's OPEN markers as current.

### Third independent verdict (round 3, narrow): APPROVE WITH FINDINGS

- Reviewer verified by reading code: per-job `InputRules` (only J09 optional: pairs, topics, institutions), J02 year rule at all six year sites, structured absent-input storage (nothing parses the display key), F-R1 and F-R2 honestly documented in `docs/hadoop-jobs.md`. It ran nothing and did not read test diffs.
- Reviewer findings: (1) LOW `J.int` in `SourceNormalizers.scala:98` may now be dead code; (2) LOW no confirmed test pins that a whole JSON number year such as 2020.0 is accepted; (3) INFO the changed synthetic input in `ReducerAndInputRulesIntegrationSpec` was not seen.
- Orchestrator on (3): both new tests are untracked files, so no diff exists; the assertions at lines 118-200 were read directly and none was weakened; the shared-DOI input change leaves the pair-count assertion (`60 * 6`) intact. Items (1) and (2) are NOT fixed and are carried as low items (hadoop-engineer).
- Everything the human decided stays as decided: F-R1 Option A, F-R2 carried to the cluster check before S15, F3 awaits the human in `human-decision.md`.
- Ownership re-checked by the orchestrator after round 3: 0 staged files; 0 changes under `modules/spark`, `modules/entity-resolution`, `.claude`, `CLAUDE.md`, `docs/agents.md`, `.mcp.json`; no ORCID payload in `git status`. The only change outside the owners' module/test/docs trees is the `.gitignore` ORCID rule.

### New findings from the re-review

| # | Sev | Finding | Owner | Status |
|---|---|---|---|---|
| F-R1 | MEDIUM | F1 cannot tell a misspelled path from legitimately empty upstream output: with LazyOutputFormat, a batch where no work has an exact id leaves no `index` dir so J04 fails; all-rejected J01 leaves no `works`; no-team J07 leaves no `teams`. Fail-loud, not silent, but a false failure; round 2 narrowed the H-06 tolerance without saying so; docs do not mention it | hadoop-engineer; human decides fail-loud + document vs empty-marker dirs | OPEN, human decision |
| F-R2 | MEDIUM (assumed) | F5 publishes one counter per reducer (`MAX_GROUP_VALUES_R<task>`); Hadoop's default counter limit (120, unverified) could fail jobs at EMR-scale partition counts. Local runs use 3-4 partitions so tests cannot show it | hadoop-engineer; cluster check by deploy/experiment owner before S15 | OPEN |
| F-R3 | LOW | InputRules is job-agnostic: a required dir literally named `pairs`/`rejects`/etc. is tolerated when absent (counted in ABSENT_INPUTS); optional kinds not restricted per job; docs line ~49 slightly inexact | hadoop-engineer | OPEN |
| F-R4 | LOW | J02 normalizers (OpenAlex/Crossref/ORCID) still drop a non-numeric year silently; F4 covered DBLP only | hadoop-engineer; human decides whether to extend | OPEN |
| F-R5 | LOW | F8 `TOTAL_LAUNCHED_REDUCES` clause passes vacuously on the local runner (disclosed); spread not asserted for J03/J04; test title overstates | test-engineer | OPEN, cosmetic |
| F-R6 | LOW | docs: J09 counter list omits ABSENT_INPUTS; `InputRules.absentCount` splits on comma (API only) | documentation-engineer, hadoop-engineer | OPEN, minor |

Floor invariants: reviewer read current hook/settings files and saw no weakening; it had no diff, so "unchanged" rests on the orchestrator's `git status` (no change under `.claude`). `format-scala.sh` path defect remains open (constitutional).

## Findings (reviewer's, round 1, as reported)

| # | Sev | Finding | Owner | Status |
|---|---|---|---|---|
| F1 | MEDIUM | Absent/misspelled `in=` path yields a successful empty stage with no counter and nothing in `_stage.json` (Jobs.scala presentInputs, JobMain) | hadoop-engineer | OPEN. Proposed: ABSENT_INPUTS counter, record in `_stage.json`, fail unless optional |
| F2 | MEDIUM | Gate satisfied only for the human-reduced scope; J05/J06 (bounded blocking, max block size, fallback keys, MatchCandidate) absent; S3 prefixes only ASSUMED; core lacks DBLP ee/url/venue fields | human, domain-engineer | Deferral decided by human in this session; needs recording at the gate |
| F3 | MEDIUM | `CoauthorPairCandidate` gained positionA/positionB at schemaVersion 1 (breaking wire change, golden rewritten) | human, then domain-engineer | OPEN: ratify in place or bump to v2 |
| F4 | LOW-MED | Unparsable DBLP year silently becomes absent at J01; later J07 rejects the work without saying why | hadoop-engineer | OPEN |
| F5 | LOW | Reducers materialize whole key groups; J07 oversize check runs after the team is built; O(n^2) lookups; all pairs of one work on one reducer | hadoop-engineer | OPEN, not a defect at observed sizes (max real team 4) |
| F6 | LOW | `MISSING_KEY_RECORDS` counts legitimate works with no exact identifier in J03 (counter meaning differs from reject use) | hadoop-engineer | OPEN |
| F7 | LOW | `exact-v1` merges same-name, id-less authors (300 "Wei Zhang" -> one researcher). Deliberate; carries `identityPolicyVersion` | entity-resolution (Phase 5) | Accepted/documented |
| F-A | LOW | `SKIPPED_UNKNOWN_ELEMENT` counts child tags of unknown elements | hadoop-engineer / human | OPEN, decision needed |
| F8 | LOW | Reducer-count tests check configured count, not launched reducers or spread | test-engineer | OPEN |
| F9 | LOW | ORCID payload exclusion is only in local `.git/info/exclude`, not `.gitignore` | build-engineer / human | OPEN (carried from Phase 3) |
| F10 | LOW | Stale lines in docs/hadoop-jobs.md (lines ~43, ~233); "DEFECT H-0x" prefixes remain in test names; `format-scala.sh` path defect unresolved (constitutional) | documentation-engineer, test-engineer, factory-engineer | OPEN |

## Not yet obtained

- A fresh review after any further change. None of F1-F10 has been repaired since the verdict.
