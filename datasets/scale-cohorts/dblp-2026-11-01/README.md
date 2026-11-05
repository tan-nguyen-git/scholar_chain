# Bounded DBLP scale cohorts

These nested cohorts are extracted from a bounded prefix of the pinned official DBLP release. They are distinct from the 7-record DBLP linkage sample and do not include OpenAlex, Crossref, or ORCID enrichment for every record.

## Acquisition and reproducibility

- Official source: [DBLP release archive](https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz)
- Release: `2026-11-01`; the full archive is 1,116,142,729 bytes and was not downloaded.
- Range requested: `bytes=0-26214399` (25 MiB), HTTP `206`, exactly 26,214,400 compressed bytes.
- Stored prefix: `source-prefix-25m.gz`; SHA-256 `fdfcc5608b44a6138b1def1bd4dfcbdc86fb0230dee8f3f7911957f8968cb126`.
- The bounded prefix expands to 128,842,949 bytes. The parser examined 81,261 complete DBLP records and stopped at decompressed byte 59,366,403 when it had selected 50,000 qualifying works.
- Builder: `datasets/scripts/build-dblp-scale-cohorts.py` (Python standard library only). Rebuild with:

  ```sh
  python3 datasets/scripts/build-dblp-scale-cohorts.py \
    --source datasets/scale-cohorts/dblp-2026-11-01/source-prefix-25m.gz \
    --output-dir datasets/scale-cohorts/dblp-2026-11-01
  ```

The builder verifies the exact source-prefix byte count and SHA-256 before parsing. It selects complete `article`, `inproceedings`, `incollection`, `proceedings`, `book`, `phdthesis`, or `mastersthesis` records in DBLP document order, where the `<ee>` DOI is an `https://doi.org/` URL and there are at least two `<author>` elements. It stops after 50,000 qualifying records. Output is UTF-8 JSON Lines in deterministic gzip files. Each output record retains the DBLP key, DOI, DBLP type, title, year, and ordered author names and ORCID attributes. These are source-derived records, not synthetic fixtures. The listed DOI values were unique within all three extracted cohorts; no selected record lacked a title or year.

## Observed cohorts

| Cohort | Publications | Author occurrences | Publication-level coauthor pairs | Author occurrences with ORCID |
|---:|---:|---:|---:|---:|
| 1,000 | 1,000 | 2,402 | 1,996 | 176 |
| 10,000 | 10,000 | 28,941 | 38,938 | 5,533 |
| 50,000 | 50,000 | 195,000 | 413,585 | 39,022 |

The smaller cohorts are exact prefixes of the 50,000-record deterministic selection. Pair counts are calculated per publication as `n * (n - 1) / 2` and are not canonicalized across publications or author identities. They are suitable for reproducible pipeline input-size comparisons, not a claim of unique coauthor edges. SHA-256 values for the source prefix and each derived cohort are in `checksums.sha256`.

All three cohorts had unique DBLP keys and DOI values and non-empty title and year fields. The 50,000 cohort contained 18,985 incollection, 2,142 book, and 28,873 inproceedings records. The parser observed 39,022 author occurrences with a DBLP ORCID attribute; authors without an ORCID remain in the records.

These counts show bounded input availability only. They do not demonstrate distributed execution, scaling behavior, graph enrichment coverage, or performance. Those require actual distributed runs and their runtime/resource metrics, recorded separately by the experiment owner.
