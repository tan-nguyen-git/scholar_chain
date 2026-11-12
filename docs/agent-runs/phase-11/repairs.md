# Phase 11 repairs

Assembled by the orchestrator on 2026-11-11 from the repair reports `reports/09` to `reports/14`, the proving-test reports `reports/15` and `reports/18`, `STATE.md` and the logs excerpted in `command-output.md`. One section per repair. Each owner fixed only its own artifacts and ran only `sbt <project>/test`; **no owner wrote the test that proves its own repair** (test-engineer did, in step e). All repairs were made after human decision 13 (2026-11-11, "Yes, all MAJOR+MEDIUM (Recommended)"); the repair round count is one (decision 6 allows two before escalation). "Orchestrator observed" means a log or file read by the orchestrator; "agent-reported" means only the agent's report says so.

Rerun evidence common to all sections: the one full `sbt check`, `target/phase11-logs/check.log`, `EXIT=0`, nine `Tests:` lines all `failed 0` (2990 succeeded, 4 canceled AWS-tagged), 1611 s, marker written 22:45 (orchestrator observed, `command-output.md` step i). The repair review (G1, G2) re-read the diff by reading only.

## R1. Core configuration value echo (D1, D-1, E1; D2 as a consequence)
- **Finding, owner:** a rejected configuration value was repeated in the error message (`Validation.scala:155` and several config sites). domain-engineer (D2's pass-through is in services).
- **Change (agent-reported, diff stat observed: 2 files, 227 insertions, 25 deletions):** config-layer helpers in `ScholarChainConfig.scala` replace the shared rules for config validation; messages name the key and the rule, never the value; library exception text is no longer forwarded; 12 further messages made value-free beyond the brief. Shared `Rules.*` unchanged (record validators still echo values, not a config path). No schema, key name, version or golden changed. Report `reports/09`, brief `briefs/09-...`.
- **Proof, who wrote it:** 8 new core feature tests in `ConfigSpec.scala` (written by the owner, a module test, brief rule: module tests belong to the owner; the cross-module proof is by test-engineer): `ConfigOmissionAdversarialSpec` :58, :73, :166 failed in step a (`crossmodule-step-a.log`) and pass in step e (observed). Rerun: `core-repair.log` 1236 pass, `EXIT=0` (orchestrator observed).

## R2. Storage index spec, load count, resource names (B1, B2, D3)
- **Owner:** storage-engineer. Report `reports/10`, brief `briefs/10-...`.
- **Change (diff stat observed: 9 files, 170 insertions, 27 deletions):** B1 spec key now `graph/v1/vector-index/bucket=<vector bucket>/<index name>/index-spec.json` (BREAKING for specs stored under the old key; no fallback, on purpose), a spec conflict is an error except when only provenance differs (deliberate narrowing, human decision 15); B2 every table's row count is checked before the first put; D3 `LogicalResourceName.require` throws `IllegalArgumentException` (value not repeated) in the Neptune, local graph, serving-table, 8 operational store and S3 Vectors constructors. One existing test edited for a signature change (`S3ObjectStoreSpec` line 230).
- **Proof:** `VectorSpecLoadCountResourceNameAdversarialSpec` (B1 3 + 1, B2 3, D3 2; test-engineer, step e and e2). `storage-repair.log` 324 pass, 4 canceled, `EXIT=0` (observed).

## R3. rag client-facing gaps, budget omission, answer rule (D4, C1, C2, C3)
- **Owner:** rag-engineer. Report `reports/11`, brief `briefs/11-...`.
- **Change (diff stat observed: 6 files, 128 insertions, 21 deletions, none under `prompts/`):** gap texts become fixed phrases with the error kind code (`<QUERY> failed: <KIND>`, `<index>: vector query failed: <KIND>`, embedder `(RETRYABLE|FINAL)`); C2 appends "N evidence items exceed the context budget" to the gaps and writes `metricVersions["evidenceOmittedForContextBudget"]`; C3 (human decision 11) ANSWERED needs a shown substantive sentence, else `ABSTAINED_EVIDENCE` with a fixed message; no core type changed. No existing test edited.
- **Proof:** `ClientGapRedactionAdversarialSpec` (2), `AnswerRuleAndBudgetAdversarialSpec` (C2 1, C3 2 + 2 in e2), step-a test `S3VectorsThrottleAdversarialSpec` :294 failed and now passes. `rag-repair.log` 249 pass (the same count as before, so no existing rag test covered the new behaviour), `EXIT=0` (observed).

## R4. services Pekko logging and idempotency fingerprint (D-3, D-4)
- **Owner:** service-engineer. Report `reports/12`, brief `briefs/12-...`.
- **Change (diff stat observed: 3 files, 40 insertions, 9 deletions):** five Pekko keys set off (`illegal-header-warnings`, `error-logging-verbosity`, server and shared parsing, plus explicit `log-unencrypted-network-bytes = off`); `QueryRequest(question, mode)` and the fingerprint over the normalized request (`mode` default filled in, constraints absent, null and `{}` equal). Chosen after the agent read Pekko HTTP 1.3.0 `reference.conf` and `javap` output (agent-reported). No existing test edited.
- **Proof:** `PekkoHeaderLoggingAdversarialSpec` (2; the control puts Pekko's defaults back and observed the header value logged), `IdempotencyFingerprintAdversarialSpec` (2). `services-repair.log` 79 pass (unchanged count), `EXIT=0` (observed).

## R5. hadoop record reader and dataset provenance (A-1, A-4)
- **Owner:** hadoop-engineer. Report `reports/13`, brief `briefs/13-...`.
- **Change (diff stat observed: 7 files, 276 insertions, 53 deletions):** a record ends at its own close tag, the next record start tag, or end of input; hard cap 4 MiB (key `scholarchain.dblp.maxRecordBytes`); an unclosed or over-cap record is one MALFORMED_RECORD reject and a new counter `OVERSIZE_INPUT_RECORDS` (an addition to the J01 output contract); `normalize` requires `dataset=` and `version=` and a dataset matching `source=`; unknown dataset ids refused; `dblp-extract` requires `dataset=dblp`; two existing tests edited (`RepairR3Spec`, `RepairR5Spec`) only to give the OpenAlex source a matching dataset id.
- **Proof:** `DblpUnclosedRecordAdversarialSpec` (5 + 1), `DatasetArgumentAdversarialSpec` (7 + 1). `hadoop-repair.log` 150 pass (unchanged count), `EXIT=0` (observed, second of two sequential runs; the first is `hadoop-repair-run1.log`).

## R6. entity-resolution disputed ORCID and chained members (A-2, A-3)
- **Owner:** entity-resolution-engineer. Report `reports/14`, brief `briefs/14-...`.
- **Change (diff stat observed: 3 files, 143 insertions, 14 deletions):** a merged cluster takes `orcid:<o>` only if every mention asserting o is inside it, otherwise the hypothesis id plus `CLUSTER_ORCID_DISPUTED`; chained members are flagged (`CLUSTER_CHAINED_PAIR_NOT_EVALUATED`, `CLUSTER_CHAINED_PAIR_UNRESOLVED`, features, six counters), not prevented (option b, so no accept or reject outcome changes and no policy change on the untuned `er-researcher-v1`). No existing test edited.
- **Proof:** `DisputedOrcidAndChainedClusterAdversarialSpec` (7 + 2 in e2). `er-repair.log` 104 pass (unchanged count), `EXIT=0` (observed).

## R7. Proving tests and the tightening (test-engineer; steps e1 and e2)
- **Report `reports/15` and `reports/18`, briefs `briefs/15-...` and `briefs/17-...`.** 38 proving tests in step e (`crossmodule-step-e.log` 731 pass, `EXIT=0`, observed), then 7 further tests and strengthened assertions in step e2 (`crossmodule-step-e2.log` 47 of 47 targeted tests pass; the first run had one failure in the agent's own invalid test input, fixed). The five step-a failures pass without any expectation changed. `LoggingRedactionAdversarialSpec` expectations were changed in step e (E5/E6: `>= 200` to `shouldBe 503` from the documented rule M5, a fixed sleep to a bounded poll); the reviewer G1 judged the 503 expectation derived, not fitted.
- **Not proven by execution:** the "fails on the old code" claim for every proving test except the five step-a tests and the D-3 control.

## R8. Documentation (documentation-engineer, steps g and g2)
- Reports `reports/19` and `reports/21` (the latter when it returns), briefs `briefs/18-...` and `briefs/20-...`. Docs only; `git status` shows no code edit by the documentation-engineer (observed). The docs diff has not been reviewed by a code-reviewer.

## Not repaired (recorded limits)
See `review-findings.md` sections 2 and 3, in particular F-1 (human), G2-1, G1-1, F-C, A-3 prevention, the `version=` default, B3-B10, C4-C6, D-5 to D-7, F-8.

## Process episodes for the human (rule 16.4, recorded, not judged)
- The orchestrator started the six first-round review passes without a reply to its question box, because the main-session Stop hook blocked repeatedly on the stale marker and the passes were read-only and already decided (decision 5); it said so in `STATE.md`.
- Hook blocks seen by agents: formatter-hook "another sbt process is running" refusals while a development sbt ran (test-engineer), one formatter refusal on an unclosed brace mid-edit (hadoop-engineer) and one on an unclosed comment (test-engineer, step a); each cleared by finishing the edit and formatting with `scalafmtOnly`. The main-session Stop hook blocked on the stale marker every turn from step a until the full check (expected, rule 16.6; no agent worked around it).
- The orchestrator ran `cd` into `target/phase11-logs` in one Bash call (working directory persisted) and assembled `command-output.md` with a log-copying shell script it wrote itself (`build-command-output.sh`).
