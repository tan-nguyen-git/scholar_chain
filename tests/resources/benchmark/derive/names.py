"""Candidates of a few terms under the documented name-token-dice-v1 rule (NameSimilarity.scala
doc): NFKD, drop marks, lower-case, split on non-letter-or-digit, exact token matches weight 1,
then initials weight 0.5, score = 2*sum / (|t| + |v|). Usage: names.py <work dir> <assignments>"""
import collections, glob, gzip, json, re, sys, unicodedata

rid_of = {json.loads(l)["mentionId"]: json.loads(l)["researcherId"] for l in open(sys.argv[2])}
names = collections.defaultdict(set)
for p in glob.glob(sys.argv[1] + "/**/part-*.jsonl.gz", recursive=True):
    with gzip.open(p, "rt") as f:
        for line in f:
            for a in json.loads(line)["authors"]:
                r = rid_of.get(a["mentionId"])
                if r: names[r].add(a["rawName"])

def toks(n):
    d = "".join(c for c in unicodedata.normalize("NFKD", n) if not unicodedata.combining(c))
    return [t for t in re.split(r"[^0-9A-Za-zÀ-￿]+", d.lower()) if t]

def score(t, v):
    if not t or not v: return 0.0
    tr, vr = sorted(t), sorted(v)
    exact = 0
    for x in sorted(t):
        if x in vr:
            vr.remove(x); tr.remove(x); exact += 1
    ini = 0
    for short, long in ((tr, vr), (vr, tr)):
        for i in [x for x in list(short) if len(x) == 1]:
            for j, l in enumerate(long):
                if len(l) > 1 and l.startswith(i):
                    long.pop(j); short.remove(i); ini += 1; break
    return 2.0 * (exact + 0.5 * ini) / (len(t) + len(v))

for term in ["Wei Wang", "Ning Chen", "Zygmunt Nobody", "Geoffrey I. Webb", "Michele Migliore",
             "William W. Lytton", "Warren M. Grill 0001", "Mark S. Drew", "Rajeev Ramanath",
             "Jiawei Han 0001", "Xin Jin 0001", "Wei Zhang", "Ming Li"]:
    t = toks(term)
    hits = sorted((max(score(t, toks(n)) for n in ns), r, sorted(ns)) for r, ns in names.items())
    hits = [h for h in hits if h[0] >= 0.75]
    print(term, len(hits), [(round(s, 3), r[:20], n) for s, r, n in hits])
