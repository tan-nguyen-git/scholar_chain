# Hadoop job contracts (Phase 4, stage S04)

Written 2026-11-04 and refreshed twice the same day (Phase 4 input rules, year handling, group counters; then per-job optional inputs, the empty-upstream limitation, J02 year rule, counter-count risk) by documentation-engineer (stage S19) against repository HEAD `f45ea43` plus the uncommitted Phase 4 working tree (`modules/hadoop`, `modules/core` `Ingestion.scala` and `ExactIdentifiers.scala`). The working tree was not committed when this was written, so the code described here can still change. Every statement below was read from code or test source. Nothing in this file is a replayed command or a measured result, and `sbt` was not run by the author. Where a statement could not be confirmed from code it is marked UNVERIFIED.

Spec reference: `../scholar_chain_spec.md` lines 2192-2245 (job chain and "document every mapper and reducer contract").

## 1. Status of the nine jobs

| Job | Class and logic | Status |
|---|---|---|
| J01 DblpExtractJob | `Jobs.dblpExtract`, `DblpExtractLogic`, `DblpCohortExtractLogic` | Implemented, map-only |
| J02 SourceNormalizeJob | `Jobs.sourceNormalize`; OpenAlex, Crossref and ORCID only | Implemented, map-only. arXiv, Semantic Scholar, OpenCitations and PWC normalizers do not exist |
| J03 ExactIdentifierIndexJob | `ExactIndexMapper`, `ExactIndexReducer` | Implemented, MapReduce |
| J04 ExactIdentifierJoinJob | `ExactJoinMapper`, `ExactJoinReducer` | Implemented, MapReduce |
| J05 BlockingKeyJob | none | DEFERRED to Phase 5. The match policy and the `MatchCandidate` shape belong to entity-resolution-engineer. No class exists in `modules/hadoop` |
| J06 CandidateJoinJob | none | DEFERRED to Phase 5, same reason. No class exists |
| J07 PublicationTeamJob | `TeamMapper`, `TeamReducer` | Implemented, MapReduce |
| J08 CoauthorPairExpansionJob | `PairMapper`, `PairReducer` | Implemented, MapReduce |
| J09 GraphCandidateExportJob | `ExportMapper`, `ExportReducer`, `ExportManifests` | Implemented, MapReduce. It does not take match decisions as input, because J05 and J06 do not exist |

Source: `modules/hadoop/src/main/scala/scholarchain/hadoop/runtime/Jobs.scala` (its header comment reads "Job definitions J01 to J04 and J07 to J09").

## 2. Properties shared by every job

All verified in `Jobs.scala` (`build`), `Common.scala` and `Runtime.scala`.

- API: Hadoop new `mapreduce` API. Mapper and reducer logic classes are named in the job configuration and run through thin adapters (`OffsetMapperAdapter`, `KvMapperAdapter`, `ReducerAdapter`).
- Shuffle types: map output key and value are both `Text`. Final output key and value are both `Text`.
- Combiner: none. `Jobs.scala` never calls `setCombinerClass`.
- Codec: Gzip (`GzipCodec`) for the map output (`mapreduce.map.output.compress`) and for the job output (`FileOutputFormat.setCompressOutput`).
- Output files: named outputs go through `MultipleOutputs` as `<output name>/part-<m|r>-NNNNN.gz` below the job output directory (comment on `MosEmitter`). `LazyOutputFormat` means a task that writes nothing leaves no file, so a stage with no records of some kind leaves no directory for it. J09 is the exception: its reducer writes gzip part files directly (section 12).
- Output format of intermediate stages: tab-separated `key<TAB>value` text lines (`TextOutputFormat`). Downstream jobs read them with `KeyValueTextInputFormat`. A `null` key writes the value only (rejects, matches, conflicts, pairs of J08 use a key; see per job).
- Shared state: none. Each task builds its own logic instance from the class name in the configuration. `ExportReducer` holds per-task instance state only.
- Reducer value order: the `ReduceLogic` trait comment says "values are the group's values in no defined order; sort before use". Reducers sort before using values.
- Reject output: every reject is a core `RejectedRecord` JSON line (schema in `modules/core/.../model/Ingestion.scala`) written to the named output `rejects`, with provenance (source, pipeline run id, transformation id and version).
- Reject reasons available (`RejectReason`): `MALFORMED_RECORD`, `UNSUPPORTED_RECORD_TYPE`, `MISSING_KEY`, `MISSING_REQUIRED_FIELD`, `MALFORMED_IDENTIFIER`, `INVALID_VALUE`, `SCHEMA_FAILURE`, `OVERSIZE_TEAM`.
- Counters: Hadoop counter group `ScholarChain` (`Ctr.Group`). The spec set is `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `DUPLICATE_RECORDS`, `CONFLICT_RECORDS`, `OVERSIZE_BLOCK_RECORDS`, `OVERSIZE_AUTHOR_TEAMS`, `EMITTED_PAIRS`, `MISSING_KEY_RECORDS`, `SCHEMA_FAILURE_RECORDS`. Every `RejectSink.reject` also increments `REJECTED_RECORDS` and `REJECT_<REASON>` (for example `REJECT_MALFORMED_RECORD`), and `MISSING_KEY_RECORDS` or `SCHEMA_FAILURE_RECORDS` for those two reasons. Detail counters: `ABSENT_INPUTS`, `YEAR_UNPARSABLE`, `WORKS_WITHOUT_EXACT_ID`, `LARGE_GROUP_RECORDS`, `MAX_GROUP_VALUES`, `EXPECTED_PAIRS`, `IDENTIFIER_ASSERTIONS_REJECTED`, `SKIPPED_OTHER_SOURCE_RECORDS`, `SKIPPED_OTHER_SNAPSHOT_RECORDS`, `TEAMS_WITHOUT_PAIRS`, `SUPERSEDED_RECORDS`, `SKIPPED_UNKNOWN_ELEMENT`, `DOI_ALTERNATES_DROPPED`, `UNSUPPORTED_ENCODING_FILES`, and `EXPORT_<FAMILY>` (J09). `OVERSIZE_BLOCK_RECORDS` is defined but nothing increments it, because blocking (J05) is deferred.
- Provenance: every record carries a `Provenance` built by `Build.provenance` (source references, run id, transformation id such as `hadoop.dblp-extract`, transformation version, optional code version).
- Run configuration (`RunConfig`, keys prefixed `scholarchain.`): dataset id, dataset version, pipeline run id, code version, transformation version, identity policy version (default `exact-v1`), large-team threshold (default 30), max team size (default 500), partitions (default 4), team sources (default `DBLP`), input root, export dataset id and version.

## 3. Reducer counts, partitioners and paths

- Reducer count: `cfg.partitions` for every reduce job (J03, J04, J07, J08, J09); 0 for the map-only jobs (J01, J02). The CLI (`JobMain`) default is `partitions=4`. The tests use 3 (`Fx.cfg` default and `PipelineIntegrationSpec`; its test "J03 and J04 are real MapReduce jobs" asserts 3 reducers for J03, J04, J07, J08, J09). That the spec's local runs used 4 is consistent with the CLI default but UNVERIFIED: this file does not quote any run record. `docs/agent-runs/phase-04/` now holds `prompt.md`, `command-output.md`, `repairs.md`, `review-findings.md` and `human-decision.md`; this file does not use them as a source of numbers (section 11).
- Partitioner for J03, J04, J07, J08: `PartitionKeyPartitioner`. The partition key is the shuffle key up to the first `\u0001`; the reducer is `SparkExport.partitionIndex(partitionKey, numPartitions)`, that is, the first four bytes of the SHA-256 of the UTF-8 key as a non-negative 31-bit integer, modulo the number of partitions (`Runtime.scala`, `SparkExport` in `Ingestion.scala`). It is stable across JVMs, unlike `hashCode`.
- Partitioner for J09: `ExportPartitioner`. The part index is the second component of the shuffle key, so reducer r writes part r. An index at or above the reducer count raises an error.
- Local layout (verified in `OutputLocation.resolve` in `runtime/JobMain.scala`, which calls `OutputPaths.stageDir` in `Common.scala`): `<root>/hadoop/v1/<job>/dataset=<d>/snapshot=<v>/run=<runId>/`. `stageDir` rejects unsafe segments and malformed run ids. ASSUMED, not exercised: S3 input and output prefixes use the same layout under a bucket root. No AWS was used and no S3 path was run.
- Output argument (repair R2, verified in `OutputLocation` and `OutputPathsSpec`): exactly one of `root=<dir>` and `out=<dir>` must be given; both or neither fails. `root=` derives the directory above. `out=<dir>` replaces `root=` and is accepted only if it contains the consecutive segments `dataset=<d>/snapshot=<v>/run=<runId>` of this run, with no `..` segment and no empty segment. A different dataset, snapshot or run segment is refused (`OutputPathsSpec` "out= is accepted only with this run's dataset, snapshot and run segments", "path traversal is rejected in every component").
- Idempotency rule (verified: `OutputLocation.requireFresh`, called in `JobMain` before any job): an existing output directory fails with "output exists, refusing to overwrite". A rerun needs a new run id (`run=` defaults to `RunIds.newRunId()`); a new run id gives a sibling `run=<id>` directory. Hadoop's own `FileOutputFormat` also refuses an existing directory. The check uses the local file system only (`Files.exists`); behavior for an `s3://` output is UNVERIFIED. Test: `OutputPathsSpec` "JobMain end to end: writes under the derived dir, second run with same run id fails".
- Input rules (F-R3 per-job optional sets, verified in `object InputRules` and its header comment in `runtime/Jobs.scala`, and in `Jobs.dblpExtract`, `Jobs.sourceNormalize`, `Jobs.presentInputs`, `Jobs.graphExport`): an input is classified by the last segment of its path (`isOptional` tests `p.getName`), and optionality is PER JOB. Only J09 (`graphExport`) passes a non-empty optional set: `InputRules.ExportOptional` = `pairs`, `topics`, `institutions`. J01, J02, J03, J04, J07 and J08 have no optional inputs (`InputRules.NoOptional` is the empty default; the code comment says "`rejects` is never an input"). Every other input is REQUIRED, whatever its directory is called, including `works` (J03, J07, J09), `index` (J04) and `teams` (J08, J09). A required input that does not exist (glob matches nothing) throws `IllegalStateException` with a message beginning "required input absent (missing or misspelled path, or an empty upstream stage that wrote no output directory): ..." before the job is built, so the stage fails; it is NOT an empty success. J01 and J02 call `failIfRequiredAbsent` with the default empty optional set, so every input of theirs is required. An absent optional J09 input is named on stderr, counted in `ABSENT_INPUTS` (reported by reduce task 0 via `countAbsentInputs`, so the job counter equals the number absent), and listed in the `absentInputs` array of `_stage.json` (`JobMain`). F-R6: absent inputs are stored structurally in the job configuration by `InputRules.setAbsent` (`scholarchain.absentInputs.count` and one key `scholarchain.absentInputs.<i>` per path) and read back by `InputRules.absent` and `absentCount`; they are never parsed back from a comma-joined string (the joined value under `scholarchain.absentInputs` is display-only). If every input of a reduce stage was optional and absent, an empty directory under `hadoop.tmp.dir` stands in and the job writes empty output. H-06 (legitimately absent optional `pairs`): when no team has two or more members, J08 writes no `pairs` directory (lazy output), so J09 must still run; that is why `pairs` is optional for J09 (test "H-06" in `RepairSpec`). Tests for the required-absent failure: `tests/integration/ReducerAndInputRulesIntegrationSpec.scala` (not read for this refresh and not replayed; sbt was not run). AGENT-REPORTED: the per-job narrowing is a hadoop-engineer repair; the code was read by the author as stated above.
- KNOWN LIMITATION (F-R1 consequence, empty upstream stage fails the next stage): `LazyOutputFormat` leaves no output directory when a stage writes nothing of a kind. A legitimately empty upstream stage therefore makes the next stage fail with "required input absent (... or an empty upstream stage that wrote no output directory)". Examples: J03 over works with no exact identifier (no `index`, so J04 fails), an all-rejected J01 (no `works`), a J07 with no teams (no `teams`, so J08 and J09 fail). This is fail-loud by decision, not silent: the `InputRules` header comment records it as a human decision (F-R1) because an empty required stage is indistinguishable from a wrong path. An empty-marker design (an explicit marker for a stage that ran and wrote nothing) is a possible later change; it is not implemented. Not exercised by a replayed run here.
- Group-size counters (F5, verified in `ReduceTask` in `runtime/Runtime.scala` and `Ctr` in `Common.scala`): only J07 (`TeamReducer`) and J08 (`PairReducer`) set `trackGroups`; J03, J04 and J09 do not report them. `LARGE_GROUP_RECORDS` counts reduce groups with more values than the threshold, read from `scholarchain.largeGroup.threshold` (default 100, `ReduceTask.DefaultLargeGroup`). `MAX_GROUP_VALUES` is the largest group of the job: each reduce task publishes its own maximum as `MAX_GROUP_VALUES_R<task, 5 digits>`, because Hadoop sums counters across tasks, and `Ctr.withMaxGroupValues` (applied to the stage counters) sets `MAX_GROUP_VALUES` to the maximum of those per-task values. The per-task counters also appear in the counter output.
- KNOWN LIMITATION / UNVERIFIED RISK (F-R2, counter count): the per-reducer counters `MAX_GROUP_VALUES_R<task>` add one Hadoop counter per reducer in J07 and J08 (`ReduceTask.close` calls `Ctr.maxGroupValuesOfTask(taskIndex)` when `trackGroups` and the task's maximum is above 0; the name is built by `Ctr.maxGroupValuesOfTask` in `Common.scala`). Hadoop limits the number of counters per job. The default is believed to be 120, which is UNVERIFIED here (not checked against Hadoop documentation or a cluster). At a large reducer count these counters together with the other `ScholarChain` counters could exceed the limit. No test or run examines this. It needs a cluster check before any S15 run. Local runs use 3 or 4 reducers, far below any plausible limit.
- Local runner and `TOTAL_LAUNCHED_REDUCES`: per the comment in `tests/integration/ReducerAndInputRulesIntegrationSpec.scala`, the local runner does not populate `TOTAL_LAUNCHED_REDUCES` (observed 0 for every job, as reported in that comment, not replayed here). The test asserts `job.getNumReduceTasks` equals the configured count and `SHUFFLED_MAPS` instead. Whether a cluster populates `TOTAL_LAUNCHED_REDUCES` is UNVERIFIED; no cluster run exists.
- Stage record: `JobMain` writes `_stage.json` in the output directory (stage name, run id, dataset id and version, code and transformation versions, identity policy version, inputs, output, reducers, codec `gzip`, counters, and the `absentInputs` array) and prints `STAGE ...` and `COUNTER <name> <value>` lines.

## 4. Job contracts

Common notation: `WorkLine` is the private intermediate envelope `{"inputFile":..,"offset":..,["inputId":..,]"work":<WorkRecord>}`. Its tag is `<relative input file>#<offset, 20 digits>#<inputId>` (`Common.scala`, `WorkLine.tag`).

### J01 DblpExtractJob (map-only)

- Input format: `DblpRecordInputFormat` for DBLP XML, or `TextInputFormat` when `cohort=true` (one DBLP record per JSONL line, the scale-cohort files). The XML reader is split-aware: a record belongs to the split holding the first byte of its start tag; the reader reads past the split end to finish the record (class comment, `DblpRecordInputFormat.scala`). Gzip-compressed files are not splittable; one mapper reads the whole stream.
- Input key and value: byte offset of the record start (`LongWritable`) and the record's XML text decoded with the file's declared encoding (`Text`). Cohort mode: line offset and the JSON line.
- Mapper output: no shuffle output. Named output `works`: key `workId`, value `WorkLine` JSON. Named output `rejects`: `RejectedRecord` JSON (no key). One `WorkRecord` carries its `AuthorMention` list with positions 1..n.
- Combiner: none. Partitioner: none (0 reducers). Reducer: none.
- Counters: `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `REJECT_*`, `MISSING_KEY_RECORDS`, `SCHEMA_FAILURE_RECORDS`, `IDENTIFIER_ASSERTIONS_REJECTED`, `DOI_ALTERNATES_DROPPED`, `UNSUPPORTED_ENCODING_FILES`, `SKIPPED_UNKNOWN_ELEMENT`, `YEAR_UNPARSABLE`. `SKIPPED_UNKNOWN_ELEMENT` (F-A) counts only unknown elements at depth 0 of the gap between records (not the root `dblp`); children of an unknown element are not counted (`DblpRecordInputFormat`: a `depth` variable, incremented for a non-self-closing start tag and decremented at its end tag, and `countSkipped()` only when `depth == 0`). Per the comment in `findStart`, the gap after a record is counted exactly once, by the split that owns the record before it. Read from code; not confirmed by a test run here. `DOI_ALTERNATES_DROPPED` adds the number of extra distinct DOI-bearing `ee` links beyond the first kept DOI for an accepted work (`DblpRecordParser`: distinct DOI links minus one, `DblpExtract`). `UNSUPPORTED_ENCODING_FILES` is explained in H-02 below.
- Year handling (F4, verified in `DblpRecordParser.parseYear`/`asciiYear` and `DblpExtract.build`): a year is valid only if, after trimming, it is non-empty, at most 9 characters, consists only of ASCII digits `0` to `9` (the check is `c >= '0' && c <= '9'`, so non-ASCII digits are not accepted), and lies in [1000, 9999] (`Rules.MinYear`, `Rules.MaxYear`). A missing `year` element is no year and no problem. Otherwise the work is kept without a year, a field-level `RejectedRecord` with reason `INVALID_VALUE` ("field year: unparsable or out-of-range value ... omitted from the work") is written, and `YEAR_UNPARSABLE` +1. This reject line goes through `sink.line`, so `REJECTED_RECORDS` is not incremented and the work is still counted accepted. It is not a `SCHEMA_FAILURE`, and the year is not silently dropped. The ASCII-only check is present in the code read on 2026-11-04; no test was run by the author. Consequence downstream: J07 rejects a work without a year as `MISSING_REQUIRED_FIELD` (J07 section).
- Reject conditions: `MALFORMED_RECORD` (XML that does not parse, an undeclared entity reference, or an unsupported file encoding, see H-02 below); `UNSUPPORTED_RECORD_TYPE` (element not in the DBLP work types); `MISSING_KEY` (no `key` attribute, or no `dblp_key` in cohort mode); `MALFORMED_IDENTIFIER` (key fails `StableIds.dblpWorkId`); `MISSING_REQUIRED_FIELD` (no title); `SCHEMA_FAILURE` (built record fails core validation). An invalid ORCID assertion on an author does not reject the work: the ORCID is omitted from the mention, a reject line is written without counting `REJECTED_RECORDS`, and `IDENTIFIER_ASSERTIONS_REJECTED` increments.
- H-02, encodings: files that are not ASCII-compatible (UTF-16 with or without BOM, UTF-32) or that declare an unknown encoding cannot be scanned byte-wise. Each yields one marker record from the split at offset 0, which the job turns into one counted `MALFORMED_RECORD` reject (`UNSUPPORTED_ENCODING_FILES` +1). It is never skipped silently. UTF-8 with a BOM and a declared ISO-8859-1 file are still read. Source: `DblpRecordInputFormat.scala`, `DblpExtract.scala`; tests `RepairSpec` "H-02: ..." (three tests).
- H-05, entities: an undeclared entity reference rejects the record; declared, predefined and numeric references resolve; CDATA and comments are literal (`RepairSpec` "H-05").
- Reducers: 0. Codec: Gzip. Idempotency: section 3.
- S3 prefixes: local `<root>/hadoop/v1/dblp-extract/dataset=<d>/snapshot=<v>/run=<runId>/` (section 3). S3 layout ASSUMED.
- Test fixtures: `datasets/samples/dblp/dblp-2026-11-01-sample.xml` with `datasets/samples/dblp/dblp-2023-06-28.dtd`. Specs: `modules/hadoop/src/test/scala/scholarchain/hadoop/extract/DblpExtractSpec.scala` (test "sample DBLP extract: 7 works, no rejects, 14 mentions with positions 1..n"; split-size tests), `PipelineIntegrationSpec` (test "J01 reads the DBLP sample through several splits: 7 works, no rejects, gzip output", 400-byte split limit), `RepairSpec` (H-01 CDATA, comment and processing-instruction cases at every split size 1 to 120 bytes). Adversarial XML: `tests/adversarial/AdversarialXmlSpec.scala` (test-engineer; not read in detail).

### J02 SourceNormalizeJob (map-only, one normalizer per source)

- Sources implemented: `openalex`, `crossref`, `orcid` (selected by `source=`; any other value throws `IllegalArgumentException`).
- Input format: `WholeFileInputFormat` (not splittable; one whole file per record; files over `scholarchain.wholeFile.maxBytes`, default 32 MiB, fail the task). Input filter `JsonFileFilter` keeps `*.json`, `*.json.gz` and extension-less names.
- Input key and value: `LongWritable` 0 and the file text decoded as UTF-8. The mapper's offset argument is that key (0).
- Record shapes: OpenAlex `/works/<id>` objects (must contain `authorships`; an array of objects, an author search result, is rejected `UNSUPPORTED_RECORD_TYPE`); Crossref `{"message":{...}}`; ORCID public-API record with `activities-summary.works.group`, one `WorkRecord` per work group that has a DOI and no invented author list.
- Mapper output: named outputs `works` (key `workId`, value `WorkLine`), `rejects`, and for OpenAlex `topics` (key topic id, `Topic` JSON) and `institutions` (key institution id, `Institution` JSON).
- Combiner, partitioner, reducer: none (0 reducers).
- Counters: `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `REJECT_*`, `MISSING_KEY_RECORDS`, `SCHEMA_FAILURE_RECORDS`, `IDENTIFIER_ASSERTIONS_REJECTED`, `YEAR_UNPARSABLE`.
- Year handling (F-R4, verified in `SourceNormalizers.scala`: `yearOf`, `reportBadYear`, and the call sites for OpenAlex, Crossref and ORCID): the OpenAlex, Crossref and ORCID normalizers apply the same year rule as DBLP, through `DblpRecordParser.asciiYear`: ASCII digits only, at most 9 characters, value in [1000, 9999]. An absent or null year is no year and no problem. Any other value (fractional, non-numeric, non-ASCII digits, out of range) leaves the work kept without a year (accepted, `ACCEPTED_RECORDS` counted), with a field-level `RejectedRecord` of reason `INVALID_VALUE` ("field year: unparsable or out-of-range value ... omitted from the work") written through `sink.line` and `YEAR_UNPARSABLE` +1. `REJECTED_RECORDS` is not incremented. A bad year is neither silently dropped nor rejected as `SCHEMA_FAILURE`. Read from code; not confirmed by a test run here.
- Reject conditions: `MALFORMED_RECORD` (not JSON, or unexpected shape); `UNSUPPORTED_RECORD_TYPE` (OpenAlex array or object without `authorships`; Crossref without `message`); `MISSING_KEY` (no OpenAlex `id`, Crossref message without `DOI`, ORCID profile without `orcid-identifier.path`, ORCID work without a DOI external id); `MALFORMED_IDENTIFIER`; `MISSING_REQUIRED_FIELD` (no title, ORCID group without `work-summary`, and similar); `SCHEMA_FAILURE`.
- Reducers: 0. Codec: Gzip. Idempotency: section 3.
- Test fixtures: bounded samples under `datasets/samples/openalex/`, `datasets/samples/crossref/`, `datasets/samples/orcid/`. The ORCID payload files are not in git (per the Phase 4 work order, redistribution rights are unresolved), so a fresh clone cannot run ORCID tests; `PipelineIntegrationSpec` guards with `orcidPresent`. Spec: `modules/hadoop/src/test/scala/scholarchain/hadoop/normalize/SourceNormalizeSpec.scala`.

### J03 ExactIdentifierIndexJob

- Input format: `KeyValueTextInputFormat`. Input: the `works` directories of J01 and J02.
- Input key and value: `workId` and `WorkLine` JSON.
- Mapper output: key = index key `<scheme prefix>:<normalized value>` (for example `doi:10.5555/example.2024.1`), value = `IndexRow` JSON (`ExactIdentifierIndexEntry` plus `siblings`, the other index keys asserted by the same owner in the same record). Entries per work: DOI, arXiv ID, and the OpenAlex work id when `workId` starts with `openalex:`; per author mention: ORCID, and the OpenAlex author id for OpenAlex works. Normalization and key functions are in `modules/core/.../ids/ExactIdentifiers.scala` (DOI, ARXIV, ORCID with checksum, OPENALEX `W`/`A` ids, SEMANTIC_SCHOLAR forms). Semantic Scholar keys exist in core but no mapper emits them.
- Combiner: none. Partitioner: `PartitionKeyPartitioner` (key contains no `\u0001`, so the whole index key is hashed).
- Reducer input: index key and all `IndexRow` values. Reducer logic: groups by owner id; repeated assertions of one key by one owner collapse to one row (counted as `DUPLICATE_RECORDS`), provenance sources and siblings merge. Output `index`: key = index key, value = `IndexRow` JSON, one per (key, owner).
- Counters: `INPUT_RECORDS`, `WORKS_WITHOUT_EXACT_ID` (F6: a work with no DOI, arXiv id or OpenAlex work id is counted and kept, not rejected; `ExactIndexMapper`), `DUPLICATE_RECORDS`, `ACCEPTED_RECORDS` (one per index row), `REJECTED_RECORDS` and `REJECT_SCHEMA_FAILURE` (an identifier that fails entry creation). `MISSING_KEY_RECORDS` is no longer incremented by J03; across the pipeline it now means only "rejected for a missing key" (the `MISSING_KEY` reject reason).
- Reject conditions: `SCHEMA_FAILURE` when `ExactIdentifierIndexEntry.create` fails. An undecodable `WorkLine` input throws and fails the task.
- Reducers: `cfg.partitions` (CLI default 4, tests 3). Codec: Gzip. Idempotency: section 3.
- Test fixture: `modules/hadoop/src/test/scala/scholarchain/hadoop/exactid/ExactIdentifierSpec.scala`; `PipelineIntegrationSpec` test "J03 index and J04 join: DOI and ORCID exact matches, no conflict on the sample" over the DBLP, OpenAlex, Crossref (and ORCID when present) sample outputs, using dataset id `linkage`, version `sample`.

### J04 ExactIdentifierJoinJob

- Input format: `KeyValueTextInputFormat`. Input: the J03 `index` directory.
- Input key and value: index key and `IndexRow` JSON.
- Mapper output: every row twice, under `<indexKey>\u0001K` (join by identifier) and `<ownerId>\u0001O` (group by owner), value unchanged.
- Combiner: none. Partitioner: `PartitionKeyPartitioner` on the part before `\u0001`.
- Reducer input: a `K` or `O` group of `IndexRow` values, sorted by owner id.
- Reducer output: `K` group with two or more distinct owners gives one `ExactIdentifierMatch` (`matches`, counted `ACCEPTED_RECORDS`), plus conflicts. Conflicts (`conflicts`, `ExactIdentifierConflict` JSON, counted `CONFLICT_RECORDS`): `SAME_SOURCE_DUPLICATE_KEY` (one dataset gives one identifier to two or more owners), `CROSS_SCHEME_DISAGREEMENT` (owners joined by one identifier carry disjoint values of another scheme), and from an `O` group `OWNER_MULTIPLE_VALUES` (one owner asserts two or more values of a scheme). The reducer makes no identity decision.
- Counters: `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `CONFLICT_RECORDS`.
- Reject conditions: none by `RejectedRecord`; a conflict is a record in `conflicts`, not a reject. Malformed input rows throw.
- Reducers: `cfg.partitions`. Codec: Gzip. Idempotency: section 3.
- Test fixture: `ExactIdentifierSpec` (tests "join: ..." for match, single owner, each conflict kind, mapper keys), `PipelineIntegrationSpec`.

### J05 BlockingKeyJob and J06 CandidateJoinJob: DEFERRED to Phase 5

Not implemented. Blocking keys, match features, thresholds and the `MatchCandidate` record are the entity-resolution-engineer's domain, so hadoop-engineer did not invent them. Consequences visible in the code: `OVERSIZE_BLOCK_RECORDS` is never incremented, and J09 has no match-decision input. The spec requires a maximum block size, fallback keys, counters and an oversize policy for blocking; none of that exists yet. The team-size policy in section 6 is the only oversize policy implemented.

### J07 PublicationTeamJob

- Input format: `KeyValueTextInputFormat`. Input: `works` directories (J01, J02).
- Input key and value: `workId` and `WorkLine`.
- Mapper output: key = `workId`; value = JSON `{"tag","digest","year","datasetId","mention":<AuthorMention>}`, one row per author mention so that the reducer sees the whole byline. Works whose source is not in `scholarchain.team.sources` (default `DBLP`) are skipped and counted `SKIPPED_OTHER_SOURCE_RECORDS`. Works without authors, or without a year, are rejected `MISSING_REQUIRED_FIELD`.
- Combiner: none. Partitioner: `PartitionKeyPartitioner` on `workId`.
- Reducer input: `workId` and all mention rows from every input record that produced that work id.
- Reducer output: named output `teams`, key = `workId`, value = `TeamLine` JSON `{"positions":[..],"team":<PublicationTeam>}`, where `positions` are the byline positions of each researcher's first mention. The duplicate and conflict policy is section 7, the identity policy section 5.
- Counters: `INPUT_RECORDS`, `ACCEPTED_RECORDS` (one per team), `DUPLICATE_RECORDS`, `CONFLICT_RECORDS`, `REJECTED_RECORDS`, `SKIPPED_OTHER_SOURCE_RECORDS`, `REJECT_*`, `LARGE_GROUP_RECORDS`, `MAX_GROUP_VALUES` (F5, see section 3). J07 has no optional input, so `ABSENT_INPUTS` stays 0.
- Reject conditions: `MISSING_REQUIRED_FIELD` (no authors, no year); `INVALID_VALUE` with detail beginning `CONFLICT:` for a conflicting duplicate version; `SCHEMA_FAILURE` if the built `PublicationTeam` fails validation.
- Reducers: `cfg.partitions`. Codec: Gzip. Idempotency: section 3.
- Test fixture: `modules/hadoop/src/test/scala/scholarchain/hadoop/team/PairExpansionSpec.scala` (tests "a duplicate input record for one work id is counted and the lowest tag wins", "works without authors or year are rejected by J07, other sources are skipped and counted", repeated-author and identity tests); `RepairSpec` H-03 and H-04; `PipelineIntegrationSpec`.

### J08 CoauthorPairExpansionJob

- Input format: `KeyValueTextInputFormat`. Input: the J07 `teams` directory.
- Input key and value: `workId` and `TeamLine`.
- Mapper output: for a team of n members, n*(n-1)/2 pairs (`CoauthorPairCandidate.create`, which applies the core canonical pair order, so the code does not reimplement it). Key = `<workId>\u0001<researcherA>\u0001<researcherB>`, value = `CoauthorPairCandidate` JSON with work id, year, byline positions of both researchers, team size, identity policy version and provenance. A team of one member emits nothing (`TEAMS_WITHOUT_PAIRS`). Oversize policy: section 6.
- Combiner: none. Partitioner: `PartitionKeyPartitioner` on `workId`, so all pairs of one work reach one reducer.
- Reducer input: one pair key and its values. Reducer output: named output `pairs`, key = `workId`, value = the lexicographically smallest value of the group (UTF-8 order); the other values count as `DUPLICATE_RECORDS`; `EMITTED_PAIRS` +1.
- Counters: `INPUT_RECORDS`, `ACCEPTED_RECORDS` (teams expanded), `OVERSIZE_AUTHOR_TEAMS`, `EXPECTED_PAIRS` (sum of n*(n-1)/2 before consolidation), `TEAMS_WITHOUT_PAIRS`, `EMITTED_PAIRS`, `DUPLICATE_RECORDS`, `REJECTED_RECORDS`, `REJECT_OVERSIZE_TEAM`, `LARGE_GROUP_RECORDS`, `MAX_GROUP_VALUES` (F5, see section 3). J08 has no optional input, so `ABSENT_INPUTS` stays 0.
- Reject conditions: `OVERSIZE_TEAM` for a team larger than `maxTeamSize` (no pairs emitted).
- Reducers: `cfg.partitions`. Codec: Gzip. Idempotency: section 3.
- Test fixture: `PairExpansionSpec` (papers with 1, 2, 3 and 5 authors yield 0, 1, 3 and 10 pairs; giant-team tests; positions follow the researcher through canonical reordering). Expected output file: `modules/hadoop/src/test/resources/expected/dblp-sample-pair-candidates.jsonl`, compared in `PipelineIntegrationSpec` test "pair candidates equal the checked expected output". A raw pair occurrence is not a distinct coauthor edge; distinct edges are a Spark concern.

### J09 GraphCandidateExportJob

See section 8 for the export contract.

- Input format: `KeyValueTextInputFormat`. Input directories are told apart by the name of the directory holding the input file: `works`, `teams`, `pairs`, `topics`, `institutions`. Any other name throws. Of these, only `pairs`, `topics` and `institutions` may be absent (`InputRules.ExportOptional`); `works` and `teams` are required (section 3).
- Input key and value: as written by J01/J02 (`works`, `topics`, `institutions`), J07 (`teams`), J08 (`pairs`).
- Mapper output: key = `<family dir>\u0001<part index, 5 digits>\u0001<partition key>\u0001<line>` (for `work` and `author-mention` the tail is `<tag>\u0001<line>`); value empty. The line is the bare core record JSON. Records whose first provenance source is not the configured export dataset and snapshot are skipped and counted `SKIPPED_OTHER_SNAPSHOT_RECORDS`.
- Combiner: none. Partitioner: `ExportPartitioner`.
- Reducer: reducer r writes part r of every family, including empty parts, straight into the task work directory. Keys arrive sorted by (family, part, partition key, line). Identical lines collapse (`DUPLICATE_RECORDS`). `Topic` and `Institution` records with one id merge into one record whose provenance lists every source. One work id is exported once; conflict policy in section 7. Mentions of a non-winning version are not exported and are counted `SUPERSEDED_RECORDS`.
- Counters: `INPUT_RECORDS`, `ACCEPTED_RECORDS` (one per exported line), `EXPORT_<FAMILY>`, `DUPLICATE_RECORDS`, `CONFLICT_RECORDS`, `REJECTED_RECORDS`, `SUPERSEDED_RECORDS`, `SKIPPED_OTHER_SNAPSHOT_RECORDS`, `ABSENT_INPUTS` (F-R6: number of absent optional inputs among `pairs`, `topics`, `institutions`).
- Reject conditions: `INVALID_VALUE` (`CONFLICT:`) for a conflicting duplicate work. An undecodable input line throws and fails the task.
- Reducers: `cfg.partitions` (must equal the manifests' partition count). Codec: Gzip.
- Test fixture: `PipelineIntegrationSpec` test "J09 writes the Spark export layout with parts, manifests and a record count that matches"; `RepairSpec` H-03 and H-06; `ExactIdentifierSpec` test "export partitioner sends part r to reducer r and refuses out-of-range parts".

## 5. Provisional researcher identity policy `exact-v1`

Source: `ProvisionalIdentity` in `modules/hadoop/.../team/TeamAndPairs.scala`. It makes no match decision. It is used until entity resolution (Phase 5) replaces it. The cluster key of each author mention is the first that applies:

1. an ORCID iD asserted by the source: `orcid:<iD>`;
2. a source author id: `<datasetId>:author:<id>`;
3. otherwise the exact normalized name: `<datasetId>:name:<normalizedName>`.

Inside one work, a mention that has only a name joins the mention of the same normalized name that carries an id, when exactly one such id cluster exists. The researcher id is `StableIds.scholarChainResearcherId(identityPolicyVersion, clusterKey)`, and the policy version `exact-v1` is stored on every `PublicationTeam` and `CoauthorPairCandidate`.

Limits, read from the rules above and not measured:
- Two people with the same normalized name and no id in the source become one researcher; there is no homonym detection. For DBLP the source writes homonyms with a numeric suffix, so the source's person label separates them (comment in the code).
- One person who appears under two spellings, or with an ORCID in one work and none in another, becomes two researchers across works.
- Identity is per source dataset: the same person in DBLP and in OpenAlex has different cluster keys.
- A repeated author within one byline (A, B, A) is one researcher with three mentions, and is never paired with herself (`PairExpansionSpec` tests).
- Two different ORCIDs under one name are two researchers (`PairExpansionSpec`).

## 6. Oversize-team policy

Source: `PairMapper`, `RunConfig` (`Common.scala`).

| Team size n | Behavior |
|---|---|
| n <= large threshold (default 30) | expanded normally |
| large threshold < n <= max (default 500) | `OVERSIZE_AUTHOR_TEAMS` +1, still expanded |
| n > max | `OVERSIZE_AUTHOR_TEAMS` +1, `RejectedRecord` with reason `OVERSIZE_TEAM`, no pairs emitted |

Both thresholds are configurable: configuration keys `scholarchain.team.largeThreshold` and `scholarchain.team.maxSize`; CLI arguments `large=` and `max=`. A team of 500 yields 124,750 pairs. Tests: `PairExpansionSpec` "giant team: above the large threshold it is counted and still expanded" and "giant team: above max team size it is rejected with OVERSIZE_TEAM and emits no pairs"; `tests/adversarial/AdversarialTeamSpec.scala`. Agent-reported observed maximum team size and largest pair expansion on the DBLP sample are in section 11 (not replayed).

## 7. Duplicate and conflict policy (H-03)

When the same `workId` is read from several input records, the record with the lowest tag (UTF-8 order of `<relative file>#<offset>#<inputId>`) wins deterministically. Every other record is compared by content digest (SHA-256 of the canonical `WorkRecord` JSON):
- identical digest: an identical copy, counted `DUPLICATE_RECORDS`;
- different digest: a conflicting version, counted `CONFLICT_RECORDS` and `REJECTED_RECORDS`, with an `INVALID_VALUE` `RejectedRecord` whose detail starts `CONFLICT:` and names the winner. Nothing is merged.

J07 applies this to teams (`TeamReducer`); J09 applies the same winner rule to `work` and `author-mention` lines (`ExportReducer`). The tag does not depend on the run id or the split layout (`RepairSpec` "H-04"). When files are not under `scholarchain.inputRoot`, the tag carries a 16-hex-digit SHA-256 prefix of the full path so same-named files in different directories stay distinct. Tests: `RepairSpec` "H-03: ..." and "H-04: ...".

## 8. J09 Spark export contract

Contract types live in core (`SparkExport`, `ExportFamily`, `ExportManifest`, `ExportCompression` in `modules/core/.../model/Ingestion.scala`). Spark must read these files and must not import hadoop code.

- Directory per family: `<out>/export/v1/<family dir>/dataset=<datasetId>/snapshot=<datasetVersion>/run=<runId>/`.
- Families, directory, line type and partition key:

| Family | Directory | Line type | Partition key |
|---|---|---|---|
| WORK | `work` | `WorkRecord` | `workId` |
| AUTHOR_MENTION | `author-mention` | `AuthorMention` | `workId` |
| TEAM | `team` | `PublicationTeam` | `workId` |
| PAIR_CANDIDATE | `pair-candidate` | `CoauthorPairCandidate` | `workId` |
| TOPIC | `topic` | `Topic` | `topicId` |
| INSTITUTION | `institution` | `Institution` | `institutionId` |

- Part files: `part-NNNNN.jsonl.gz` (five-digit index, Gzip). Every family has exactly `partitions` parts, empty ones included.
- Part assignment: the first four bytes of SHA-256 of the UTF-8 partition key as a non-negative 31-bit integer, modulo the number of partitions (`SparkExport.partitionIndex`). One work's records share a part index across families (asserted in `PipelineIntegrationSpec`).
- Line format: one bare core record as JSON (`SparkExport.encodeLine`, which validates), terminated by `\n`, UTF-8. The intermediate envelopes (`WorkLine`, `TeamLine`) are stripped. Line order inside a part is the sort order of the shuffle key (family, part, partition key, line).
- `_manifest.json`: written next to the parts of each family by `ExportManifests.write` after the job succeeds (`JobMain` calls it for `job=export`; `PipelineIntegrationSpec` calls it directly). Content is an `ExportManifest`: `schemaVersion`, `family`, `snapshot` (source, dataset id, version), `compression`, `partitionRecordCounts` (index i is part i), `recordCount`, `provenance`. It re-reads every part, validates every line, and fails if a part is missing. The core doc says a reader treats a partition directory without a valid manifest as incomplete.
- Asserted by `PipelineIntegrationSpec` on the DBLP sample (assertion in test source, not a replayed result): 3 parts per family; 7 works, 14 author mentions, 6 teams, 12 pair candidates, 0 topics, 0 institutions.

## 9. Known limitations

- Spark gap (Phase 6): `modules/spark/.../CoauthorGraphBuilder.scala` is documented as consuming "S05 JSONL envelopes of the form `{"type":"publication-team","record":...}`" and rejects lines that are not exactly an object with `type` and `record` (`decodeEnvelope`). J09 writes bare core records, so Spark cannot read J09 `team` files as they are. The Hadoop output and the Spark input must be reconciled in Phase 6 (owners: spark-engineer, with the contract in core). Not exercised together in any test; no cross-module test of J09 into Spark was found in this reading.
- Legacy `DblpMapReduce` retained: `modules/hadoop/.../dblp/DblpMapReduce.scala` (two map-only jobs, `setNumReduceTasks(0)`, output lines of the form `{"type":"work"|"author-mention"|"rejected-record",...}`) remains. Per the work order, entity-resolution `BoundedLinkageRunner` depends on it. What the code shows: `BoundedLinkageRunner.run` reads Hadoop output lines whose JSON has `type` and `record` (`kind = envelope("type").str`), a format only the legacy job writes. It imports nothing from `scholarchain.hadoop` (grep of `modules/entity-resolution` found none), so the dependency is on the output format, not on classes. Removal is a Phase 5 decision.
- J05 and J06 do not exist (section 4). There is no blocking, no `MatchCandidate`, and no maximum-block-size policy.
- J02 covers OpenAlex, Crossref and ORCID only. No arXiv, Semantic Scholar, OpenCitations or PWC normalizer. ORCID profile fields other than works have no core record and are not mapped.
- Only Gzip is implemented. No other codec is configurable.
- `JobMain` runs one stage on the local runner (`mapreduce.framework.name=local`, `fs.defaultFS=file:///`). No EMR run, S3 path, or cluster execution has occurred or is documented here.
- Local timing is not scaling evidence. Any figure from a single-machine local-runner run (including the Phase 3 cohort measurement quoted in the work order) says nothing about distributed behavior, and no timing appears in this file.
- UNVERIFIED in this file: that tests pass at the time of reading (sbt not run by the author), and the S3 behavior of the output refusal. The sample-run numbers in section 11 are agent-reported, not replayed here.

## 10. Running one stage locally

The CLI is `scholarchain.hadoop.runtime.JobMain` with `key=value` arguments (documented in the scaladoc of `JobMain`). Shape, from the scaladoc and `JobMain.main` (the job names are those matched in `JobMain.main`; the task's names `dblp-extract|normalize|exact-index|exact-join|team|pairs|export` agree):

```text
JobMain job=<dblp-extract|normalize|exact-index|exact-join|team|pairs|export> in=<p1,p2> root=<dir> [dataset=dblp] [version=2026-11-01] [run=<runId>] [tmp=..]
```

Output goes to `<root>/hadoop/v1/<job>/dataset=<d>/snapshot=<v>/run=<runId>/` (section 3). `out=<dir>` replaces `root=` (exactly one) under the rules in section 3. Keys: `in` (comma-separated), `root`, `out`, `dataset`, `version`, `run`, `source` (normalize), `partitions`, `large`, `max`, `inputRoot`, `tmp`, `code`, `exportDataset`, `exportVersion`, `cohort`, `maxSplit`, `transformationVersion`, `policy`, `teamSources`. No command from this section was replayed: the author was told not to run `sbt`, and there is no packaged invocation recorded. MARKED UNREPLAYED. Do not publish a reproduction recipe from this file until the orchestrator or hadoop-engineer supplies a replayed command and its output.

## 11. Observed bounded runs

AGENT-REPORTED. The figures below were reported to the orchestrator by hadoop-engineer in the Phase 4 repair work order. They were NOT replayed by the orchestrator or by documentation-engineer, and the author ran no command. They come from a single-machine local runner (`mapreduce.framework.name=local`) on bounded samples, and are not scaling evidence. They were obtained after repair R2; figures from before the repair may differ in intermediate checksums. The files `command-output.md`, `repairs.md` and `review-findings.md` in `docs/agent-runs/phase-04/` exist in the working tree, but they were not used as the source of these numbers. `human-decision.md` is human-owned and is not described here.

| Item | Reported value |
|---|---|
| Input | `datasets/samples/dblp/dblp-2026-11-01-sample.xml` |
| J01 | input 7, accepted 7, rejected 0 |
| J07 | 6 teams and 1 reject (`reference/vision/X14bd` has no authors) |
| J08 | 12 pairs |
| Largest team | 4 authors, `dblp:reference/vision/BertalmioCMS14` |
| Largest pair expansion | 6 pairs, from that paper |
| J09 export | WORK 7, AUTHOR_MENTION 14, TEAM 6, PAIR_CANDIDATE 12 |
| OpenAlex sample | 10 files read, 5 accepted, 5 author-search files rejected `UNSUPPORTED_RECORD_TYPE` |
| J03 | saw 3 duplicate identifier assertions |
| J04 | 9 matches (5 DOI, 4 ORCID), 0 conflicts |
| Determinism | repeated runs byte-identical per stage |
| Largest blocking group | not applicable (J05 deferred) |

Consistency checks against test source (not run): the J09 counts and the 7 works and 6 teams agree with the assertions in `PipelineIntegrationSpec` quoted in section 8, and the OpenAlex rejection reason matches the J02 reject conditions in section 4.

Counters named in this document, with where they are incremented (verified in code): `SKIPPED_UNKNOWN_ELEMENT` (`DblpRecordInputFormat`, depth 0 only), `YEAR_UNPARSABLE`, `DOI_ALTERNATES_DROPPED` and `UNSUPPORTED_ENCODING_FILES` (`DblpExtract`), `WORKS_WITHOUT_EXACT_ID` (`ExactIndexMapper`), `ABSENT_INPUTS` and `LARGE_GROUP_RECORDS` (`ReduceTask`), `CONFLICT_RECORDS` (J04 conflicts, J07 and J09 conflicting duplicates; sections 4 and 7), `SUPERSEDED_RECORDS` (J09, mentions of a non-winning work version; section 4).
