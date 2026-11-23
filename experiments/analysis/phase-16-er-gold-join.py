#!/usr/bin/env python3
"""Phase 16 group 1 v3 join step: suffix-dependent subset and intervals.
Run: python3 -I phase-16-er-gold-join.py QUEUE LABELS SELECTION_CSV FILTERED_DECISIONS EVAL_REPORT OUT_JSON
Stdlib only. This is a RE-IMPLEMENTATION of the evaluator's definitions (docs/entity-resolution.md section 11),
NOT the evaluator's output. It first reproduces the evaluator's overall confusion cells from the frozen
evaluation-report.json and refuses (exit 2) if they differ.
"""
import csv
import hashlib
import json
import math
import sys


def enc(tag, fields):
    out = b""
    for f in [tag] + list(fields):
        b = f.encode("utf-8")
        out += (str(len(b)) + ":").encode("ascii") + b
    return out


def hyp(pv, m):
    return "scr:v1:" + hashlib.sha256(enc("scholarchain/researcher/v1", [pv, m])).hexdigest()


def binom_cdf(k, n, p):
    return sum(math.comb(n, i) * p**i * (1 - p) ** (n - i) for i in range(0, k + 1))


def cp(k, n, alpha=0.05):
    """Exact Clopper-Pearson two-sided interval by bisection."""
    if n == 0:
        return None
    def bis(f, lo, hi):
        for _ in range(100):
            mid = (lo + hi) / 2
            if f(mid):
                hi = mid
            else:
                lo = mid
        return (lo + hi) / 2
    lower = 0.0 if k == 0 else bis(lambda p: 1 - binom_cdf(k - 1, n, p) >= alpha / 2, 0.0, 1.0)
    upper = 1.0 if k == n else bis(lambda p: binom_cdf(k, n, p) <= alpha / 2, 0.0, 1.0)
    return [round(lower, 4), round(upper, 4)]


def metrics(rows):
    d = [r for r in rows if r["gold"] != "CANNOT_DETERMINE"]
    n = len(d)
    cell = {}
    for r in d:
        cell[(r["gold"], r["outcome"])] = cell.get((r["gold"], r["outcome"]), 0) + 1
    c = lambda g, o: cell.get((g, o), 0)
    tp = c("SAME", "ACCEPTED")
    fp = c("DIFFERENT", "ACCEPTED")
    fn = sum(c("SAME", o) for o in ("REJECTED", "UNRESOLVED", "CONFLICT"))
    tn = c("DIFFERENT", "REJECTED")
    pr = tp / (tp + fp) if tp + fp else None
    rc = tp / (tp + fn) if tp + fn else None
    f1 = 2 * pr * rc / (pr + rc) if pr is not None and rc is not None and pr + rc > 0 else None
    acc = sum(1 for r in d if r["outcome"] in ("ACCEPTED", "REJECTED"))
    rnd = lambda x: None if x is None else round(x, 4)
    return {
        "rows": len(rows), "cannotDetermine": len(rows) - n, "n": n, "tp": tp, "fp": fp, "fn": fn, "tn": tn,
        "precision": rnd(pr), "precisionCI95": cp(tp, tp + fp), "recall": rnd(rc), "recallCI95": cp(tp, tp + fn),
        "f1": rnd(f1), "coverage": rnd(acc / n if n else None),
        "unresolvedRate": rnd(sum(1 for r in d if r["outcome"] == "UNRESOLVED") / n if n else None),
        "conflictRate": rnd(sum(1 for r in d if r["outcome"] == "CONFLICT") / n if n else None),
        "cells": {"%s/%s" % k: v for k, v in sorted(cell.items())},
    }


def main(queue, labels, sel, dec, rep, out):
    items = {}
    for l in open(queue, encoding="utf-8"):
        if l.strip():
            o = json.loads(l)
            items[o["itemId"]] = o
    gold = {}
    for l in open(labels, encoding="utf-8"):
        if l.strip():
            o = json.loads(l)
            gold[o["itemId"]] = o["label"]
    flags = {}
    for r in csv.DictReader(open(sel, encoding="utf-8")):
        flags[r["item_id"]] = (r["suffix_dependent"], r["match_path"], r["name_pattern"])
    by = {}
    for l in open(dec, encoding="utf-8"):
        if l.strip():
            o = json.loads(l)
            by.setdefault((o["sourceRecordId"], o["targetId"]), []).append(o)
    rows = []
    for iid, g in gold.items():
        it = items[iid]
        if it["split"] != "EVALUATION":
            continue
        cand = by[(it["sourceRecordId"], hyp(it["policyVersion"], it["targetId"]))]
        pick = next((d for d in cand if "PAIR_EVIDENCE" in d.get("reasonCodes", [])), cand[0])
        f = flags[iid]
        rows.append({"item": iid, "gold": g, "outcome": pick["decision"], "sampling": it["matchPath"],
                     "suffix": f[0], "cell": f[2]})
    r = json.load(open(rep))["researcherIdentity"]["overall"]
    mine = metrics(rows)
    ok = all(mine[k] == r[k] for k in ("n", "tp", "fp", "fn", "tn")) and mine["cannotDetermine"] == r["cannotDetermineExcluded"]
    res = {"reproducesEvaluatorOverallCells": ok, "overall": mine}
    if not ok:
        print(json.dumps(res, indent=2))
        sys.exit(2)
    res["suffixDependent_1"] = metrics([x for x in rows if x["suffix"] == "1"])
    res["suffixDependent_0"] = metrics([x for x in rows if x["suffix"] == "0"])
    res["suffixDependent_1_byCell"] = {c: metrics([x for x in rows if x["suffix"] == "1" and x["cell"] == c])
                                       for c in sorted({x["cell"] for x in rows if x["suffix"] == "1"})}
    res["labelledRowsEvaluationSplit"] = len(rows)
    with open(out, "w") as fo:
        json.dump(res, fo, indent=2, sort_keys=True)
        fo.write("\n")
    print(json.dumps(res, indent=2, sort_keys=True))


if __name__ == "__main__":
    main(*sys.argv[1:7])
