"""Apply a seq-to-label suggestion mapping to a copy of packet.csv. The mapping was
model-suggested by the orchestrating model (at the human architect's request) and was then
human-reviewed by the human architect.

Writes packet.filled.csv. Reads packet.csv only. Judges no pair.

Waiver: the converter csv_to_gold_labels.py hard-codes labellerRole HUMAN_ANNOTATOR and
transformationId human.gold-label on the labels made from this output. For the Phase 16 labels
this is waived by the human decision of 2026-11-23 (work order item 17), documented as a waiver,
fields not changed.
Run: python3 -I merge_suggested_labels.py
"""

import csv
import hashlib
import io
import os

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "packet.csv")
DST = os.path.join(HERE, "packet.filled.csv")

SAME = {1,3,4,8,9,12,13,17,22,24,25,28,29,31,32,34,35,36,38,40,41,42,43,44,47,51,54,55,61,63,66,72,75,76,78,80,82,83,84,86,87,88,89,94,103,106,109,112,115,119,120,122,124,125,130,131,138,140,141,144,145,148,149,151,152,154,155,156,159,160,162,163,167,168}
CANNOT = {6, 27, 58}
# Comment only: set_notes.py replaced this note with 'model-assisted, human-reviewed' afterwards.
NOTE = "model-suggested; human review pending"


def label_for(seq):
    if seq in SAME:
        return "SAME"
    if seq in CANNOT:
        return "CANNOT_DETERMINE"
    return "DIFFERENT"


def write(rows, header, fh):
    w = csv.writer(fh, lineterminator="\n")
    w.writerow(header)
    w.writerows(rows)


def main():
    raw = open(SRC, "rb").read()
    with open(SRC, newline="", encoding="utf-8") as f:
        rd = csv.reader(f)
        header = next(rd)
        rows = list(rd)
    # Style check: re-serialising the unchanged source must reproduce it byte for byte.
    buf = io.StringIO(newline="")
    write(rows, header, buf)
    print("roundtrip_identical_to_packet:", buf.getvalue().encode("utf-8") == raw)
    li, ni = header.index("label"), header.index("notes")
    out = []
    for r in rows:
        r = list(r)
        r[li] = label_for(int(r[0]))
        r[ni] = NOTE
        out.append(r)
    with open(DST, "w", newline="", encoding="utf-8") as f:
        write(out, header, f)
    print("sha256:", hashlib.sha256(open(DST, "rb").read()).hexdigest())


main()
