#!/usr/bin/env python3
"""Convert a filled label CSV (packet.filled.csv for er-researcher-v1) into a GoldLabel JSONL
(docs/entity-resolution.md section 10). Stdlib only. Run as:  python3 -I csv_to_gold_labels.py ...

The labellerRole (HUMAN_ANNOTATOR) and transformationId (human.gold-label) values written by this
tool are hard-coded. For the Phase 16 labels (model-suggested, human-reviewed) they overstate who
annotated the pairs; this is waived by the human decision of 2026-11-23 (work order item 17),
documented as a waiver, fields not changed.

  python3 -I csv_to_gold_labels.py --csv packet-filled.csv --queue ../review-queue.jsonl \
      --out gold-labels.jsonl --labelled-at 2026-11-24T10:00:00Z [--run-id run-<uuid>] [--allow-partial]

This tool never invents a label. It copies whatever `label` cell it is given (for er-researcher-v1 the cells were
model-suggested and human-reviewed), verbatim, only when it is
exactly SAME, DIFFERENT or CANNOT_DETERMINE (surrounding whitespace is ignored, case is not).
It refuses (exit 2, nothing written) on: an unknown or duplicate itemId, a label outside the three
values, a blank label (unless --allow-partial, which drops blank rows and says how many), a
malformed --labelled-at or --run-id, or a CSV without the item_id/label columns.
--labelled-at is required: the time is the human's statement, not a clock read by this tool.
"""
import argparse
import csv
import json
import re
import sys
import uuid

ALLOWED = ("SAME", "DIFFERENT", "CANNOT_DETERMINE")
INSTANT = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$")
RUN_ID = re.compile(r"^run-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")


def refuse(msg):
    sys.stderr.write("CONVERSION REFUSED: " + msg + "\n")
    sys.exit(2)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--csv", required=True)
    ap.add_argument("--queue", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--labelled-at", required=True)
    ap.add_argument("--run-id")
    ap.add_argument("--allow-partial", action="store_true")
    a = ap.parse_args()

    if not INSTANT.match(a.labelled_at):
        refuse("--labelled-at must be an ISO-8601 UTC instant such as 2026-11-24T10:00:00Z")
    run_id = a.run_id or "run-" + str(uuid.uuid4())
    if not RUN_ID.match(run_id):
        refuse("--run-id must look like run-<uuid>")

    queue = {}
    with open(a.queue, encoding="utf-8") as f:
        for line in f:
            if line.strip():
                it = json.loads(line)
                queue[it["itemId"]] = it

    with open(a.csv, encoding="utf-8", newline="") as f:
        rd = csv.DictReader(f)
        if not rd.fieldnames or "item_id" not in rd.fieldnames or "label" not in rd.fieldnames:
            refuse("CSV needs item_id and label columns")
        rows = list(rd)

    errors, seen, out, blank = [], set(), [], 0
    for n, r in enumerate(rows, 2):
        iid = (r.get("item_id") or "").strip()
        if iid not in queue:
            errors.append("line %d: unknown itemId %r" % (n, iid))
            continue
        if iid in seen:
            errors.append("line %d: duplicate itemId %s" % (n, iid))
            continue
        seen.add(iid)
        lab = (r.get("label") or "").strip()
        if lab == "":
            blank += 1
            if not a.allow_partial:
                errors.append("line %d: missing label for %s" % (n, iid))
            continue
        if lab not in ALLOWED:
            errors.append("line %d: label %r is not one of %s" % (n, lab, "/".join(ALLOWED)))
            continue
        it = queue[iid]
        out.append(
            {
                "schemaVersion": 1,
                "itemId": iid,
                "label": lab,
                "labellerRole": "HUMAN_ANNOTATOR",
                "labelledAt": a.labelled_at,
                "notes": (r.get("notes") or "").strip(),
                "provenance": {
                    "codeVersion": None,
                    "pipelineRunId": run_id,
                    "schemaVersion": 1,
                    "sources": [it["sourceRef"], it["targetRef"]],
                    "transformationId": "human.gold-label",
                    "transformationVersion": "1.0.0",
                },
            }
        )
    if errors:
        refuse("%d problem(s), nothing written:\n  " % len(errors) + "\n  ".join(errors[:50]))
    if not out:
        refuse("no labelled rows")
    with open(a.out, "w", encoding="utf-8") as f:
        for o in out:
            f.write(json.dumps(o, sort_keys=True, separators=(",", ":"), ensure_ascii=False) + "\n")
    counts = {k: sum(1 for o in out if o["label"] == k) for k in ALLOWED}
    print("wrote %d labels to %s (blank rows dropped: %d)" % (len(out), a.out, blank))
    print("counts: " + json.dumps(counts, sort_keys=True))
    print("pipelineRunId: " + run_id)
    if len(out) != 168:
        print("NOTE: %d labels, not 168. See README.md" % len(out))


if __name__ == "__main__":
    main()
