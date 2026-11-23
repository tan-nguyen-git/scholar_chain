#!/usr/bin/env python3
"""Phase 16 group 1, v3: filter decisions.jsonl down to the decisions EvalMain would look up.

Run: python3 -I phase-16-er-gold-filter-decisions.py QUEUE LABELS DECISIONS OUTDIR
Stdlib only. Streams DECISIONS line by line; never loads it. Writes in OUTDIR:
  decisions-filtered.jsonl   the selected input lines, byte-identical, in original order
  filter-proof.json          counts and checks

Derivation (read from modules/entity-resolution/.../eval/Evaluation.scala, join):
  for every labelled item i of the review queue, EvalMain looks up the decisions d with
    d.sourceRecordId == i.sourceRecordId  and  d.targetId == hypothesisId(policyVersion, i.targetId)
  where hypothesisId(pv, m) = "scr:v1:" + sha256(encodeFields("scholarchain/researcher/v1", [pv, m]))
  (StableIds.scholarChainResearcherId, StableIds.encodeFields: each field is "<utf8 byte length>:" + bytes).
  Only decisions with a targetId enter the lookup. It then takes the first candidate (file order) that has
  reason code PAIR_EVIDENCE, else the first candidate. The filter keeps ALL decisions with a matching key, in
  file order, so that choice is the same. EvalMain also refuses if the decisions hold several policy versions:
  the filter counts distinct policyVersion over the WHOLE file and records it.
The Python hash is checked by the data itself: if it were wrong, labelled keys would not be found.
"""
import hashlib
import json
import sys


def enc(tag, fields):
    out = b""
    for f in [tag] + list(fields):
        b = f.encode("utf-8")
        out += (str(len(b)) + ":").encode("ascii") + b
    return out


def hyp(pv, mention):
    return "scr:v1:" + hashlib.sha256(enc("scholarchain/researcher/v1", [pv, mention])).hexdigest()


def main(queue, labels, decisions, outdir):
    items = {}
    for line in open(queue, encoding="utf-8"):
        if line.strip():
            o = json.loads(line)
            items[o["itemId"]] = o
    labelled = []
    for line in open(labels, encoding="utf-8"):
        if line.strip():
            labelled.append(json.loads(line)["itemId"])
    unknown = [i for i in labelled if i not in items]
    pvs_items = {items[i]["policyVersion"] for i in labelled if i in items}
    if unknown or len(pvs_items) != 1:
        print("REFUSED: unknown labelled items %d, item policy versions %s" % (len(unknown), sorted(pvs_items)))
        sys.exit(2)
    pv = next(iter(pvs_items))
    keys = {}
    for i in labelled:
        it = items[i]
        keys.setdefault((it["sourceRecordId"], hyp(pv, it["targetId"])), []).append(i)
    in_lines = 0
    kept = 0
    policy_versions = {}
    with_target = 0
    per_key = {k: {"n": 0, "pair_evidence": 0} for k in keys}
    with open(outdir + "/decisions-filtered.jsonl", "wb") as out:
        for raw in open(decisions, "rb"):
            if not raw.strip():
                continue
            in_lines += 1
            o = json.loads(raw)
            policy_versions[o.get("policyVersion")] = policy_versions.get(o.get("policyVersion"), 0) + 1
            t = o.get("targetId")
            if t is None:
                continue
            with_target += 1
            k = (o["sourceRecordId"], t)
            if k in per_key:
                out.write(raw if raw.endswith(b"\n") else raw + b"\n")
                kept += 1
                per_key[k]["n"] += 1
                if "PAIR_EVIDENCE" in o.get("reasonCodes", []):
                    per_key[k]["pair_evidence"] += 1
    missing = [keys[k] for k, v in per_key.items() if v["n"] == 0]
    multi = sum(1 for v in per_key.values() if v["n"] > 1)
    no_pe = sum(1 for v in per_key.values() if v["n"] > 0 and v["pair_evidence"] == 0)
    proof = {
        "policyVersionOfItems": pv,
        "labelledItems": len(labelled),
        "distinctLookupKeys": len(keys),
        "inputDecisionLines": in_lines,
        "inputDecisionsWithTargetId": with_target,
        "distinctPolicyVersionsInWholeFile": policy_versions,
        "keptLines": kept,
        "keysWithNoDecision": len(missing),
        "keysWithNoDecisionItemIds": missing[:10],
        "keysWithMoreThanOneDecision": multi,
        "keysWithDecisionsButNoPairEvidence": no_pe,
    }
    with open(outdir + "/filter-proof.json", "w") as f:
        json.dump(proof, f, indent=2, sort_keys=True)
        f.write("\n")
    print(json.dumps(proof, indent=2, sort_keys=True))


if __name__ == "__main__":
    main(*sys.argv[1:5])
