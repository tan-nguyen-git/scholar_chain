```text
STATUS: COMPLETE  
OWNER: dataset-engineer  
WORK ORDER: Obtain authentic nested DBLP scale cohorts from a bounded range of the pinned release, stopping at a maximum 25 MiB retrieval. Record provenance, selection rule, checksums, counts, and validation; do not fetch per-record enrichment for the scale cohorts.

FILES CREATED:
- `datasets/scale-cohorts/dblp-2026-11-01/source-prefix-25m.gz` — 26,214,400 bytes, SHA-256 `fdfcc5608b44a6138b1def1bd4dfcbdc86fb0230dee8f3f7911957f8968cb126`
- `datasets/scale-cohorts/dblp-2026-11-01/dblp-1000.jsonl.gz` — 46,197 bytes, SHA-256 `9c7c7153586c4e51cdf5f16059909d3494601742287a8847dda67ed2ca954fde`
- `datasets/scale-cohorts/dblp-2026-11-01/dblp-10000.jsonl.gz` — 639,436 bytes, SHA-256 `9fd61f95ddc2b15c0504b4eef5ecab8cbf1a935f43f36785449e0f386c5438f1`
- `datasets/scale-cohorts/dblp-2026-11-01/dblp-50000.jsonl.gz` — 4,605,185 bytes, SHA-256 `b90612028f006bd4e7534365d2eeb3fd9e8ca9db45f3038b58172a79d213ee68`
- `datasets/scale-cohorts/dblp-2026-11-01/checksums.sha256`
- `datasets/scale-cohorts/dblp-2026-11-01/README.md`
- `datasets/scripts/build-dblp-scale-cohorts.py`
- `datasets/validation/src/test/scala/scholarchain/datasets/validation/ScaleCohortSpec.scala`

FILES MODIFIED:
- `datasets/dataset-manifest.yaml`
- `datasets/samples/linkage-coverage.md`
- `datasets/samples/orcid/SAMPLES.md`
- `datasets/validation/src/test/scala/scholarchain/datasets/validation/SampleIntegritySpec.scala`

COMMANDS RUN:
- Bounded official retrieval: `curl -fLsS --proto '=https' --max-filesize 26214400 --max-time 120 --connect-timeout 15 -r 0-26214399 -o /private/tmp/dblp-range-25m.gz -w 'http_code=%{http_code} downloaded=%{size_download}\\n' https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz` — observed `http_code=206 downloaded=26214400`; no bytes beyond the first 25 MiB were requested.
- `shasum -a 256 /private/tmp/dblp-range-25m.gz` — observed `fdfcc5608b44a6138b1def1bd4dfcbdc86fb0230dee8f3f7911957f8968cb126`.
- `python3 datasets/scripts/build-dblp-scale-cohorts.py --source datasets/scale-cohorts/dblp-2026-11-01/source-prefix-25m.gz --output-dir datasets/scale-cohorts/dblp-2026-11-01` — observed `source_bytes=26214400`, decompressed prefix `128842949` bytes, `complete_records_examined=81261`, stop at decompressed byte `59366403`, `qualifying_records=50000`.
- `sbt -batch "datasetValidation/test"` — **43 tests passed, 0 failed**.
- `sbt -batch check` — failed during format checks for three Hadoop files and `DoiAuthorLinkageSpec.scala`; Scala 3 parsing also failed in `BoundedLinkageRunner.scala:161` with “end of file expected but `}` found”. These files are owned by other agents and were not modified by dataset-engineer.

Observed cohort counts:

```text
cohort  publications  author_occurrences  coauthor_pairs  authors_with_orcid
1000    1000          2402                1996            176
10000   10000          28941               38938           5533
50000   50000          195000              413585          39022
```

TEST RESULTS: Dataset suite: 43/43 passed. It checks source/cohort checksums, cohort nesting, DOI and multi-author constraints, and recomputed publication, author-occurrence, pair, and ORCID-occurrence counts.
VALIDATION RESULTS: The three deterministic cohorts fit within the 25 MiB source prefix. DOI values and DBLP keys are unique within each cohort. The 50k extraction includes 18,985 incollection, 2,142 book, and 28,873 inproceedings records. No OpenAlex, Crossref, or ORCID enrichment was fetched for scale records. Pair counts are per-publication and uncanonicalized; these samples do not demonstrate distributed performance. The `_690` finding is now classified as missing OpenAlex corroboration for Hlaváč, not a direct contradiction; OpenAlex separately associates another ORCID with Boris Flach.
ASSUMPTIONS: Cohorts use the first N qualifying complete DBLP records by source document order, each with an HTTPS DOI `<ee>` and at least two authors; 1k and 10k are prefixes of the 50k selection.
RISKS: Inputs do not provide distributed runtimes, resource metrics, or canonical coauthor-edge counts. Those require actual pipeline runs.
MANUAL ACTION REQUIRED: None for S03 acquisition.
BLOCKED-ON OWNER: None for dataset acquisition; orchestrator to route the failed full-check findings to the source owners.
BLOCKED-ON EVIDENCE: Only the first 26,214,400 bytes of the official DBLP archive were fetched; the full archive was not downloaded.
NEXT GATE: Use these inputs for the multi-size run after Hadoop/Spark/entity integration passes local validation and paid execution is approved.
```
