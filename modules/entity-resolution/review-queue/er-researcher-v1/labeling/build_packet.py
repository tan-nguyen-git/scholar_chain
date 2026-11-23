#!/usr/bin/env python3
"""Select the 168-pair gold-set candidate list from the 420-item review queue and build the
human labelling packet. Stdlib only. Run as:  python3 -I build_packet.py

Deterministic: no randomness, no clock. Same inputs give byte-identical outputs.
Reads:   ../review-queue.jsonl, ../review-context.jsonl   (read only)
Writes:  packet.csv, packet.md        (display facts only, blank label column)
         selection-manifest.csv       (cell and suffix flag per item; for later reporting.
                                       Do NOT open it before labelling: it names the sampling path.)
This script creates no label and never reads a score, decision or rule name (the queue has none).

SELECTION RULE (selection-rule-v1)
1. Candidates: items with split == EVALUATION (289 of 420).
2. Cell of an item = (matchPath, name pattern). matchPath is a field of the queue item. The name
   pattern is computed only from the two names as displayed:
     BOTH_SUF_EQ                 both names end in a 4-digit DBLP suffix, same base name, same suffix
     BOTH_SUF_SAMEBASE_DIFFNUM   both suffixed, same base name, different suffix
     BOTH_SUF_DIFFBASE           both suffixed, different base names
     ONE_SUF                     exactly one name is suffixed
     NO_SUF_EQ / NO_SUF_DIFF     neither suffixed; names equal / different
3. Quota per cell by integer water-filling to N = 168: every cell gets the same share; a cell with
   fewer items than the share is taken whole and its unused share is redistributed to the rest;
   the final remainder (fewer than one item per cell) goes one each to the cells with the most
   candidates, ties broken by cell key.
4. Inside a cell the items with the smallest sha256("scholarchain/er/gold-select/v1|" + itemId)
   are taken.
5. Display order of the packet: ascending sha256("scholarchain/er/gold-order/v1|" + itemId).
6. suffix_dependent = 1 for EXACT_ID items whose cell is BOTH_SUF_EQ or BOTH_SUF_SAMEBASE_DIFFNUM.
   This is a superset of the strata DBLP_PERSON_LABEL_EQUAL (suffixed) and
   DBLP_PERSON_LABEL_DIFFERENT_SUFFIX; the queue item does not store its stratum.
"""
import csv
import hashlib
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
QDIR = os.path.dirname(HERE)
N = 168
SUF = re.compile(r"^(.*\S)\s+(\d{4})$")


def h(tag, item_id):
    return hashlib.sha256((tag + "|" + item_id).encode("utf-8")).hexdigest()


def name_pattern(a, b):
    ma, mb = SUF.match(a), SUF.match(b)
    if ma and mb:
        if ma.group(1) == mb.group(1):
            return "BOTH_SUF_EQ" if ma.group(2) == mb.group(2) else "BOTH_SUF_SAMEBASE_DIFFNUM"
        return "BOTH_SUF_DIFFBASE"
    if ma or mb:
        return "ONE_SUF"
    return "NO_SUF_EQ" if a == b else "NO_SUF_DIFF"


def read_jsonl(p):
    with open(p, encoding="utf-8") as f:
        return [json.loads(l) for l in f if l.strip()]


def allocate(sizes, n):
    """sizes: dict cell -> available. Integer water-filling, deterministic."""
    if sum(sizes.values()) < n:
        sys.exit("not enough candidates")
    quota = {}
    open_cells = dict(sizes)
    remaining = n
    while open_cells:
        share = remaining // len(open_cells)
        small = {c: s for c, s in open_cells.items() if s <= share}
        if not small:
            break
        for c, s in small.items():
            quota[c] = s
            remaining -= s
            del open_cells[c]
    if open_cells:
        share = remaining // len(open_cells)
        extra = remaining - share * len(open_cells)
        order = sorted(open_cells, key=lambda c: (-open_cells[c], c))
        for i, c in enumerate(order):
            quota[c] = share + (1 if i < extra else 0)
    assert sum(quota.values()) == n
    assert all(quota[c] <= sizes[c] for c in quota)
    return quota


def main():
    queue = read_jsonl(os.path.join(QDIR, "review-queue.jsonl"))
    ctx = {x["itemId"]: x for x in read_jsonl(os.path.join(QDIR, "review-context.jsonl"))}
    cand = {}
    for it in queue:
        if it["split"] != "EVALUATION":
            continue
        c = ctx[it["itemId"]]
        pat = name_pattern(c["source"]["name"], c["target"]["name"])
        cand.setdefault((it["matchPath"], pat), []).append(it["itemId"])
    quota = allocate({k: len(v) for k, v in cand.items()}, N)
    chosen = []
    for cell in sorted(cand):
        ids = sorted(cand[cell], key=lambda i: h("scholarchain/er/gold-select/v1", i))
        chosen += [(i, cell) for i in ids[: quota[cell]]]
    assert len(chosen) == N and len({i for i, _ in chosen}) == N
    chosen.sort(key=lambda t: h("scholarchain/er/gold-order/v1", t[0]))

    def side(s):
        return [
            s["name"],
            s["position"],
            s["teamSize"],
            s["title"],
            s["year"],
            s["venueKey"],
            "; ".join(s["coauthors"]),
            s["sourceRef"]["source"] + ":" + s["sourceRef"]["recordId"],
        ]

    cols = ["name", "position", "team_size", "title", "year", "venue", "coauthors", "source_ref"]
    head = ["seq", "item_id"] + ["A_" + c for c in cols] + ["B_" + c for c in cols]
    head += ["label", "notes"]
    with open(os.path.join(HERE, "packet.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(head)
        for n, (i, _) in enumerate(chosen, 1):
            c = ctx[i]
            w.writerow([n, i] + side(c["source"]) + side(c["target"]) + ["", ""])

    with open(os.path.join(HERE, "selection-manifest.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["seq", "item_id", "match_path", "name_pattern", "suffix_dependent"])
        for n, (i, cell) in enumerate(chosen, 1):
            dep = int(cell[0] == "EXACT_ID" and cell[1] in ("BOTH_SUF_EQ", "BOTH_SUF_SAMEBASE_DIFFNUM"))
            w.writerow([n, i, cell[0], cell[1], dep])

    out = [
        "# ER gold-set labelling packet, er-researcher-v1, 168 pairs",
        "",
        "Task: for each pair, decide whether side A and side B are the SAME researcher. "
        "Write exactly one of `SAME`, `DIFFERENT`, `CANNOT_DETERMINE` in the `label` column of "
        "`packet.csv` (this page is only a reading view). `notes` is optional free text.",
        "",
        "WARNING, the homonym suffix is visible. DBLP names such as `Jun Zhou 0014` show DBLP's own "
        "disambiguation number, and the resolver's rule 5 trusts that number. If you rely on it your "
        "label will agree with the rule by construction. Decide for yourself whether to rely on it; "
        "pairs that depend on it are flagged internally and are reported separately.",
        "",
        "The pairs are in a neutral hash order. Nothing here shows a score, a decision or a rule. "
        "Do not open `selection-manifest.csv` before you have finished labelling.",
        "",
    ]
    for n, (i, _) in enumerate(chosen, 1):
        c = ctx[i]
        out.append("## %d  `%s`" % (n, i))
        out.append("")
        for tag, s in (("A", c["source"]), ("B", c["target"])):
            out.append(
                "- %s: **%s**, position %s of %s, %s, %s" % (tag, s["name"], s["position"], s["teamSize"], s["year"], s["venueKey"])
            )
            out.append("  - title: %s" % s["title"])
            out.append("  - coauthors: %s" % ("; ".join(s["coauthors"]) or "(none)"))
            out.append("  - source: %s:%s" % (s["sourceRef"]["source"], s["sourceRef"]["recordId"]))
        out.append("- label (write it in packet.csv): ______")
        out.append("")
    with open(os.path.join(HERE, "packet.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(out))

    print("candidates (EVALUATION):", sum(len(v) for v in cand.values()))
    print("cell\tavailable\tselected")
    for cell in sorted(cand):
        print("%s|%s\t%d\t%d" % (cell[0], cell[1], len(cand[cell]), quota[cell]))
    by_path = {}
    for _, cell in chosen:
        by_path[cell[0]] = by_path.get(cell[0], 0) + 1
    print("by matchPath:", json.dumps(by_path, sort_keys=True))
    print("suffix_dependent:", sum(1 for _, c in chosen if c[0] == "EXACT_ID" and c[1] in ("BOTH_SUF_EQ", "BOTH_SUF_SAMEBASE_DIFFNUM")))


if __name__ == "__main__":
    main()
