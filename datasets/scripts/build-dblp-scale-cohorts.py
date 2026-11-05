#!/usr/bin/env python3
"""Build nested bounded DBLP scale cohorts from a verified official gzip prefix.

No network access. The input is the exact first 25 MiB of the pinned release, stored under
datasets/scale-cohorts/dblp-2026-11-01/. Selection is source document order, limited to the first
50,000 complete article/inproceedings/incollection/proceedings/book/thesis records with a DOI in
an <ee> link and at least two <author> elements. Outputs are nested, field-reduced JSONL gzip
cohorts; every author occurrence and DOI is retained, including missing ORCIDs.
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import html
import json
import re
import zlib
from pathlib import Path

EXPECTED_BYTES = 25 * 1024 * 1024
EXPECTED_SHA256 = "fdfcc5608b44a6138b1def1bd4dfcbdc86fb0230dee8f3f7911957f8968cb126"
COHORTS = (1_000, 10_000, 50_000)
RECORD = re.compile(
    r"<(article|inproceedings|incollection|proceedings|book|phdthesis|mastersthesis)\s([^>]*)>(.*?)</\1>",
    re.S,
)
DOI = re.compile(r"<ee[^>]*>https://doi\.org/([^<\s]+)</ee>")
AUTHOR = re.compile(r"<author([^>]*)>(.*?)</author>", re.S)
TITLE = re.compile(r"<title[^>]*>(.*?)</title>", re.S)
YEAR = re.compile(r"<year[^>]*>(.*?)</year>", re.S)


def selected_records(source: Path) -> tuple[list[dict[str, object]], int, int, int]:
    raw = source.read_bytes()
    digest = hashlib.sha256(raw).hexdigest()
    if len(raw) != EXPECTED_BYTES or digest != EXPECTED_SHA256:
        raise SystemExit(
            f"source prefix mismatch: bytes={len(raw)} sha256={digest}; "
            f"expected bytes={EXPECTED_BYTES} sha256={EXPECTED_SHA256}"
        )
    decompressed = zlib.decompressobj(16 + zlib.MAX_WBITS).decompress(raw)
    text = decompressed.decode("latin-1")
    rows: list[dict[str, object]] = []
    scanned_records = 0
    parsed_through = 0
    for match in RECORD.finditer(text):
        scanned_records += 1
        kind, attrs, body = match.groups()
        doi_match = DOI.search(body)
        if not doi_match:
            continue
        author_matches = AUTHOR.findall(body)
        if len(author_matches) < 2:
            continue
        key_match = re.search(r'\bkey="([^"]+)"', attrs)
        if not key_match:
            continue
        title_match, year_match = TITLE.search(body), YEAR.search(body)
        authors: list[dict[str, str | None]] = []
        for author_attrs, name in author_matches:
            orcid_match = re.search(r'\borcid="([^"]+)"', author_attrs)
            authors.append(
                {
                    "name": html.unescape(name),
                    "orcid": orcid_match.group(1) if orcid_match else None,
                }
            )
        rows.append(
            {
                "dblp_key": key_match.group(1),
                "doi": doi_match.group(1).lower(),
                "record_type": kind,
                "title": html.unescape(title_match.group(1)) if title_match else None,
                "year": html.unescape(year_match.group(1)) if year_match else None,
                "authors": authors,
            }
        )
        parsed_through = match.end()
        if len(rows) == COHORTS[-1]:
            break
    return rows, scanned_records, parsed_through, len(decompressed)


def write_cohort(outdir: Path, n: int, rows: list[dict[str, object]]) -> tuple[int, int, int, int]:
    selected = rows[:n]
    path = outdir / f"dblp-{n}.jsonl.gz"
    with path.open("wb") as base:
        with gzip.GzipFile(filename="", mode="wb", fileobj=base, mtime=0) as gz:
            for row in selected:
                gz.write((json.dumps(row, ensure_ascii=False, sort_keys=True) + "\n").encode("utf-8"))
    authors = sum(len(row["authors"]) for row in selected)
    pairs = sum(len(row["authors"]) * (len(row["authors"]) - 1) // 2 for row in selected)
    with_orcid = sum(bool(author["orcid"]) for row in selected for author in row["authors"])
    return len(selected), authors, pairs, with_orcid


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    rows, scanned_records, parsed_through, decompressed_bytes = selected_records(args.source)
    if len(rows) < COHORTS[-1]:
        raise SystemExit(f"prefix yielded only {len(rows)} qualifying works; 50,000 not reached")
    args.output_dir.mkdir(parents=True, exist_ok=True)
    print(
        f"source_bytes={EXPECTED_BYTES} source_sha256={EXPECTED_SHA256} "
        f"decompressed_prefix_bytes={decompressed_bytes} complete_records_examined={scanned_records} "
        f"parsed_through_decompressed_byte={parsed_through} qualifying_records={len(rows)}"
    )
    print("cohort\tpublications\tauthor_occurrences\tcoauthor_pairs\tauthors_with_orcid")
    for n in COHORTS:
        publications, authors, pairs, with_orcid = write_cohort(args.output_dir, n, rows)
        print(f"{n}\t{publications}\t{authors}\t{pairs}\t{with_orcid}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
