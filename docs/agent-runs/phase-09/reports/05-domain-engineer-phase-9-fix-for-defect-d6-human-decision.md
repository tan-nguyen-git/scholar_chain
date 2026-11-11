# Report 05: domain-engineer

Source: final SubagentHandback report of subagent run, verbatim, assembled by the orchestrator (2026-11-11). Model output, not a human statement. Reports in this run: 1 handback(s) from this run; the last is shown.

Timestamp (UTC): 2026-11-11T14:53:39.938Z

---

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: Phase 9 fix for defect D6 (human decision 11). In `ClaimVerification.expectedStatus`, a passing EVIDENCE_EXISTS check on its own no longer counts as support. Only `modules/core/**` was touched.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-core-fix.sh (the launch script; it is under target/ and is not a source file)

FILES MODIFIED (all four files are new in Phase 9 and not yet committed, except Fixtures.scala, which was already modified):
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/main/scala/scholarchain/core/model/RuntimeAgents.scala: the rule change, a new `isSubstantive` helper, and an updated scaladoc on ClaimVerification.
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/Fixtures.scala: `verification1` gets one more check, `ClaimCheck(PathHop, Passed, Some(pathEvidence.evidenceId), "the collaboration is a hop of the path evidence")`, placed between its EVIDENCE_EXISTS and TIME_WINDOW checks.
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/resources/golden/v1/VerificationReport.json: the same PATH_HOP check is added to results[1].checks. This is the only golden that changed.
- /Users/roserobot456/Projects/scholar_chain/modules/core/src/test/scala/scholarchain/core/RuntimeAgentContractSpec.scala: updated and new feature tests (listed below).

RULE CHANGE (exact):
```scala
def isSubstantive(check: ClaimCheck): Boolean =
  check != null && check.kind != null && check.kind != ClaimCheckKind.EvidenceExists

def expectedStatus(checks: Vector[ClaimCheck]): VerificationStatus = {
  val cs = Option(checks).getOrElse(Vector.empty).filter(_ != null)
  val outcomes = cs.map(_.outcome)
  val supported = cs.exists(c => isSubstantive(c) && c.outcome == CheckOutcome.Passed)
  if (outcomes.isEmpty) VerificationStatus.NotChecked
  else if (outcomes.contains(CheckOutcome.Conflicted)) VerificationStatus.Contradicted
  else if (!supported) VerificationStatus.Unsupported
  else if (outcomes.forall(_ == CheckOutcome.Passed)) VerificationStatus.Verified
  else VerificationStatus.PartiallySupported
}
```
- Checks in this order: no checks gives NOT_CHECKED; any CONFLICTED check gives CONTRADICTED; no passing substantive check gives UNSUPPORTED; every check passing gives VERIFIED; anything else gives PARTIALLY_SUPPORTED.
- Breaking for behaviour, additive for the wire. No field, enum or schema version changed, and `isSubstantive` is a new public helper. But the derived status changes in two cases:
  - Checks that are all passing EVIDENCE_EXISTS were VERIFIED and are now UNSUPPORTED.
  - Passing EVIDENCE_EXISTS plus only failed substantive checks were PARTIALLY_SUPPORTED and are now UNSUPPORTED.
- The validator re-derives the status. So a stored or in-flight record with the old status in either case is now refused on read with an INVARIANT error.
- `permittedActions` is unchanged and still consistent. UNSUPPORTED allows LABELLED or REMOVED, so an exists-only claim can no longer be KEPT or WEAKENED. PARTIALLY_SUPPORTED now always has at least one passing substantive check, so WEAKENED stays meaningful.
- `ClaimVerification.create` and `VerificationReport.againstBundle` needed no code change. Both are covered by the tests below.

WHY THE GOLDEN CHANGED: before the fix, fixture `verification1` passed only EVIDENCE_EXISTS and failed TIME_WINDOW. That is the defect itself: under the new rule it would be UNSUPPORTED, and its WEAKENED action would be refused. I kept it as the PARTIALLY_SUPPORTED example by adding a passing PATH_HOP check, so the wire output of VerificationReport genuinely changed by one check element. QueryAudit.json is unchanged, because its verificationCounts still read VERIFIED 1, PARTIALLY_SUPPORTED 1, UNSUPPORTED 1.

TESTS (RuntimeAgentContractSpec):
- Updated "the verification status is derived from the checks": the VERIFIED case is now exists + COAUTHOR_COUNT passing, and the PARTIAL case is now exists + PATH_HOP passing + TEAM_SIZE failing.
- Updated "a report is checked against the bundle it names": the `passOnAbsent` case gets a passing COAUTHOR_COUNT check so it is still a VERIFIED/KEPT record. It still produces 2 INVARIANT errors from againstBundle.
- New "a claim whose only passing checks are EVIDENCE_EXISTS is UNSUPPORTED (decision 11)" covers:
  - exists-only (one ID or two) gives UNSUPPORTED;
  - exists + failing NUMERIC_VALUE gives UNSUPPORTED;
  - exists + passing PATH_HOP gives VERIFIED;
  - exists + passing PATH_HOP + failing TIME_WINDOW gives PARTIALLY_SUPPORTED;
  - one failed and one passed exists + passing PATH_HOP gives PARTIALLY_SUPPORTED;
  - exists + conflicted BRIDGE_SCORE gives CONTRADICTED;
  - `isSubstantive` is false only for EVIDENCE_EXISTS.
- New "an exists-only claim is created UNSUPPORTED and may not be kept or weakened" covers:
  - `create` with LABELLED or REMOVED succeeds as UNSUPPORTED, and with KEPT or WEAKENED it fails;
  - a forged PARTIALLY_SUPPORTED status, or VERIFIED/KEPT, is refused with INVARIANT;
  - a report holding that claim validates, and `againstBundle` returns no errors;
  - statusCounts gives UNSUPPORTED 2 and PARTIALLY_SUPPORTED 0.

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"` returned nothing, so no sbt was running.
- `nohup bash /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/run-core-fix.sh`, which runs `sbt --batch "core/test" "core/scalafmtCheck" "core/Test/scalafmtCheck"` and logs to /Users/roserobot456/Projects/scholar_chain/target/phase9-logs/core-fix.log.
- Polled the log until its EXIT line, then grepped it.

TEST RESULTS (observed in core-fix.log):
```
[info] Total number of tests run: 1151
[info] Suites: completed 14, aborted 0
[info] Tests: succeeded 1151, failed 0, canceled 0, ignored 0, pending 0
[info] All tests passed.
[info] - a claim whose only passing checks are EVIDENCE_EXISTS is UNSUPPORTED (decision 11) (0 milliseconds)
[info] - an exists-only claim is created UNSUPPORTED and may not be kept or weakened (1 millisecond)
[info] - VerificationReport: serializes exactly to the frozen golden file (2 milliseconds)
EXIT=0
```

VALIDATION RESULTS (observed):
- core/scalafmtCheck: "Checking 1 Scala sources ... [success]".
- core/Test/scalafmtCheck: "Checking 2 Scala sources ... [success]".
- `grep -c "isn't formatted properly"` on the log returned 0.
- I did not run a full `sbt check`, as the work order says.

ASSUMPTIONS:
- An all-EVIDENCE_EXISTS-passing claim with no substantive check at all should be UNSUPPORTED. I took this from the "exists-only -> UNSUPPORTED" case in the work order.
- A failed EVIDENCE_EXISTS next to a passing substantive check stays PARTIALLY_SUPPORTED, as before.

RISKS / DOWNSTREAM IMPACT (from grepping; I edited none of these):
- rag, main code:
  - modules/rag/.../runtime/ClaimVerifier.scala:409-416 calls `expectedStatus`, and its `case _ => Labelled` fallback already gives a permitted action for the new UNSUPPORTED cases. So it builds valid records with no change, but exists-only claims that it used to KEEP are now LABELLED. Its line-48 doc comment and the `passed.nonEmpty` branch of PARTIALLY_SUPPORTED (line 413) should be re-read by rag-engineer.
  - AnswerComposer.scala:115 (the "[PARTIALLY SUPPORTED]" label) and :166 (the uncertainty note when not all claims are VERIFIED) may now see more UNSUPPORTED claims. This overlaps with D7 (evidence IDs dropped from a labelled unsupported numeric claim).
  - CollaborationWorkflow.scala:296-297 filters on Verified or PartiallySupported, so claims that are now UNSUPPORTED drop out of that set.
  - AnswerSynthesis.scala references ClaimVerification and VerificationStatus. I did not inspect it in detail.
- rag, tests:
  - ClaimVerifierSpec.scala:168 and :184 expect PartiallySupported. They should still hold if their drafts include a passing COAUTHOR_COUNT assertion, but I have not run them.
  - The ClaimVerifierSpec and CollaborationWorkflowSpec expectations of Verified (lines 48, 67, 170 and others) break if any of those claims rely on existence checks alone.
- tests/ (test-engineer):
  - tests/adversarial/ClaimVerificationAdversarialSpec.scala:145 expects PartiallySupported for the "= 30" tampering case. That holds only if the claim keeps a passing substantive check.
  - The D6 failure the cross-module suite exposed (a semantic-only number) should now get UNSUPPORTED from core.
  - Also check RuntimeEndToEndSpec.scala:33 and :63, Benchmark.scala:180, and RuntimeInjectionSpec.scala:250-297 for any claim that was VERIFIED through existence checks alone.
- I ran none of the rag or crossModuleTests suites, so their status is unobserved.
- Records persisted with the old status in the two changed cases would fail to decode. None are known outside test fixtures.

MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none. Next, rag-engineer should handle the D6 ripple listed above, then test-engineer should rerun `crossModuleTests/test`.
BLOCKED-ON EVIDENCE: none. A SubagentStop block for the stale test marker is expected under rule 16.6, because only `core/test` ran.
NEXT GATE: rag-engineer runs `sbt rag/test` against the new rule, then code-reviewer (S13) reviews this change, then the phase's single full `sbt check`.
