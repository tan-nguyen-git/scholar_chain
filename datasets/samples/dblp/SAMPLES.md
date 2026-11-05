# DBLP samples

Classification: every file listed in `checksums.sha256` is a REAL SOURCE SAMPLE. Nothing here is synthetic.

| File | Source URL | Retrieved (UTC) | License |
|---|---|---|---|
| `dblp-2026-11-01-sample.xml` | https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz (bytes 0-262143, HTTP Range) | 2026-11-04T21:50:04Z | CC0 1.0 (https://dblp.org/xml/README.txt) |
| `dblp-2023-06-28.dtd` | https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd | 2026-11-04T21:50:06Z | CC0 1.0 (https://dblp.org/xml/README.txt) |

The same rows, in machine-readable form, are in `sources.tsv`. SHA-256 values are in `checksums.sha256`.

## How the sample was made

- `datasets/scripts/fetch-dblp-sample.sh` requested the first 262144 bytes of the pinned monthly release `dblp-2026-11-01.xml.gz`. That prefix has SHA-256 `6b6615c81b9839dab446e0f16ae82128bd740e3760820e34fe931a3efe19c678`. The full release is 1116142729 bytes, with published MD5 `18ad5db59592406ec74289975c4b44cb`.
- `datasets/scripts/lib/dblp_select.py` decompressed the prefix and kept 7 complete records verbatim, as ISO-8859-1 bytes. The selection rule is in `datasets/scripts/lib/linked-set.sh`:
  - set E: the first 2 records in document order
  - set L: the first 5 records with a DOI link, at least 2 authors, and at least one asserted ORCID
- The file keeps the release's own XML declaration, DOCTYPE, and `<dblp>` root.
- The DTD was checked against its published MD5 `96e4283e71886dec2173718957293648` (`dblp-2023-06-28.dtd.md5`).
- The per-record endpoints at `dblp.org/rec` and `dblp.org/search` returned a bot-protection challenge (HTTP 202) on 2026-11-04. They were not used.

## Privacy

The records hold real researcher names and the ORCID iDs that dblp asserts, which are public CC0 bibliographic metadata. They hold no contact data. Use them only for linkage and parser tests.
