"""Independent derivation of DBLP 1k benchmark labels from the UPSTREAM inputs of the Spark run
(Hadoop work JSONL and the entity-resolution cluster assignments), not from the Spark parquet under
test. Usage: python3 -I derive.py <hadoop work dir> <cluster-assignments.jsonl>"""
import collections
import glob
import gzip
import json
import sys

work_dir, assign_path = sys.argv[1], sys.argv[2]
rid_of = {}
for line in open(assign_path):
    a = json.loads(line)
    rid_of[a["mentionId"]] = a["researcherId"]

works = []
for p in sorted(glob.glob(work_dir + "/**/part-*.jsonl.gz", recursive=True)):
    with gzip.open(p, "rt") as f:
        for line in f:
            works.append(json.loads(line))

names = collections.defaultdict(set)
by_year = collections.defaultdict(list)
for w in works:
    team = []
    for a in w["authors"]:
        r = rid_of.get(a["mentionId"])
        if r is None:
            continue
        names[r].add(a["rawName"])
        team.append(r)
    by_year[w.get("year")].append((w["workId"], team, len(w["authors"])))

def window(years):
    pubs = collections.defaultdict(set)
    co = collections.defaultdict(set)
    maxco = collections.defaultdict(int)
    edges = collections.defaultdict(int)
    for y in years:
        for wid, team, n in by_year.get(y, []):
            members = sorted(set(team))
            for r in members:
                pubs[r].add(wid)
                maxco[r] = max(maxco[r], len(members) - 1)
                for s in members:
                    if s != r:
                        co[r].add(s)
            for i in range(len(members)):
                for j in range(i + 1, len(members)):
                    edges[(members[i], members[j])] += 1
    return pubs, co, maxco, edges

mode = sys.argv[3] if len(sys.argv) > 3 else "summary"
for label, years in [("yearly-2014", [2014]), ("range-2015-2018", [2015, 2016, 2017, 2018])]:
    pubs, co, maxco, edges = window(years)
    print("==", label, "researchers with a work:", len(pubs), "edges:", len(edges))
    top = sorted(co.items(), key=lambda kv: (-len(kv[1]), kv[0]))[:8]
    for r, cs in top:
        print("  C_r", len(cs), "pubs", len(pubs[r]), "maxco", maxco[r], r, sorted(names[r]))
    tm = sorted(maxco.items(), key=lambda kv: (-kv[1], kv[0]))[:3]
    for r, m in tm:
        print("  maxco", m, r, sorted(names[r]))
    heavy = sorted(edges.items(), key=lambda kv: (-kv[1], kv[0]))[:5]
    for (a, b), n in heavy:
        print("  edge", n, a, sorted(names[a]), b, sorted(names[b]))

# namesakes: one raw name carried by two or more researchers
carriers = collections.defaultdict(set)
for r, ns in names.items():
    for n in ns:
        carriers[n.lower()].add(r)
multi = sorted((n, rs) for n, rs in carriers.items() if len(rs) > 1)
print("== raw names carried by more than one researcher:", len(multi))
for n, rs in multi[:15]:
    print("  ", n, sorted(rs))
print("== total works", len(works), "researchers", len(names))

import re, unicodedata
def toks(n):
    d = unicodedata.normalize("NFKD", n)
    d = "".join(c for c in d if not unicodedata.combining(c)).lower()
    return [t for t in re.split(r"[^\w]+|_", d) if t]
groups = collections.defaultdict(set)
for r, ns in names.items():
    for n in ns:
        t = [x for x in toks(n) if not x.isdigit()]
        if len(t) >= 2:
            groups[(t[0], t[-1])].add(r)
print("== (first, last) token groups with two or more researchers:")
for k, rs in sorted(groups.items()):
    if len(rs) > 1:
        print("  ", k, [(r, sorted(names[r])) for r in sorted(rs)])

def components(edges, nodes):
    adj = collections.defaultdict(set)
    for (a, b) in edges:
        adj[a].add(b); adj[b].add(a)
    seen, sizes = set(), []
    for n in sorted(nodes):
        if n in seen: continue
        stack, size = [n], 0
        seen.add(n)
        while stack:
            x = stack.pop(); size += 1
            for y in adj[x]:
                if y not in seen:
                    seen.add(y); stack.append(y)
        sizes.append(size)
    return adj, sizes

def bfs(adj, a, b):
    prev = {a: None}
    frontier = [a]
    while frontier:
        nxt = []
        for x in frontier:
            for y in sorted(adj[x]):
                if y not in prev:
                    prev[y] = x; nxt.append(y)
        frontier = nxt
    if b not in prev: return None
    path = [b]
    while prev[path[-1]] is not None: path.append(prev[path[-1]])
    return list(reversed(path))

for label, years in [("yearly-2014", [2014]), ("range-2015-2018", [2015, 2016, 2017, 2018]), ("yearly-2010", [2010])]:
    pubs, co, maxco, edges = window(years)
    adj, sizes = components(edges, pubs.keys())
    print("==", label, "components", len(sizes), "largest", max(sizes) if sizes else 0,
          "singletons", sum(1 for s in sizes if s == 1))
    # pairs at distance 2 and 3 from the top-breadth researcher, with how many shortest paths exist
    top = sorted(co.items(), key=lambda kv: (-len(kv[1]), kv[0]))[0][0]
    dist = {top: 0}; count = {top: 1}; frontier = [top]
    while frontier:
        nxt = []
        for x in frontier:
            for y in adj[x]:
                if y not in dist:
                    dist[y] = dist[x] + 1; count[y] = count[x]; nxt.append(y)
                elif dist[y] == dist[x] + 1:
                    count[y] += count[x]
        frontier = nxt
    for d in (2, 3):
        cands = sorted(r for r, k in dist.items() if k == d and count[r] == 1)
        for r in cands[:2]:
            print("  dist", d, "unique path", [(x, sorted(names[x])) for x in bfs(adj, top, r)])
    far = [r for r in pubs if r not in dist]
    if far:
        r = sorted(far)[0]
        print("  unreachable from top:", r, sorted(names[r]))
