# Phase 4 repairs

Findings came from test-engineer (S12) and documentation-engineer (S19). Each was routed to its owner. Status is as observed by the orchestrator's own `sbt -batch check` (see `command-output.md` D and G).

| ID | Finding | Owner | Fix | Verified |
|---|---|---|---|---|
| D-01 | `RejectedRecord.fromRaw` could split a surrogate pair at 512 chars | domain-engineer | `boundedExcerpt`, lone surrogates -> U+FFFD, validator rule | adversarial test flipped, passes |
| H-01 | CDATA/comment containing a closing record tag ended the record early | hadoop-engineer | reader skips CDATA, comments, PIs | flipped tests pass. Limitation: a split that starts inside a CDATA/comment containing a full start tag resynchronizes at it (DBLP has no such constructs) |
| H-02 | UTF-16 file silently ignored | hadoop-engineer | marker record -> counted MALFORMED_RECORD, `UNSUPPORTED_ENCODING_FILES` | flipped test passes |
| H-03 | Same key, different content gave duplicate workIds in export | hadoop-engineer | lowest tag wins; others DUPLICATE or CONFLICT reject (reason INVALID_VALUE) | flipped test + export unique-workId contract test pass |
| H-04 | J07 tag collided for same-named files without `inputRoot` | hadoop-engineer | path-hash `inputId` in tag | flipped test + new tag test pass |
| H-05 | Undeclared entity references silently deleted | hadoop-engineer | record rejected MALFORMED_RECORD, no XXE | flipped tests pass |
| H-06 | Empty stage output made J09 fail | hadoop-engineer | absent inputs tolerated for J03/J04/J07/J08/J09 | flipped test + empty-manifest contract test pass |
| R2 | `OutputPaths.stageDir` had no caller; CLI used `out=` verbatim | hadoop-engineer | `OutputLocation.resolve/requireFresh` in JobMain; `root=` or validated `out=` | 6-7 new tests in OutputPathsSpec pass |
| F-A | `SKIPPED_UNKNOWN_ELEMENT` counts all non-record start tags, not only top-level elements | hadoop-engineer | not changed; pinned as an observed test and documented | OPEN, minor, needs a human decision |

## Round 2 repairs (human said "fix them all" after the first review)

| ID | Fix | Owner | Verified (orchestrator `sbt -batch check`, EXIT=0: core 399, hadoop 95, ER 11, spark 2, cross-module 102, dataset 43, 0 ignored) |
|---|---|---|---|
| F1 | Required inputs absent => stage fails (`InputRules`); optional (pairs, rejects, topics, institutions, matches, conflicts) tolerated with ABSENT_INPUTS counter and `_stage.json` `absentInputs` | hadoop-engineer | RepairR3Spec + tests/integration/ReducerAndInputRulesIntegrationSpec |
| F4 | Unparsable/out-of-range year: work kept without year + field-level INVALID_VALUE reject + YEAR_UNPARSABLE; R4: ASCII digits only (Arabic-Indic, fullwidth, Devanagari rejected) | hadoop-engineer | RepairR3Spec, RepairR4Spec, AdversarialMissingFieldSpec (first run found the Unicode-digit gap, fixed in R4) |
| F5 | LARGE_GROUP_RECORDS and MAX_GROUP_VALUES counters in J07/J08 (counters only) | hadoop-engineer | RepairR3Spec |
| F6 | J03 counter WORKS_WITHOUT_EXACT_ID; MISSING_KEY_RECORDS only for rejects | hadoop-engineer | ExactIdentifierSpec |
| F-A | SKIPPED_UNKNOWN_ELEMENT counts depth-0 unknown elements only | hadoop-engineer | RepairSpec, RepairR3Spec, AdversarialXmlSpec |
| F8 | Reducer tests: configured reducers, partitioner classes, spread over >1 partition. Deviation: the local runner does not populate TOTAL_LAUNCHED_REDUCES (asserted 0 or configured count; SHUFFLED_MAPS asserted instead). Cluster behaviour UNVERIFIED | test-engineer | ReducerAndInputRulesIntegrationSpec |
| F9 | `.gitignore` rule `datasets/samples/orcid/*.json`; `git check-ignore` confirmed; tracked SAMPLES.md, checksums.sha256, sources.tsv unaffected | build-engineer | git commands observed by the agent |
| F10 | "DEFECT H-0x" test-name prefixes removed; `docs/hadoop-jobs.md` refreshed | test-engineer, documentation-engineer | docs claims read from code, not replayed |

## Round 3 repairs (human said "yes" to the recommended decisions after the second review)

Orchestrator `sbt -batch check` EXIT=0 (core 399, hadoop 105, ER 11, spark 2, cross-module 108, dataset 43, 0 ignored).

| ID | Decision / fix | Owner |
|---|---|---|
| F-R1 | Option A: keep fail-loud. Message now names the empty-upstream-stage case; documented as a KNOWN LIMITATION; pinned by a test (current behaviour, not claimed desirable) | hadoop-engineer, documentation-engineer, test-engineer |
| F-R3 | Optional inputs are per job: only J09 tolerates absent pairs/topics/institutions; all other jobs have none | hadoop-engineer |
| F-R4 | J02 normalizers (OpenAlex, Crossref, ORCID) use the DBLP year rule (ASCII digits in [1000, 9999]; else work kept without year + field-level INVALID_VALUE + YEAR_UNPARSABLE). Out-of-range years no longer reject the whole work | hadoop-engineer |
| F-R5 | Reducer test retitled to what it proves; spread checks for J03/J04. TOTAL_LAUNCHED_REDUCES is still 0 on the local runner, so that clause is vacuous (disclosed) | test-engineer |
| F-R6 | Absent inputs stored structurally (no comma parsing); docs list ABSENT_INPUTS for J09. A display-only comma-joined config key remains for compatibility | hadoop-engineer, documentation-engineer |
| F-R2 | NOT fixed: one `MAX_GROUP_VALUES_R<task>` counter per reducer could exceed Hadoop's counter limit at EMR scale (limit believed ~120, UNVERIFIED). Carried to the S15 cluster check; recorded as a known limitation | deploy/experiment owner |

Test-engineer changed the synthetic input of `ReducerAndInputRulesIntegrationSpec` (works i and i+30 share a DOI) so J04 produces matches whose spread can be observed; pair counts are unchanged.

Decisions kept as recommended: F3 stays at schemaVersion 1 (subject to the human ratifying it in `human-decision.md`), F2 deferral accepted, F7 accepted. `DblpXmlParser` (legacy package) still drops a bad year without a reject; only tightened to ASCII.

## Open items (not repaired)

- Entity-resolution `BoundedLinkageRunner` still reads the legacy `{"type","record"}` format; legacy `DblpMapReduce` is retained for it. Migration is entity-resolution-engineer's work (Phase 5).
- Spark `CoauthorGraphBuilder` reads S05 envelopes, not bare J09 lines. Phase 6, spark-engineer.
- Core has no dedicated CONFLICT reject reason (INVALID_VALUE used) and no field for DBLP ee/url/venue strings, abstracts, or work-to-topic links. domain-engineer, for a decision.
- `CoauthorPairCandidate` gained `positionA/positionB` at schemaVersion 1 without a bump (breaking wire change, no persisted data or other consumers exist). Human to confirm or ask for v2.
- `format-scala.sh` path defect (writes doubled `modules/hadoop/modules/hadoop/...` path, leaves empty dirs such as `tests/modules/hadoop/src/...`). Constitutional, factory-engineer / human.
- Provisional `exact-v1` identity merges same-name authors without ids (300 "Wei Zhang" works map to one researcher). Deliberate until Phase 5.
- J05/J06 deferred: no bounded blocking, no max block size or fallback keys, `OVERSIZE_BLOCK_RECORDS` always 0.
