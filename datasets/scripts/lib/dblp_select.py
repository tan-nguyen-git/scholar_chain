"""Deterministic DBLP record selection (owner: dataset-engineer, stage S03).

Usage: python3 -I dblp_select.py <range.gz> <out.xml> <max-records>

Decompresses a byte-range prefix of a DBLP release (a truncated gzip stream is expected), walks
the complete records in document order, and writes the selected records verbatim (ISO-8859-1
bytes preserved) inside the release's own XML declaration, DOCTYPE and <dblp> root.

Selection rule (also in datasets/scripts/lib/linked-set.sh and the manifest):
  E = the first 2 records of any type.
  L = the first 5 records of type article, inproceedings or incollection with an <ee> link
      starting https://doi.org/, at least 2 <author> elements, and at least one author with an
      orcid attribute.
  Output = E union L in document order. Prints one selected key per line on stdout.
No network access. Reads only the two given paths.
"""

import re
import sys
import zlib

RECORD_TYPES = (
    "article|inproceedings|proceedings|book|incollection|phdthesis|mastersthesis|www|data"
)
RECORD = re.compile(r"<(" + RECORD_TYPES + r")\s([^>]*)>(.*?)</\1>", re.S)
KEY = re.compile(r'\bkey="([^"]+)"')
DOI_EE = re.compile(r"<ee[^>]*>https://doi\.org/[^<]+</ee>")
AUTHOR = re.compile(r"<author([^>]*)>")
EDGE_COUNT = 2
LINKED_COUNT = 5
LINKED_TYPES = {"article", "inproceedings", "incollection"}


def main() -> int:
    src, out, max_records = sys.argv[1], sys.argv[2], int(sys.argv[3])
    with open(src, "rb") as f:
        raw = f.read()
    # 16 + MAX_WBITS: gzip wrapper. A truncated stream yields the bytes decoded so far.
    text = zlib.decompressobj(16 + zlib.MAX_WBITS).decompress(raw).decode("latin-1")

    lines = text.split("\n", 3)
    if not (lines[0].startswith("<?xml") and lines[1].startswith("<!DOCTYPE dblp")):
        print("unexpected DBLP header", file=sys.stderr)
        return 1
    header = lines[0] + "\n" + lines[1] + "\n"

    selected = []
    edge, linked = 0, 0
    for m in RECORD.finditer(text):
        typ, attrs, body = m.group(1), m.group(2), m.group(3)
        authors = AUTHOR.findall(body)
        is_edge = edge < EDGE_COUNT
        is_linked = (
            linked < LINKED_COUNT
            and typ in LINKED_TYPES
            and DOI_EE.search(body) is not None
            and len(authors) >= 2
            and any("orcid=" in a for a in authors)
        )
        if is_edge:
            edge += 1
        if is_linked:
            linked += 1
        if is_edge or is_linked:
            selected.append((KEY.search(attrs).group(1), m.group(0)))
        if edge >= EDGE_COUNT and linked >= LINKED_COUNT:
            break

    if linked < LINKED_COUNT or len(selected) > max_records:
        print(
            f"selection failed: linked={linked} selected={len(selected)} cap={max_records}",
            file=sys.stderr,
        )
        return 1

    body = header + "<dblp>\n" + "".join(rec + "\n" for _, rec in selected) + "</dblp>\n"
    with open(out, "wb") as f:
        f.write(body.encode("latin-1"))
    for key, _ in selected:
        print(key)
    return 0


if __name__ == "__main__":
    sys.exit(main())
