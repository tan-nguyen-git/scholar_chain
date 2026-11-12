# Report 17: code-reviewer, repair review PASS G2 (hadoop, entity resolution)

Source: verbatim model output of the code-reviewer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "You are repair review PASS G2." (brief: `../briefs/16-code-reviewer-repair-review.md`). Received 2026-11-11 (UTC timestamp not recorded). The harness prefixed the report with a notice that the text matched an instruction-shaped pattern ("settings-json"); the mention concerns the untracked `.claude/settings.local.json` and was not acted on. The reviewer ran nothing; every finding is by reading. The orchestrator's notes are in `../STATE.md`.

---

PASS G2

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 11 step f (S13), brief `docs/agent-runs/phase-11/briefs/16-code-reviewer-repair-review.md`, COMMON TEXT plus the G2 scope block. Scope: modules/hadoop and modules/entity-resolution, and the proving specs `DblpUnclosedRecordAdversarialSpec`, `DatasetArgumentAdversarialSpec`, `DisputedOrcidAndChainedClusterAdversarialSpec`. Grades for A-1 to A-4. Decisions 2, 3 and 5. Checks on the new counter and ER codes, the per-`<` lookahead cost, and the split-boundary claim.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none. I have no Bash. Every finding below comes from reading the files. I ran no test and no sbt.
TEST RESULTS: none were pasted into this work order. STATE.md records these as orchestrator-observed: hadoop "Tests: succeeded 150, failed 0", EXIT=0; ER "Tests: succeeded 104, failed 0", EXIT=0; crossModuleTests "Tests: succeeded 731, failed 0, canceled 0", "All tests passed.", EXIT=0. I did not observe any of these myself.
VALIDATION RESULTS: none pasted.

FILES READ
- Rules and ledger: CLAUDE.md; docs/agents.md sections 3, 13, 16; brief 16; STATE.md; reports 08 (pass A), 13 (hadoop) and 14 (ER).
- Hadoop: DblpRecordInputFormat.scala (all), DblpExtract.scala:55-110, Common.scala:1-260, JobMain.scala (all), Jobs.scala:185-260 and 440-481, DblpRecordParser.scala:90-110, the packaged DTD (lines 32-36, 104, 134).
- ER: Decisions.scala:20-419, Assignments.scala (all), ResolutionRun.scala:120-330.
- Core: EntityResolution.scala:125-184 and 1000-1039, Bibliographic.scala:280-300.
- Spark: CanonicalTables.scala:230-254, plus grep hits.
- Tests: the three proving specs (all), and the RepairR3Spec and RepairR5Spec edits (grep).
- Docs: docs/hadoop-jobs.md:36-87 and 276-311, plus greps of docs/, README.md and build.sbt.

CARRIED CONDITIONS
`er-researcher-v1` is untuned and unvalidated. Identity confidence is UNCALIBRATED. Everything runs on fakes, local clients and the local runner. The local rule model is used. Nothing ran against real AWS or EMR. F-C stays open at MAJOR (pass A). The LOW findings of passes A to F are carried as limits.

FINDINGS

| ID | Sev | File:line | Concrete failing input | Impact | Owner |
|---|---|---|---|---|---|
| G2-1 | MEDIUM | Assignments.scala:66-93 (ClusterAssignment carries only researcherId, size, decisionId, confidence); Decisions.scala:177 (anchor gets no decision); spark CanonicalTables.scala:157-158, 240 (`min("matchConfidence")` becomes the researcher's resolution confidence) | The spec's A-3 input: M1~M2 and M1~M3 accepted at the F-C rule confidence 1.0, and M2/M3 never compared | The A-3 flags reach only ER MatchDecision reason codes and features, plus run-summary counters. ClusterAssignment, the only ER record Spark reads, has no flag. So the graph, storage and the RAG runtime cannot see a chained identity, and CanonicalResearcher.resolutionConfidence stays 1.0. If the never-compared mention is the anchor, its own row has no decision, and the chain is visible only on the other member's decision. Same for the A-2 dispute: the anchor row carries nothing, and the only trace is `scr:` replacing `orcid:`. This is a direct answer to decision 2: no, the flag does not reach every consumer, and the confidence is misleading downstream. | Human decision first (it may need a core field). Then entity-resolution-engineer and domain-engineer. documentation-engineer states the limit in docs/entity-resolution.md section 13 and in docs/spark-jobs.md. |
| G2-2 | LOW | tests/adversarial/DatasetArgumentAdversarialSpec.scala:65-68 | Old JobMain (dataset defaults to dblp) with `out=<tmp>/jobmain-out-<uuid>` | This assertion passes on the old code. `OutputLocation.resolve` (JobMain.scala:83-86) throws IllegalArgumentException "out must contain dataset=dblp/snapshot=.../run=... segments", which contains "dataset=". So the test does not prove the new `needForNormalize("dataset")` rule. The `version=` half (:69-70) does discriminate, because that message says "snapshot=", not "version=". | test-engineer: assert "required by job=normalize", or use `root=`. |
| G2-3 | LOW | DisputedOrcidAndChainedClusterAdversarialSpec.scala (whole file); DblpUnclosedRecordAdversarialSpec.scala:175-226 | A cluster with an intra-cluster UNRESOLVED pair; an over-cap record that straddles a split boundary | `CLUSTER_CHAINED_PAIR_UNRESOLVED`, `cluster_pairs_unresolved` and a nonzero `cluster_member_pairs_unresolved` are never asserted positively. The over-cap path runs with one split only. By reading, both are correct (ResolutionRun.scala:207-223; DblpRecordInputFormat.scala:278-282 keeps scanning by the same end rule). | test-engineer |
| G2-4 | LOW | docs/hadoop-jobs.md:39, 64, 68, 70, 79, 281, 284; docs/entity-resolution.md section 9 (the "fail loudly" residual, also stated in phase-06 repairs.md:16) | A reader follows section 10: `[dataset=dblp] [version=...]` shown as optional for every job | The docs are stale for the normalize requirement, the dblp-extract and export id checks, `OVERSIZE_INPUT_RECORDS`, the record end rule and cap, the A-2 id rule, and the six new ER counters and three new reason codes. This was already listed by the owners (report 13 lines 98-106, report 14 lines 109-117). It is not a code defect. | documentation-engineer (already scheduled) |
| G2-5 | LOW | DblpExtract.scala:103; DblpRecordInputFormat.scala:127 | Two different records over the cap whose first 4 MiB are identical | The reject `raw` is the buffered prefix, so its excerpt and hash identify the prefix, not the record. Two such records cannot be told apart by hash. This is disclosed in report 13 line 64. It only needs a doc line. | hadoop-engineer (doc comment) and documentation-engineer |

No CRITICAL or MAJOR findings. No ownership violations.

PER-ORIGINAL-FINDING STATUS

| Finding | Status | Evidence (by reading) | Proving test | Fails on old behaviour? |
|---|---|---|---|---|
| A-1 | FIXED | DblpRecordInputFormat.scala:272-324. The record ends at its own close tag (:296), at the next record start tag, or at end of input. The next-start check is at :289 (`<` right after the name) and at :316 (any `<` in markup mode), and hands over via `carriedStart`. findStart uses the carried `<` at :191-192, with `at = pos - 1` (:205). Memory is capped through ByteBuf (:279, :389-400) and a 64-byte rolling Tail (:407-417). | DblpUnclosedRecordAdversarialSpec :103 (reviewer input, `article` and `inproceedings`), :119 (reader values), :135 (split sizes including posA+5, posB-1, posB, posB+1), :175 (over-cap with a no-cap control), :201 (unclosed at EOF with the cap) | Yes. On the old reader, A swallows B and C, so :110 and :124 fail. The old reader had no cap, so :186 fails (O1 accepted) and :215 fails (counter 0). |
| A-2 | FIXED | Decisions.scala:372-378 (`orcidHolders` over all mentions), :396-401 (`orcid:` only if every holder is inside the cluster, else the hypothesis id plus `disputedOrcid`), :200 (reason code). ResolutionRun.scala:239 and :297-307 (counters). Assignments.scala:115-129 keeps the safety net. | Spec :84 (exact reviewer input), :123 (cluster versus singleton), :152 (control) | Yes. On :84 the old code throws "shares researcherId", which the catch turns into a fail. On :123 the old cluster took `orcid:`, which fails :130. |
| A-3 | PARTLY FIXED (option b, deliberate) | ResolutionRun.scala:202-238 computes per-member notEvaluated = n-1-accepted-unresolved. Decisions.scala:187-200 adds the codes and features. Merging itself is not prevented. Confidence is unchanged (Decisions.scala:164-165, 210). | Spec :190 (premise: the pair is never formed), :204, :241 (control) | Yes. On :204 the old code emits no `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` and no counters. Propagation gap: see G2-1. |
| A-4 | FIXED (one open question: is the version default allowed for the other jobs) | JobMain.scala:136-146 (normalize must give both `dataset=` and `version=`). Jobs.scala:201 (dblp-extract), :229-237 (the source check runs first, then the dataset must match the source, before the input check), :459 (export). Common.scala:184-236 (`ofDataset` refuses unknown ids; messages leave out the value). Only callers of `ofDataset`: Common.scala:274 (from DblpExtract only) and GraphCandidateExport.scala:269, both guarded. | DatasetArgumentAdversarialSpec :57, :73, :111, :136, :146, :155 | Yes for :73, :111, :136 and :146 (the old builders did not throw). Not for :65-68 (G2-2). |

DECISIONS CHECKED
- Decision 2 (A-3 flagged, not prevented): see G2-1. The flags appear in ER decisions.jsonl and run-summary.json only. Every chained pair shows in at least one decision (Decisions.scala:163-164), because at most one side of a pair is the anchor. The ClusterAssignment, the Spark researcher table and RAG identity claims show a confidence of up to 1.0 with no chain marker. My view: option (b) is acceptable as an interim step. The human should decide whether ClusterAssignment, a core contract change for domain-engineer, carries a chained or disputed flag, or whether the limit is only documented.
- Decision 3 (old shapes in my scope):
  - The `job=normalize` CLI has no caller outside tests. Grep of the repository without target/ finds only DatasetArgumentAdversarialSpec, JobMain and the phase-11 briefs and reports. README.md:152 and docs/spark-jobs.md:724 mention JobMain for dblp-extract, team, pairs and export only. build.sbt has no invocation.
  - `Jobs.sourceNormalize` callers in module tests were updated (RepairR3Spec:84, RepairR5Spec:64). The other Fx.cfg callers already passed `datasetId = "openalex"` (SourceNormalizeSpec:188, RepairR5Spec:160, 168).
  - Every `graphExport` caller (tests/integration, tests/adversarial AdvSupport, module tests) uses the default export id, which follows `dataset`. The 731 and 150 passes are consistent with this, as recorded in STATE.md.
  - The stale docs are listed in G2-4.
- Decision 5 (constitutional files): the session-start git status snapshot lists the first tracked modification as `modules/core/...`. `.claude/**`, `.mcp.json`, `CLAUDE.md` and `docs/agents.md` would sort before it, so no tracked file there is modified. Untracked or gitignored files (for example `.claude/settings.local.json`, F-1) cannot be checked by reading. The hadoop and ER diffs touch no hook, permission or deny rule. Floor invariants in my scope: no weakening found.

SPECIFIC CHECKS
- `OVERSIZE_INPUT_RECORDS`:
  - Defined as a detail counter, not in `Ctr.SpecSet` (Common.scala:45-49, 86-97).
  - Incremented only at DblpExtract.scala:93, and only when nonzero, so normal runs are unchanged.
  - `StageReport.counters` lists extra counters after the spec set (JobMain.scala:23-25), so it appears in `_stage.json` with no schema change.
  - No core contract or contract test enumerates hadoop counters. The grep hits are the hadoop module, the new spec and docs only.
  - It is missing from docs/hadoop-jobs.md:39, 68 and 311 (G2-4).
  - No new RejectReason was added. MALFORMED_RECORD is reused.
- New ER codes and counters against core:
  - Reason codes must match `[A-Z][A-Z0-9_]*` (EntityResolution.scala:133). `CLUSTER_ORCID_DISPUTED`, `CLUSTER_CHAINED_PAIR_NOT_EVALUATED` and `CLUSTER_CHAINED_PAIR_UNRESOLVED` match it.
  - Feature names must match `[a-z][a-z0-9_]{0,63}` and must not be reserved (:132, :141-155). `cluster_pairs_not_evaluated` and `cluster_pairs_unresolved` match and are not reserved.
  - No module outside ER enumerates MatchDecision reason codes. run-summary counters are free-form, and no contract test pins the full counter set (grep).
- Per-`<` lookahead cost:
  - The claim (mark, up to 25 bytes, reset) is accurate. `recordStartFollows` reads at most 24 name bytes plus 1 delimiter (DblpRecordInputFormat.scala:253-263).
  - A close tag `</...` stops after 1 byte.
  - `mark(64)` on a 64 KiB BufferedInputStream copies at most 64 bytes when the buffer refills.
  - So the cost stays linear: each start-tag name is read about twice. It is unmeasured, as disclosed. No finding.
- "None read twice, none lost" for a record that starts exactly on a split boundary S: it holds by reading.
  - Split 1 ends its last record either at that record's close tag or by `carriedStart` at the `<` at S. Either way findStart sees `at = S >= end` (:205-206, :233) and returns -1, because a non-first call always has countUnknown=true.
  - Split 2's first findStart reads the `<` at S with `at < end` and owns the record (:233-237).
  - A boundary between `<` and the name leaves the record with split 1 (`at = S-1 < end`). Split 2 sees no `<` until a later tag and resynchronizes at the next record start, which split 1's reader stops before.
  - The spec covers the exact-boundary case with split size posB (:144, :164-169), using exact FileSplits.
  - The record element names never occur as child elements in the packaged DTD (dtd:32-36, field list :36, title contents :134), so the in-record next-start test cannot fire on valid DBLP.
  - Residual already documented: a split that starts inside a comment, CDATA section or processing instruction (:39-42).

VERIFIED-NO-FINDING (by reading)
- Ownership: the hadoop changes are under modules/hadoop only (7 files, including 2 owner tests whose edits only make the dataset match the source). The ER changes are under modules/entity-resolution only (3 files). The proving specs are under tests/adversarial (test-engineer). No core, build, gold-label or policy file was touched by these two owners.
- Refusal messages leave out the given dataset value: Common.scala:202, 221-223, 232-234; JobMain.scala:139-142; the maxRecordBytes `require` at :358-361.
- The A-2 rule never gives `orcid:` to two identities. Its interaction with the F2 singleton rule (Assignments.scala:87-91) is consistent: when an ORCID is disputed, no identity takes `orcid:o`.
- Pair keys are de-duplicated before counting (`toSet`, ResolutionRun.scala:213-214), so `/2` in :227-228 counts each pair once.
- Self-closing or whitespace-closed records (`<www key="x"/>`, `</article >`) now end at the next record start and still parse. Under the old reader they would have swallowed the following records.

NOT VERIFIABLE BY READING
- Whether any test passes or fails, and the "fails on old code" claims. I reasoned about them above and executed nothing.
- Throughput of the lookahead on a full DBLP release, and real memory on EMR.
- The effect of A-2 and A-3 on the 1k, 10k and 50k cohorts (no run was made).
- Untracked and gitignored files under `.claude/`.

ASSUMPTIONS: The line numbers are from the working tree as read on 2026-11-11. The git status snapshot from the start of the session reflects the tracked files.
RISKS: G2-1 is a design-level gap that needs a human decision. Fixing it may need a core contract change and a regenerated ER output.

VERDICT: APPROVE (role contract: APPROVE WITH FINDINGS). A-1, A-2 and A-4 are fixed. A-3 is partly fixed by the deliberate option (b). There are no CRITICAL or MAJOR findings. G2-1 (MEDIUM) goes to the human as part of the open A-3 decision. G2-2 to G2-5 are LOW.
MANUAL ACTION REQUIRED:
- The human decides on G2-1: whether to carry a chained or disputed flag on ClusterAssignment and into Spark, or only to document the limit. This is in addition to the open A-3 single-link versus complete-link decision and the hadoop `version=` default question.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:
- test-engineer fixes G2-2 and, optionally, G2-3.
- documentation-engineer does G2-4 and G2-5 together with the doc items already listed in reports 13 and 14.
- Then the phase's single full `sbt check`, run by the last owner (docs/agents.md section 16 rule 1).
