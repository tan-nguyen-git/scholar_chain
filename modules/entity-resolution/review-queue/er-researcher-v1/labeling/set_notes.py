"""Notes-only update of packet.filled.csv. Usage: python3 -I set_notes.py IN OUT [NEW_NOTES]
With no NEW_NOTES the notes are copied unchanged (round-trip check). Labels are never touched.
"""

import csv
import sys

OLD = "model-suggested; human review pending"


def main():
    src, dst = sys.argv[1], sys.argv[2]
    new = sys.argv[3] if len(sys.argv) > 3 else None
    with open(src, newline="", encoding="utf-8") as f:
        rows = list(csv.reader(f))
    header = rows[0]
    ni = header.index("notes")
    if new is not None:
        for r in rows[1:]:
            if r[ni] != OLD:
                sys.exit("unexpected notes value in seq " + r[0] + ": " + repr(r[ni]))
            r[ni] = new
    with open(dst, "w", newline="", encoding="utf-8") as f:
        csv.writer(f, lineterminator="\n").writerows(rows)


main()
