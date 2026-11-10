# Phase 7 step (f) repair — storage-engineer owner report

Assembled by the orchestrator from storage-engineer's delivered report, 2026-11-10. Written by a
**fresh** storage-engineer agent (Sonnet) under the human architect's resumption rule. The
agent did not do the repair: the session that did was stopped by the usage limit before it wrote a
report. Findings, numbers and wording are unedited beyond this header and heading formatting.

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 7 (S07) step (f) repair report, wave 1b.

**Provenance of this report**, in the agent's own words:

> Written from the current source and the observed test output. It is not written from memory of
> the session that did the repair. I have no memory of that session. Where the code does not state a
> reason, I say "inferring". An inference is mine, not the original author's reasoning.

**`git diff` was not available.** `modules/storage/` is entirely untracked (`?? modules/storage/`),
so `git diff` returned nothing for the two modified files. "What changed" could not be separated
from "what was already there" by diff. The "now" statements below describe the current files.
Which lines are new is inferred from comments that name the defect and from the 7 failing tests of
report 04.

Files created or modified by this agent: none. The earlier repair created
`load/AnalyticRows.scala` (holding `AnalyticRows` and `RunScope`) and modified `load/Loaders.scala`
and `vectors/VectorMetadataCodec.scala`, all under
`modules/storage/src/main/scala/scholarchain/storage/`.

Commands run, reading only (no sbt, no write): read `STATE.md`, report 04 and `command-output.md`
section 7; `cat`, `sed` and `grep` over the three storage files and the two test files;
`git diff` and `git status --short modules/storage`.

## Test evidence (orchestrator-observed; not re-run by this agent)

```text
Tests: succeeded 156, failed 0, canceled 4   (storage)
Tests: succeeded 306, failed 0, canceled 0, ignored 0   (crossModuleTests)
[info] markTestRun: wrote the test-run marker
[success] Total time: 1244 s (0:20:44.0), completed Nov 10, 2026, 8:06:26 AM
EXIT=0
```

- Total is 1,741 tests with 0 failed and 0 ignored.
- storage's 4 canceled tests are the bounded AWS integration tests, off by default.
- The 7 formerly failing tests now pass. Their exact names are given per defect below.

## The 7 defects

Defects 1 to 3 share one root cause. `DynamoDbAnalyticsLoader` and `S3CuratedLoader` never decoded
rows through the core codec, although their scaladocs said they did.

### Defect 1. Serving loader accepted a row whose identifier does not match its content

- **Code now.** `DynamoDbAnalyticsLoader.loadTable` in `load/Loaders.scala` calls `AnalyticRows.validate(ref.table, row)` for every row before `table.itemOf`.
  - `AnalyticRows.validate` in `load/AnalyticRows.scala` dispatches through `decodeOf(table)`. That is a match over every `OutputTable` case, each mapped to `through[<CoreRecord>]`.
  - `through` calls `RowCodec.decode[A]`. The core validator recomputes derived identifiers, so a wrong `edgeId` fails.
  - A failure becomes a `LoadRejection(index, identifierOf(row), reason, detail)`. The reason is `DecodeFailure` when the error codes include `MalformedJson` or `Missing`, and `ValidationFailure` otherwise.
  - The item is built from the decoded and re-encoded record, not the raw row.
- **Proving test.** "the serving load refuses an analytic row whose identifier does not match its content" (`tests/adversarial/AdversarialStorageLoadSpec.scala`). Before the repair: `0 did not equal 1 rejections`. It now passes.
- **Defect on a real load.** A `CoauthorEdge` row with a well-formed but wrong `edgeId` becomes a serving item. That is the shape of the stale `COAUTHORED_WITH` ids of Phase 6 runs 0003 to 0009, which must never be loaded.

### Defect 2. Serving loader accepted a row with no provenance and stamped it with the load's own

- **Code now.** This is the same `AnalyticRows.validate` call as defect 1. The scaladoc says the validator refuses a row whose provenance is absent. That refusal comes from the core codec's validation, not from code in storage.
- **Proving test.** "the serving load refuses an analytic row that carries no provenance". Before the repair: `0 did not equal 1 rejections`. It now passes.
- **Defect on a real load.** A runtime claim could cite an item that never had provenance, because the load's provenance was stamped on it. This breaks the CLAUDE.md provenance rule.
- **Not verified by this agent.** After validation the item is still built with the load's `provenance` argument, passed to `itemOf`. It did not read `itemOf` to confirm whether the row's own validated provenance is also kept. It only confirmed that a row with none is now refused.

### Defect 3. Curated copy validated nothing, and `rowsRejected` was always 0

- **Code now.** `S3CuratedLoader.copyTable` calls `AnalyticRows.validate` per row.
  - A refusal is appended to `rejections` and the row is not added to `lines`.
  - A valid row is written as `ujson.write(Json.canonicalize(record))` from the decoded record.
  - `writeParts` and registration therefore only see valid rows. The artifact registry cannot claim an object holds valid records of a type when it does not.
  - Rejections are passed to `accumulator.add`, so `rowsRejected` is now real.
- **Proving test.** "the curated copy refuses a row that does not decode, and copies nothing". Before the repair: `0 did not equal 1 rejections`. It now passes.
- **Defect on a real load.** An invalid row was written into the curated prefix and registered as valid. The rejection count could only ever read 0.

### Defect 4. Manifest `sortKey` never checked

- **Code now.** `DynamoDbAnalyticsLoader.load` has an added branch. If `manifest.sortKey != table.sortKeyAttribute` (an `Option` comparison), it returns `StorageError.invalidRequest`. The message names both sort attributes and says items would be unreachable by the declared access pattern. It sits after the `tableName` and `partitionKey` checks and before any read or write.
- **Proving test.** "a manifest whose sort key is not the one this adapter writes is refused". Before the repair: `result.isLeft was false a manifest declaring sortKey 'window' was loaded as 'windowId'`. It now passes.
- **Defect on a real load.** Items keyed on `windowId` under a manifest promising `window` would be unreachable by that access pattern.

### Defect 5. No check that a table reference belongs to the run its manifest names

- **Code now.** `RunScope` in `load/AnalyticRows.scala` has `runOf`, `check` and `checkAll`.
  - `runOf` takes the last `run=` path segment of the reference URI.
  - `check` returns `StorageError.invalidRequest` if that segment exists and differs from `context.sourceRunId`.
  - `checkAll` is called first in `DynamoDbAnalyticsLoader.load`, `S3VectorsLoader.prepare` and `S3CuratedLoader.load`. **The Neptune loader was not covered by this agent's reading.**
  - A path with no `run=` segment is accepted, by design. See finding 2.
- **Proving test.** "a table reference naming another producing run is refused, not relabelled as this run". Before the repair: `rows of run run-7c0f1e2d-… were loaded under the provenance of run-1b4e28ba-…`. It now passes.
- **Defect on a real load.** Rows of another run were keyed, stored and registered under this load's source run. A stale run directory would load as if fresh.

### Defect 6. Venue sentinel `"none"` refused the whole paper summary

- **Code now.** `S3VectorsLoader.identifierFact(facts, name, kind)` in `load/Loaders.scala` returns `facts.get(name).filter(kind.isValid)`.
  - `recordOf` uses it for `venueId` (`IdKind.Venue`).
  - It also uses it for `researcherA` and `researcherB` (`IdKind.Researcher`) and for `institutionId` (`IdKind.Institution`).
  - An invalid value, `"none"` included, leaves the field `None`. The record is loaded and nothing is fabricated.
  - Fixed consumer-side. The producer is unchanged.
- **Proving test.** "a paper summary whose venue is the producer's absent-value sentinel is loaded without a fabricated venue id". Before the repair: `the summary was refused: metadata.venueId [MALFORMED_ID]: is not a valid venue ID: 'none'`. It now passes. It asserts `record.metadata.venueId.isEmpty`.
- **Defect on a real load.** Every venue-less work had its text written to the object store and then never reached S09, so `paper-abstract` retrieval was silently thin. It did not appear in the bounded cohorts because every picked work had a venue.

### Defect 7. `filterableMetadata` vocabulary mismatch

The human decided that the consumer translates and enforces. `modules/core` and the producer are
unchanged.

**Translation table.** `VectorMetadataCodec.producerFilterNames` maps producer names to the
`VectorFilterField` values the codec writes.

| Producer name | Codec fields |
|---|---|
| `kind` | `DocumentType` |
| `windowId` | `WindowStartYear` and `WindowEndYear` |
| `subjectId` | `SubjectId` |
| `runId` | `RunId` |

- A name that already equals a `VectorFilterField.wire` is honoured as itself, via `honouredFilterFields`.
- `identityPolicyVersion` and `graphPolicyVersion` need no entry because both vocabularies spell them the same way.

**Refusal behaviour.**

- `checkDeclaredFilterable(indexName, declared)` returns `Left(StorageError.invalidRequest)` if any declared name resolves to nothing. The message lists the unhonoured names and the names the consumer honours.
- Otherwise it returns the distinct translated `VectorFilterField`s.
- `S3VectorsLoader.prepare` calls it right after `RunScope.checkAll` and before any text write, so an unhonourable manifest refuses early.

**Helper predicates.**

- `isWritableKey` is the strict set the encoder's `checked` gate uses.
- `isAllowedKey` and `isFilterableKey` also accept translated producer names.
- The scaladoc says the encoder uses `isWritableKey`, so honouring a translated name cannot widen what is written. The encoder's closed key set and caps are unchanged.

- **Proving test.** "the filterable metadata the manifest declares is metadata the consumer actually writes" (`tests/contracts/SparkExportToStorageLoadContractSpec.scala`). Before the repair: `the manifest declares 'kind' filterable: …isAllowedKey(name) was false`. It now passes.
- **Defect on a real load.** `kind` was filterable in name only, so a runtime filter on it selected nothing and looked like an empty result.

## Findings (not fixed)

1. **Defect 7's test checks name acceptance, not that the filter works.**
   - It asserts `isAllowedKey && isFilterableKey`. Both now return true for a translated name.
   - It does not show a filter term on `kind` selects records. Translation means `kind` selects on the `documentType` key, which every record carries.
   - The translated field list that `checkDeclaredFilterable` returns is discarded in `prepare`. It is used only to refuse.
   - The index spec's filterable set comes from `indexName.filterFields` (`specOf`), not from the manifest's declaration. This is inferred from the code. It was not verified that each index's `filterFields` includes every translated field, for example `documentType` or the window years.
2. **`RunScope` accepts a reference whose path has no `run=` segment.** The scaladoc states this as deliberate and says every Spark path is run-scoped. A hand-built or non-Spark-layout reference to a stale directory would pass. That is a residual gap to the defect 5 goal, not a defect in the Spark path.
3. **`identifierFact` now silently drops any malformed researcher, institution or venue id, not just the sentinel.** A corrupted `researcherA` loads as an absent field instead of a refusal. The decision is arguably right, but it is broader than the stated defect, and the sentinel test only covers `venueId`. No counter or log for these drops was found; inferred from reading `recordOf`, not searched for elsewhere.
4. **A test-file comment above the defect 7 test still says it "FAILS AGAINST THE CURRENT TREE AND IS LEFT FAILING ON PURPOSE".** The comment is stale, because the test passes. It is a `tests/**` artifact owned by test-engineer and was not edited.
5. **No diff for review.** `modules/storage/` is untracked, so the code-reviewer cannot see changes against a base. Whole files must be reviewed, or the human must stage and commit.
6. **`AnalyticRows.identifierOf` tries a fixed list of field names** (`recordId`, `edgeId`, `nodeId`, and others). A rejected row with none of those fields carries no identifier. This affects diagnosability only.

## Assumptions (not observed)

- The 08:06:26 `sbt check` covers exactly the code read. The orchestrator states no source is newer than the marker; this agent did not recheck.
- The core validator rejects the wrong identifier and the missing provenance. Inferred from the code comments and from the tests that now pass; the core validator was not read.

## Risks

- Findings 1 to 3 above.
- Carried conditions still bind: `er-researcher-v1` is untuned, `j09-export:<run>` is not a resolvable source record, and no AWS service was contacted.
- Service limits and the S3 Vectors filter wire form remain unverified, so the filter operators `$in`, `$gte`, `$lte` and `$and` are untested against AWS.

MANUAL ACTION REQUIRED: human decision on finding 1 (whether the declared set should drive the index
filter set) and finding 3 (whether dropped ids need a counter). Finding 2 needs a human or domain
decision if any non-Spark reference layout is expected.

BLOCKED-ON OWNER: none. BLOCKED-ON EVIDENCE: none.

NEXT GATE: step (g) documentation-engineer and step (h) code-reviewer, which owns spec gate item 7.
test-engineer should refresh the stale comment in finding 4.
