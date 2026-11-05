# hadoop-engineer, invocation 02 (Phase 3 handoff)

Work order (orchestrator, 2026-11-04, summary): S04 single-stage local functional measurement of the existing JSONL cohort ingestion over the three authentic DBLP cohorts (1k/10k/50k). Not a distributed run, not an S18 experiment, no scaling claim. S05 and S06 not run; no canonical author or edge counts. Verify input SHA-256s, repeat each run, report determinism, cross-check counts against the cohort README, keep outputs in the scratchpad, no AWS, no commit, `sbt check` at the end.

Orchestrator check: `sbt -batch check` rerun after this report, `CHECK_EXIT=0`; counts 322 core, 4 hadoop, 11 entity-resolution, 2 spark, 4 cross-module, 43 dataset-validation.

Report (condensed by the orchestrator; every number below is the agent's, quoted from its report):

```text
STATUS: COMPLETE
OWNER: hadoop-engineer

FILES MODIFIED (modules/hadoop/** only):
- modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpMapReduce.scala: appended `object DblpCohortRun` (run + main taking <input-jsonl> <output-dir> <datasetVersion> <pipelineRunId>, printing dblp and Hadoop task counters). configureCohort and the mapper are unchanged.
- modules/hadoop/src/test/scala/scholarchain/hadoop/dblp/DblpMapReduceSpec.scala: one new test (first 20 rows of dblp-1000: lines read 20, accepted 20, rejected 0).
- scalafmt applied to the hadoop module after the first `sbt check` failed scalafmtCheck. The 9 measurement runs ran before that reformat (formatting-only difference).
FILES CREATED: none in the repo (scratchpad only).

INPUT CHECKSUMS (all match datasets/scale-cohorts/dblp-2026-11-01/checksums.sha256):
- dblp-1000   9c7c7153586c4e51cdf5f16059909d3494601742287a8847dda67ed2ca954fde
- dblp-10000  9fd61f95ddc2b15c0504b4eef5ecab8cbf1a935f43f36785449e0f386c5438f1
- dblp-50000  b90612028f006bd4e7534365d2eeb3fd9e8ca9db45f3038b58172a79d213ee68

RUN CONFIGURATION: java -Xmx2g, OpenJDK 17.0.20.1, macOS Darwin 24.6.0; Hadoop new Configuration() with mapreduce.framework.name=local, fs.defaultFS=file:///, LocalJobRunner; TextInputFormat, DblpCohortMapper, split.maxsize 1 MiB, 0 reducers, no combiner. Input was the gunzipped cohort (gunzip output not separately checksummed). Each cohort run 3 times, identical configuration, all exit 0.

RESULTS
| Cohort | Input bytes (decompressed) | gz bytes | Lines | Map splits | Output bytes | Output lines |
| 1000   | 297,504    | 46,197    | 1,000  | 1  | 4,336,151   | 3,402   |
| 10000  | 3,406,834  | 639,436   | 10,000 | 4  | 50,956,672  | 38,941  |
| 50000  | 20,437,875 | 4,605,185 | 50,000 | 20 | 327,354,307 | 245,000 |

Wall seconds per run (JVM start + local job; single machine, unwarmed; not a benchmark):
| 1000  | 1.49 | 1.51 | 1.47  |
| 10000 | 3.51 | 3.51 | 3.52  |
| 50000 | 13.54 | 13.54 | 13.57 |

Output SHA-256 (concatenated part-m-* in name order), identical across all 3 repeats per cohort:
- 1000   bf6bd93aa4182375f99fc5df193255317f3ecfde63465e6efe153f9de6491797
- 10000  30ab17789324ef7ca0888278f39995a6817a0178af8b060c8383e43d93d28748
- 50000  6ae7b1776a876d7d76212c5ef3fcb8d33fe0a228dcd9e02547f327470b8d0668

Counters (run 1): COHORT_LINES_READ / WORKS_ACCEPTED / AUTHOR_MENTIONS_EMITTED
- 1000:  1000 / 1000 / 2402   (MAP_OUTPUT_RECORDS 3402)
- 10000: 10000 / 10000 / 28941 (MAP_OUTPUT_RECORDS 38941)
- 50000: 50000 / 50000 / 195000 (MAP_OUTPUT_RECORDS 245000)
WORKS_REJECTED and INVALID_ORCID_ASSERTIONS counters never created (0); no rejected-record rows in the output of run 1. Other Hadoop counters (CPU, memory, MAP_OUTPUT_BYTES) read 0 under LocalJobRunner and are not reported as measurements.

README CROSS-CHECK: 1,000/2,402, 10,000/28,941, 50,000/195,000 all MATCH. No mismatch.

LIMITS (agent's RISKS, kept):
- Single process; LocalJobRunner runs the 4 and 20 map tasks serially, so the three times are not comparable as scaling data.
- Wall times are identical to about 0.01 s across repeats (unusual, observed).
- No author IDs are resolved: counts are author occurrences only.
- stderr was not directly confirmed empty apart from SLF4J/incubator warnings (the check command hit a shell error); exit codes were all 0.
- Output is about 16x input bytes (full WorkRecord JSON per mention).
```
