# Report 13: hadoop-engineer, repair of A-1 and A-4 (step d5, hadoop)

Source: verbatim model output of the hadoop-engineer subagent, assembled by the orchestrator. Handback number 1 of 1. Work order first line: "Use the hadoop-engineer agent. You own `modules/hadoop/**` only." (brief: `../briefs/13-hadoop-engineer-a1-a4.md`). Received 2026-11-11 (UTC timestamp not recorded). The orchestrator's check of the central claims is in `../STATE.md`.

---

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: Phase 11 step d5, brief /Users/roserobot456/Projects/scholar_chain/docs/agent-runs/phase-11/briefs/13-hadoop-engineer-a1-a4.md. I repaired A-1 (MAJOR, DBLP record reader) and A-4 (MEDIUM, dataset and source provenance). I worked only in modules/hadoop. I did not write the proving tests; those are for test-engineer.

FILES CREATED:
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/hadoop-repair.sh (launch script)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/hadoop-repair.log (final run)
- /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/hadoop-repair-run1.log (copy of the first run's log, kept as evidence)

FILES MODIFIED (`git diff --stat -- modules/hadoop` after run 1: 7 files, 274 insertions, 53 deletions; afterwards I made one more small edit to Jobs.scala, see below):
- modules/hadoop/src/main/scala/scholarchain/hadoop/extract/DblpRecordInputFormat.scala (A-1)
- modules/hadoop/src/main/scala/scholarchain/hadoop/extract/DblpExtract.scala (A-1: handles the over-cap marker)
- modules/hadoop/src/main/scala/scholarchain/hadoop/common/Common.scala (A-1: new counter `Ctr.OversizeInputRecord`; A-4: `SourceTypes`)
- modules/hadoop/src/main/scala/scholarchain/hadoop/runtime/Jobs.scala (A-4: argument checks)
- modules/hadoop/src/main/scala/scholarchain/hadoop/runtime/JobMain.scala (A-4: `dataset=` and `version=` required for normalize, plus scaladoc)
- modules/hadoop/src/test/scala/scholarchain/hadoop/RepairR3Spec.scala (existing test edited, see below)
- modules/hadoop/src/test/scala/scholarchain/hadoop/RepairR5Spec.scala (existing test edited, see below)

COMMANDS RUN:
- `ps -axo pid,command | grep "[j]ava.*sbt"`: printed `none` before each run and after each run.
- `nohup /bin/zsh .../target/phase11-logs/hadoop-repair.sh > /Users/roserobot456/Projects/scholar_chain/target/phase11-logs/hadoop-repair.log 2>&1 &`. The script runs `sbt --batch "hadoop/scalafmtCheck" "hadoop/Test/scalafmtCheck" "hadoop/test"` and then `echo "EXIT=$?"`. I ran it twice, one after the other; a single sbt ran each time.
- I polled each run with an until-loop. I read the logs with grep and tail. I ran `git status --short modules/hadoop` and `git diff --stat -- modules/hadoop`.
- The PostToolUse formatter hook (`hadoop/scalafmtOnly`) ran on each edit. It refused once, while Jobs.scala briefly had an unclosed brace in the middle of an edit: "scalafmt: ... Jobs.scala:478: error: [dialect scala3] `}` expected but `end of file` found ... Formatting was NOT confirmed." I fixed the brace in the next edit. Every later edit formatted without error.

TEST RESULTS:
- Run 1 (log copied to hadoop-repair-run1.log): "Total number of tests run: 150", "Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0", "All tests passed.", `EXIT=0`. The log had one compiler warning, caused by my code (Jobs.scala:229, tuple pattern narrowing). I fixed it.
- Run 2 (final, hadoop-repair.log), observed:
  - Both scalafmtCheck tasks printed `[success]` (lines 7 and 8).
  - Line 256: "Total number of tests run: 150".
  - Line 257: "Suites: completed 15, aborted 0".
  - Line 258: "Tests: succeeded 150, failed 0, canceled 0, ignored 0, pending 0".
  - Line 259: "All tests passed."
  - `EXIT=0`.
  - grep counts: `[error]` 0, "isn't formatted properly" 0, `[warn]` 0.
- I added no new tests, so the count of 150 is the existing hadoop suite. I did not see the Phase 10 hadoop baseline in this session, so I did not compare against it.
- SubagentStop: I had not seen the stale-marker block text when I wrote this report. If it appears when I stop, it is the expected rule 16.6 block. I did not run the full `sbt check` and did not write the marker.

VALIDATION RESULTS:
- A-1 and A-4 behaviour is NOT verified by any executed test. No existing test covers an unclosed record in the middle of a file, an over-cap record, a multi-split unclosed record, or the A-4 argument refusals. My correctness claims below come from reading and reasoning about the code. The existing 150 tests show only that the current behaviour (sample determinism, split tests, reject format, counters) is unchanged.
- No core contract change. The existing reject reason MALFORMED_RECORD is reused.

A-1 design (record byte cap, reject reason, split independence):
- When a record ends: at the first of three points.
  1. Its own matching `</tag>`.
  2. The next record start tag: `<` followed by a `RecordTags` name and a delimiter (space, `>`, `\n`, `\r`, `\t`, `/`). This is the same lexical test `findStart` uses. It is checked at every `<` in markup mode, including the byte right after the record's name.
  3. End of input (truncated input is still kept, as before).
- Unclosed record:
  - In case 2 the record is unclosed. Its bytes, without the next start tag, are handed out as one value.
  - The parser (`Header + value + Footer`) then meets a mismatched `</dblp>`, so the value becomes exactly one MALFORMED_RECORD reject. The existing format and counters apply: INPUT_RECORDS +1, REJECTED_RECORDS +1, REJECT_MALFORMED_RECORD +1.
  - The consumed `<` of the next record is handed to the next `findStart` through a `carriedStart` flag, with the offset `pos - 1`, so the next record is read normally.
  - In the reviewer's input, A should therefore give 1 reject and B and C should be accepted, with INPUT_RECORDS = 3. This is by reasoning, not executed.
- Byte cap: `DblpRecordReader.DefaultMaxRecordBytes` = 4 MiB (4194304 bytes).
  - The configuration key `scholarchain.dblp.maxRecordBytes` overrides it. Allowed range is 64 bytes to 1 GiB; a value out of range fails the task with a message that names the key.
  - The key exists so test-engineer can test the cap with small inputs.
  - Buffering stops at the cap. The `ByteBuf` array never grows past the cap. Suffix tests (close tag, comment, CDATA, processing-instruction ends) now use a fixed 64-byte rolling `Tail`, so the reader keeps scanning to the same end rule with no buffering past the cap.
- Over-cap record:
  - It is handed out as one marker value: `"\u0000scholarchain:record-over-byte-cap:" + <cap> + ":" + <first cap bytes>`.
  - `DblpExtractLogic` turns it into one MALFORMED_RECORD reject with the detail "IllegalArgumentException: record exceeds the <cap>-byte cap of one DBLP record; read on to its end without buffering; the excerpt is its first bytes". The reject's raw text is the buffered prefix; the excerpt and hash come from the core `fromRaw`.
  - It also adds 1 to a NEW detail counter, `OVERSIZE_INPUT_RECORDS` (`Ctr.OversizeInputRecord`).
  - No new reject reason was added.
- Split independence:
  - A record belongs to the split that holds its start `<`. That was unchanged.
  - The reader that owns an unclosed or over-cap record stops at exactly the start tag where any later split's `findStart` resynchronizes: the first `<name delimiter` of a record tag. That split's first scan runs with `countUnknown = false` and skips the rest of the unclosed record.
  - So each record is read by exactly one split, none twice and none lost, including when the unclosed record straddles a split boundary.
  - Gap counting (`SKIPPED_UNKNOWN_ELEMENT`) is unchanged: the gap after an unclosed record is empty.
- Known exception, still documented in the class comment: a split that starts inside a comment, CDATA section or processing instruction cannot know that. DBLP does not use these constructs.
- I rewrote the class scaladoc. The old claim "No record is split across mappers and none is read twice" now states the full rule and its basis.

A-4 argument rules and every changed caller:
- `SourceTypes` (Common.scala):
  - `Known` lists the known ids: dblp, openalex, orcid, crossref, semantic-scholar, arxiv.
  - `lookup(id): Either[String, SourceType]`.
  - `ofDataset` is now total over known ids only. An unknown id throws IllegalArgumentException with the allowed ids. Before, an unknown id was mapped to DBLP.
  - New `requireDataset(argument, id, expectedSource, context)` and `requireKnown(argument, id, context)`. Their messages name the argument (`dataset=` or `exportDataset=`), the job or source, and the allowed ids. They do not repeat the given value.
- `Jobs.sourceNormalize`:
  - The `source=` check runs first. Then the dataset id must be the id of that source: openalex for openalex, crossref for crossref, orcid for orcid.
  - Both checks now run BEFORE the input-presence check (argument errors fail first).
- `Jobs.dblpExtract`: requires `dataset=dblp` (it would have the same defect: `dataset=openalex` or `openAlex` mislabelled DBLP records). The check runs before the input check.
- `Jobs.graphExport`: requires a known `exportDatasetId`. `ExportManifests.write` derives the source type from it.
- `JobMain`: `job=normalize` now needs `dataset=` and `version=` and has no default. The error is "missing argument dataset=... (required by job=normalize; dataset ids: openalex, crossref, orcid, matching source=)", and the same for `version=`. The other jobs keep their defaults.
- Callers of `ofDataset` and their status:
  - `Build.sourceRef` (Common.scala), reached only from DblpExtract logic: now strict, guarded by the `Jobs.dblpExtract` check.
  - `ExportManifests.write` (GraphCandidateExport.scala:269): now strict, guarded by the `Jobs.graphExport` check. Its code is unchanged.
  - `NormCtx.ref` (SourceNormalizers.scala) does not call `ofDataset`: it uses the normalizer's own source type with `cfg.datasetId`. Its consistency is enforced in `Jobs.sourceNormalize`. Its code is unchanged.

Existing tests I edited (both because argument checks now run before the input check, and the test config had dataset dblp with source openalex):
1. RepairR3Spec, test "F1: a missing or misspelled required input fails J01, J02, J03, J04, J07, J08 and J09". The J02 call now passes `c.copy(datasetId = "openalex")`. Without that, it would fail with the new dataset refusal (IllegalArgumentException) instead of the expected "required input absent" IllegalStateException. Intent unchanged.
2. RepairR5Spec, test "F-R3: an absent directory named pairs or rejects fails every job that does not list it". Same change for the same reason.

No existing test calls `JobMain job=normalize`, so no test failed by design for the missing `dataset=`. The JobMain dblp-extract tests (RepairR3Spec "F1: _stage.json lists...", OutputPathsSpec) still use the defaults and pass. No golden or expected-output file changed.

Docs sections that must change (for documentation-engineer; I did not edit docs):
- /Users/roserobot456/Projects/scholar_chain/docs/hadoop-jobs.md
  - line 39: add the detail counter `OVERSIZE_INPUT_RECORDS`.
  - line 64: J01 input format: the record end rule (own close tag, next record start tag, end of input) and the 4 MiB cap with the key `scholarchain.dblp.maxRecordBytes`.
  - line 68: J01 counters: add `OVERSIZE_INPUT_RECORDS`.
  - line 70: MALFORMED_RECORD conditions: add the unclosed record (ended at the next start tag) and the over-cap record.
  - J02 section near lines 80-87: the dataset must match the source.
  - lines 281 and 284: the JobMain shape. `dataset=` and `version=` are required for normalize; dblp-extract accepts only `dataset=dblp`; export needs a known `exportDataset`; unknown ids are refused.
  - line 311: counter list.
- No core contract or core documentation change is needed.

ASSUMPTIONS:
- That an unclosed record wrapped by the parser always fails to parse (a mismatched `</dblp>`), so it becomes MALFORMED_RECORD. I read this from `parseRecord` (Header + record + Footer). It was not executed.
- That 4 MiB exceeds any real DBLP record. Records with thousands of authors are estimated at a few hundred KiB. Not measured against a full release.
- That the dataset id of each normalize source is exactly the source name. This follows the `Known` table.

RISKS:
- None of the new behaviour is covered by an executed test yet. That covers both A-1 modes (single split and multi split), the over-cap path, the carried `<`, and the A-4 refusals.
- Reading cost: every `<` inside a record now triggers a mark, a peek of up to 25 bytes, and a reset. The performance impact on a full DBLP release is not measured.
- The extract job still defaults `version=2026-11-01`, and so do team, pairs, exact-index, exact-join, blocking, reblock and candidates. A defaulted snapshot can still be wrong for another DBLP release. I kept this under the brief ("keep the extract job's existing behaviour") because the dataset default `dblp` is correct for J01. Whether the version must also be required for extract is a decision for the orchestrator or the human.
- The downstream jobs (exact-index, exact-join, team, pairs, J05, J06) accept any segment-safe dataset id, for example `linkage`, because they do not use `ofDataset`. That is unchanged and intended for linkage.
- Logic classes called directly (unit tests, not through `Jobs.*`) bypass the boundary checks. `DblpExtractLogic` with an unknown dataset id now throws (strict `ofDataset`) instead of producing DBLP.
- `OVERSIZE_INPUT_RECORDS` and the new configuration key are additions to the J01 output and configuration contract.
- A split that starts inside a comment, CDATA section or processing instruction is still a documented resynchronization limit.
- Tests under tests/** were not read or run. Cross-module or adversarial tests that call `sourceNormalize` with a dataset id that does not match the source, or `JobMain job=normalize` without `dataset=` or `version=`, will now fail (expected by design). test-engineer's rerun will show them.

MANUAL ACTION REQUIRED: None from me. Decision needed from the orchestrator or human: whether `version=` should also be required for dblp-extract and the downstream jobs (see RISKS).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:
- test-engineer writes the proving tests:
  - A-1, single split and multi split: the reviewer's A/B/C input gives 1 MALFORMED_RECORD reject, 2 accepted, INPUT_RECORDS = 3, with identical results across several `maxSplit` values, including a split boundary inside A.
  - Over-cap with a small `scholarchain.dblp.maxRecordBytes`: 1 reject, `OVERSIZE_INPUT_RECORDS` = 1, and the next record accepted.
  - A-4 argument tests: normalize without `dataset=` or `version=`, mismatched source and dataset, unknown or misspelled ids for dblp-extract and for export.
- Then a fresh code-reviewer pass over this diff, documentation-engineer for the docs/hadoop-jobs.md sections above, and the single full `sbt check` at the end of the phase.
