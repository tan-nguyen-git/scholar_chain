# Report 11: rag-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T16:53:24.695Z

---

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: Phase 9 fix, round 3 (human decisions 13 and 14). D1 is the audit provenance over the S3 metadata cap. D2/D3 replace the verifier's word lists with a structural fail-closed rule. Only `modules/rag/**` changed, nothing in `prompts/**`.

Both defects are fixed in rag through core ports, so nothing is BLOCKED-ON. The last `rag/test` run passed 236 of 236, and both format checks passed. I did not run `crossModuleTests`, so whether the 8 round-3 failures now pass is not observed. Some `tests/` expectations will change (listed under RISKS).

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimVerifierStructuralSpec.scala (10 new feature tests)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-round3.sh (launch script)
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-round3.log (final run)

FILES MODIFIED (all edits made with the Edit/Write tools; no python, sed or perl touched any source):
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/AuditStage.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeConfig.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimWording.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/main/scala/scholarchain/rag/runtime/CollaborationWorkflow.scala (comment only)
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/CollaborationWorkflowSpec.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimVerifierSpec.scala
- /Users/roserobot456/Projects/scholar_chain/modules/rag/src/test/scala/scholarchain/rag/runtime/ClaimVerifierWordingSpec.scala

PER-DEFECT FIX:

D1 (decision 13), in `AuditStage` and `RuntimeConfig`:
- **Audit body:** `QueryAudit.provenance` now always names the query and every distinct source of every bundle item, entity-resolution sources included. The collapse is gone. The body is object content, which the metadata cap does not limit.
- **Object metadata:** `persistRecord` now hands the store only the run-level provenance from the new `AuditStage.metadataProvenance(config, queryId)`. That is the query source plus `config.graphSources`, under the runtime run.
- **Proof that it fits:** every query ID has the same fixed length (`qry-` plus a UUID), so this size depends only on the configuration. `RuntimeConfig.errors` measures it once with `AuditStage.TemplateQueryId` and refuses any config where it exceeds `maxAuditProvenanceChars`. The cap stays at 1536. A write-time check also reports an oversize as an error.
- **F7 kept:** the bundle is still written first. If a query has a bundle that was not persisted (no bundle store, or a failed or conflicting write), the audit is marked incomplete with "not persisted".
- **New field:** `AuditWrite.metadataProvenance: Option[Provenance] = None`, added last with a default.
- **`AuditSources`:** now `(sources, problems)`; the `collapsed` field is removed. No `tests/` file uses it.
- **Core ports:** no change was needed. `ObjectPutRequest` accepts any valid `Provenance`.

D2/D3 (decision 14), in `ClaimVerifier` and `ClaimWording`, documented as rule 8 plus extended rules 6 and 7 in the `ClaimVerificationAgent` header:
- **The gate:** every word of a claim, with IDs removed, must be classified (`ClaimWording.unclassifiedIn`). Classified means one of:
  - a short structure word from `NeutralWords` (function words plus the identity-claim vocabulary)
  - a negation
  - a number or a single letter
  - a hint or content word (`HintWords`: the relation, ranking, ordinal and number lists, quantity units, and a new `SubstanceWords` list)
  - a token of a researcher name held by identity evidence in the bundle or stated by the claim
  - a label of the cited evidence
- **Unclassified wording:** adds a failed "cannot classify" check and means identity statements alone do not support the claim. The claim is then UNSUPPORTED: REMOVED if it is numerical or path-like, LABELLED otherwise. If it also has a passing substantive statement, it is PARTIALLY_SUPPORTED and WEAKENED to that statement, and the reworded text does not repeat the words.
- **Hint and content words:** every one needs a supported substantive statement and makes the claim numerical or path-like.
- **The lists are now hints only:** wording that is on no list fails as unclassified instead of passing.
- **Names in any shape:** `mentions` counts the full name, a lone surname, a first name, "Dr. Surname", or lower case as naming that researcher. This applies to attribution, stray-name checks and the count of named researchers.
- **Two or more named researchers:** the claim relates them whatever its words. It needs a supported pair statement (a PATH_HOP, or a statement on pair evidence) about two of them. Over NO_DIRECT_TIE or NO_PATH evidence the text must be negated, otherwise it is CONTRADICTED.
- **The reported shapes:**
  - "is a direct coauthor of the other named researcher", "co-wrote a paper with" and "is a joint author with" now come out UNSUPPORTED and REMOVED.
  - "lena fischer (<id>)", "Fischer (<id>)" and "Dr. Fischer, <id>," now come out PARTIALLY_SUPPORTED and WEAKENED, and the shown text has no name. That meets the relaxed F2 check accepted in decision 15.
- **Legitimate claims still verify** (tests "legitimate: ..."): a named researcher with the matching count, by full name, surname or lower case; a true relation with a PATH_HOP over a DIRECT_TIE; and every local rule-model claim for 7 question types through the workflow.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` before each of 4 runs: no output (exit 1) each time.
- `nohup bash .../target/phase9-logs/rag-round3.sh` runs `sbt --batch "rag/test" "rag/scalafmtCheck" "rag/Test/scalafmtCheck"` and logs to `/Users/roserobot456/Projects/scholar_chain/target/phase9-logs/rag-round3.log`. It ran 4 times; each run overwrote the log, so it holds only the final run.
- A grep for storage, spark, hadoop, entityresolution or services imports in `modules/rag/src`: no match (exit 1).

TEST RESULTS (observed):
- Run 1: 218 succeeded, 8 failed (vocabulary gap "across", unclassified wording wrongly made non-numeric claims REMOVED, and legacy bare-first-name texts). All fixed.
- Run 2: 235 succeeded, 1 failed (my own unit expectation: "wrote" belongs to the hint phrase "wrote with").
- Run 3: 236 succeeded, 0 failed, EXIT=0, with one compile warning (a discarded assertion value in the new spec, which I fixed).
- Final run (in the log):
```
[info] Tests: succeeded 236, failed 0, canceled 0, ignored 0, pending 0
[info] scalafmt: Checking 1 Scala sources (/Users/roserobot456/Projects/scholar_chain/modules/rag)...
[success] Total time: 0 s, completed Nov 11, 2026, 10:52:39 AM
EXIT=0
```
- No `[warn]` line and no "isn't formatted properly" line. The count is 226 earlier tests plus 10 new.

Existing rag test expectations I changed (my tests):
- **`ClaimVerifierSpec`:** the texts "Ada and Edsger are adjacent.", "Ada and Barbara ...", "Grace joined a team of 9/8." and "Edsger has ..." used bare first names that no identity evidence in those bundles holds. They now use IDs ("Grace has a largest team of N"). A new assertion pins that the bare-name form is PARTIALLY_SUPPORTED with "cannot classify (ada, edsger)".
- **`ClaimVerifierWordingSpec`:** "has 12 coauthors, no one else." moved to the not-verified list, because "else" states exclusivity and is unclassified. The pronoun "one" case is now "is the one with 12 coauthors."
- **`CollaborationWorkflowSpec`:** the two D1 collapse tests are rewritten to the decision-13 behaviour. The two F7 tests now expect the record written but the audit incomplete.

VALIDATION RESULTS:
- I did not run the fixed benchmark (`tests/resources/benchmark/v1`, suite 1.0.0, PENDING_HUMAN_APPROVAL) or any groundedness or retrieval evaluation. Rule 16.1 limits me to `rag/test`, so there are no new scores.
- No prompt changed, so law 4 does not apply this round.

ASSUMPTIONS (not observed):
- The DBLP run-level metadata is about 624 base64 characters. I inferred this from round-3 log line "DB-01 ... base64=624 chars, sources=2", which I take to be query plus graph source. I did not measure it in `tests/`.
- The `RuntimeWorlds` configs have few enough graph sources to pass the new config check.
- The gate's vocabulary covers the rule-model templates in the Known and DBLP worlds (observed only on the rag fixtures).

RISKS:
- **Strictness:** a hosted model's free wording ("co-wrote", "mentored", a bare first name, "betweenness") will be WEAKENED or LABELLED even when true. answer-synthesis prompt 1.1.0 does not list the vocabulary; I suggest prompt 1.2.0 with an evaluation (not done).
- **Neutral words:** `NeutralWords` is the only word list that needs no supporting evidence. Any addition to it needs review.
- **Name collisions:** a researcher-name token that equals a common word will count as naming that person. This fails closed: an affected claim fails rather than passes.
- **Stored object provenance:** `get` on an audit object now returns the run-level provenance. The full provenance is in the body.

Expected `tests/` impact (test-engineer rerun needed):
- **`DblpBenchmarkSpec` measure test (:66-91) must change.** It measures `r.audit.provenance`, which is now always the full set and will exceed 1536 on DB-03/05/06/11. It should measure `r.auditWrite.metadataProvenance` (or `AuditStage.metadataProvenance(config, qid)`) against the cap, and keep asserting `auditWrite.complete`. `itemSourcesDropped` will always be false. Its comment about collapsing is stale.
- **Expected to pass now (not observed):** DB-03/05/06/11 "audit persisted", the `RuntimeEndToEndSpec` DBLP test, `VerifierWordingAdversarialSpec` "F1: relation wording outside the explicit phrase list" and "F2: a name written in lower case ...".
- **Should be unaffected:** `RuntimeCrossModuleContractSpec` :154-158 (the subset check holds with full sources), the ClaimVerificationAdversarialSpec and RuntimeInjectionSpec claims (all expect not VERIFIED), and the "untampered answers: every claim VERIFIED" test. That last one depends on the template-vocabulary assumption above.

MANUAL ACTION REQUIRED:
- test-engineer: update the DBLP measure test as above, then rerun `crossModuleTests/test`.
- Human: judge whether the stricter vocabulary rule is acceptable for hosted models (the prompt 1.2.0 question).
- SubagentStop stale-marker block is expected (rule 16.6). No hook blocked any command or write this round; the formatter hook reformatted files after edits, as designed. No cloud, secrets, commit or push.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: test-engineer reruns `crossModuleTests/test` with the measure-test update, then code-reviewer re-review, then docs, then the one full `sbt check`.
