# Phase 7 step (d) addendum — storage-engineer, bounded local load of the fresh export

Assembled by the orchestrator from storage-engineer's delivered addendum, 2026-11-10. The agent's
own account; findings, numbers and wording unedited beyond this header and heading formatting. The
step (d) report at `01-storage-adapters.md` stands; this is new material only.

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: Phase 7 step (d) addendum — the bounded local load of the step (e) fresh export
(human decision 4).

## 1. `sbt check` evidence for this addendum

Source changed, so the check was re-run. Observed:

```text
core 924, hadoop 150, entityResolution 104, sparkAnalytics 58
storage 156 (succeeded 156, failed 0, canceled 4)
crossModuleTests 274, datasetValidation 43
[info] markTestRun: wrote the test-run marker
[success] Total time: 1233 s (0:20:33.0), completed Nov 9, 2026, 9:23:17 PM
EXIT=0
```

`storage` 147 → 156 (9 new: 7 in `Phase7ExportLoadSpec`, 2 regression tests in `LoadersSpec`), still
exactly 4 canceled (the bounded AWS integration tests, enabled only by
`-Dscholarchain-storage.integration=true`), 0 failed. Every pre-existing project count is unchanged.
Total 1,709 tests.

## 2. Counts per target and per table — every expected figure matched exactly

Export `run-7c0f1e2d-0101-4000-8000-000000000101`, read through `LoadManifests.readAll` and loaded
into the in-memory SDK fakes. **No number differs from the expected figures.** Observed:

| target | refs | rows read | rows written | rejected | matches expected |
|---|---|---|---|---|---|
| NEPTUNE | 25 | 7,177 | 7,177 | 0 | yes |
| DYNAMODB | 254 | 12,810 | 12,810 | 0 | yes |
| S3 (curated) | 349 | 27,988 | 27,988 | 0 | yes |
| S3 (semantic text) | 24 | 1,062 | 1,062 | 0 | yes |

Per-table, asserted against the manifests and against what the fakes hold afterwards:

- NODES 2,614 rows in 1 ref → **2,614 nodes in the graph**, labels `Researcher` and `Work`.
- EDGES 4,563 rows in 24 refs → **4,563 relationships in the graph**, split exactly as expected: the one `windowId = null` ref carries 2,402 AUTHORED, and 23 windowed refs sum to 2,161 COAUTHORED_WITH.
- 23 window ids, `yearly-1997`, `yearly-2018` and `range-2015-2018` all asserted present.
- DynamoDB: **12,810 items stored for 12,810 rows read** — every analytic row produced exactly one serving item and no two rows collided on a key, which is the key design exercised at scale (254 refs, including RESEARCHER_METRICS 2,282).
- S3 curated: **349 JSONL objects written and 349 artifacts registered** for 349 refs.
- S3 Vectors: 24 refs / 1,062 rows, dimension 1024, COSINE, `embeddingModelId = null` — asserted; **1,062 text objects written and 1,062 vector records prepared, every one with `embedding = None`.**
- Every ref PARQUET, `partitionCount` 1, `partitionColumns` empty — asserted for all four manifests.
- Bulk-load generator: 7,177 rows into **4 CSV files** (`nodes/Researcher`, `nodes/Work`, `edges/AUTHORED`, `edges/COAUTHORED_WITH`), 0 refused; byte-identical content hashes on a second generation.

Provenance, asserted on all four manifests: `ProvenanceDepth.of` is `SNAPSHOT` and
`resolvableSourceRecordIds` is **empty**, because the single source reference is
`j09-export:run-6a1b2c3d-0002-4000-8000-000000000002` — snapshot-level, and not a resolvable source
record. `provenance.pipelineRunId` is the fresh run on all four.

## 3. Idempotency on real data — second pass is a no-op on every target

Each loader ran twice over the same manifests. Observed second pass:

| target | isNoOp | rows read | inserted | unchanged | conflict | rejected |
|---|---|---|---|---|---|---|
| NEPTUNE | **true** | 7,177 | 0 | **7,177** | 0 | 0 |
| DYNAMODB | **true** | 12,810 | 0 | 12,810 | 0 | 0 |
| S3 curated | **true** | 27,988 | 0 | **27,988** | 0 | 0 |
| S3 semantic text | **true** | 1,062 | 0 | 1,062 | 0 | 0 |

The fakes hold the same contents after the second pass as after the first (2,614 nodes, 4,563 edges,
12,810 items, 349 objects). The bulk-load writer's second generation reported `UNCHANGED` for every
object. **Gate 5 is therefore now evidenced on a real export, not only on fake-written Parquet.**

## 4. Throughput and error counts — the figures step (d) had to leave blank

**Caveat first, because it governs every number:** this is a `local[4]` export of the bounded DBLP 1k
cohort, loaded into **in-memory fakes** of the SDK client interfaces on one laptop. It measures the
adapter and codec paths — the Parquet reader, the core codecs, key derivation, content hashing,
idempotency comparison — and measures **no** AWS service, no network and no service-side throttling.
It is not a capacity estimate for one.

| target | pass 1 | pass 2 | rejections |
|---|---|---|---|
| NEPTUNE | 1,034 ms, **6,941 rows/s** | 325 ms, 22,083 rows/s | 0 |
| DYNAMODB | 1,363 ms, **9,398 rows/s** | 1,435 ms, 8,927 rows/s | 0 |
| S3 curated | 1,329 ms, **21,059 rows/s** | 1,195 ms, 23,421 rows/s | 0 |
| S3 semantic text | 229 ms, **4,638 rows/s** | 166 ms, 6,398 rows/s | 0 |
| Neptune bulk CSV | 311 ms, **23,077 rows/s** | — | 0 |

Total **49,037 rows loaded across the four targets with 0 errors and 0 rejections.** Pass 2 is faster
than pass 1 for Neptune (6,941 → 22,083 rows/s) because the existence read alone decides the outcome
and no merge statement is sent; DynamoDB pass 2 is not faster because it still does one conditional
put plus one read-back per row.

Vector **index** load, reported separately because it is the honest zero: 120
`researcher-profile-v1` records offered, **0 written, 120 refused**, every rejection detail
containing "stage S08". No embedding exists, so none was invented (human decision 8). Document
classes present in the prepared set: `collaboration-community-v1`, `collaboration-path-v1`,
`paper-abstract-v1`, `researcher-profile-v1`.

## 5. Rejected records — 56 on the first attempt, both causes storage-engineer's own defects, now 0

storage-engineer's own account:

> The first run of the fresh-export load refused **56 of 1,062 semantic summaries** with
> `VALIDATION_FAILURE` (50 sampled, the `LoadReport.MaxRejectionSamples` cap, with the true count 56
> in the per-table counts). spark-engineer reports zero rejections on the producing side and was
> right: both causes were in MY mapping, not in the data and not in the contract between us.

- **36 COLLABORATION_PATH summaries.** Core requires `pathLength` in `collaboration-path` metadata. The summary carries the value under the fact name **`hopCount`**; `recordOf` read `facts.get("pathLength")`. Observed fact keys on a real path summary: `hopCount, maxHops, nameA, nameB, pathId, researcherA, researcherB, status, window` — the value was there under another name and the wrong one was read, so every path summary was refused.
- **20 WORK summaries.** Core requires a window in `paper-abstract` metadata and its own contract says "For a paper this is the publication year in both fields". `SummaryKind.Work` is not windowed, so `summary.window` is always absent for a paper; only `summary.window` was read. Observed: all 20 WORK summaries have `window = None` and carry `year` in their facts. So every paper summary was refused.

Both fixed in `Loaders.scala`: the path length now reads `hopCount` first with `pathLength` as an
alias, and a paper's window falls back to `facts("year")` in both fields. Re-measured: **1,062 of
1,062 summaries map cleanly, 0 rejections**, and the per-kind breakdown of the real export is
COLLABORATION_PATH 36, COMMUNITY 886, RESEARCHER_PROFILE 120, WORK 20.

**What this would have done on a real load**, in storage-engineer's words:

> The semantic text would still have been written for all 1,062 (that step does not touch metadata),
> but 56 vector records — every collaboration path and every paper — would never have reached S09, so
> collaboration-path and paper-abstract retrieval would have been silently empty in the runtime while
> the load reported "success" with a rejection count a reader might have dismissed as upstream noise.
> It was found only by loading real data; no fake-written fixture would have exposed it, because I
> wrote the fixtures from the same wrong assumption.

Regression cover, running in a fresh clone where the export is absent: `LoadersSpec` "a path summary
takes its length from the hop count the summary actually carries" (and that `hopCount` wins when both
names are present) and "a paper summary takes its window from its publication year, in both fields"
(and that a paper with no year at all is still refused).

## 6. `LoadManifests.scala`, the `.crc` gap, and the `Loaders.scala` change

**The `.crc` sidecar gap was real, and wider than the sidecars.** The step (d) report said the data
path filters `*.parquet` entries not starting with `.` or `_`, which it does. But the **manifest**
path did not exist at all: nothing in `modules/storage` read the `_load` directory, because every
test built its manifests in memory. So there was no code to filter anything, and the first caller to
list that directory — deploy-engineer's bounded run, `services`, or a future cross-module test —
would have met the four `.crc` dotfiles that spark-engineer's own script tripped on. Observed in the
fresh export: the directory holds **8 entries, 4 of them dotfiles**.

`load/LoadManifests.scala` is the new main file that closes it. A new file was needed because this is
a new responsibility (reading the four manifests from where Spark wrote them) rather than a change to
an existing one. It defines **no port**. Two rules:

1. A file is selected by its **exact** expected name, `<target fileStem>-load-manifest.json` derived from `LoadTarget`, not by a suffix match — so dotfiles, markers and checksum sidecars are excluded by construction rather than by a filter that must anticipate them; `isManifestFile` additionally refuses any name starting with `.` or `_`.
2. All four or none: a directory missing one manifest is reported, never loaded in part, because the four describe one export. It also refuses a set whose four manifests name different producing runs.

Covered by `Phase7ExportLoadSpec` "the four manifests of the fresh export read, and the .crc sidecars
beside them are ignored", which asserts the directory holds ≥4 dotfiles, that exactly the four
expected names are accepted, and specifically that `.neptune-load-manifest.json.crc` and `_SUCCESS`
are rejected.

**`Loaders.scala`** changed only in `S3VectorsLoader.recordOf` (the two mapping fixes in section 5)
plus a new exposed helper `pathLengthOf` so the regression test can check the fact-name precedence
directly. No adapter, no port and no idempotency logic changed; the 147 step (d) tests all still pass
unchanged.

## 7. For the human architect

1. **Nothing new to decide from this run, and two things to note.** The load is clean on real data, so
   the only open items remain those in the step (d) report: the unsourced service limits and the
   unverified vector-filter wire form (manual action before any cloud load), and
   `ResearcherMetricCache` (open item 3 — the recommendation remains "not justified now", and this run
   reinforces it: the serving table answered the exact access pattern for all 2,282 RESEARCHER_METRICS
   rows at 9,398 rows/s with 12,810 items stored for 12,810 rows read).
2. **A process observation worth recording, not a decision.** Two real defects in storage-engineer's
   code survived 147 tests and a green gate, and both were found by the first contact with real data.
   The fakes were sound; the **fixtures** encoded the same wrong assumption as the code, so they could
   not catch it. That is an argument for keeping a real-export load in the loop for S09 and S10 rather
   than treating fake-backed tests as sufficient. It is also why this is reported as a defect
   storage-engineer introduced, not as a contract problem with spark-engineer, whose export was
   correct and whose zero-rejection claim was accurate.
3. **Still not evidenced:** anything about real AWS behaviour. No service was contacted; the
   openCypher statement text, the vector filter wire form and the object metadata and checksum headers
   are exercised only by the four disabled integration tests.

Carried conditions bind every number above: the four manifests' only source reference is
`j09-export:run-6a1b2c3d-0002-4000-8000-000000000002`, which is snapshot-level provenance and **not**
a resolvable source record (asserted, with `resolvableSourceRecordIds` empty on all four); no output
row carries the entity-resolution run identifier, so the run manifest remains the only link and
`LoadContext` deliberately has no field for one; and identity policy `er-researcher-v1` is untuned
with no human gold labels, so none of the 49,037 rows loaded here is validated identity truth — the
counts say what was moved, not that the identities are right.

NEXT GATE: step (f) test-engineer, step (g) documentation-engineer, step (h) code-reviewer (which
owns gate item 7).
