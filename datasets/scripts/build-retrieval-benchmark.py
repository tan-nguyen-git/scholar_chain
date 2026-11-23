#!/usr/bin/env python3
"""Deterministic builder of the ScholarChain retrieval and answer benchmark (stage S03, Phase 16).

No LLM and no network. Questions and labels are computed by fixed rules from graph facts that are
themselves computed from committed inputs:

  1. datasets/scale-cohorts/dblp-2026-11-01/dblp-10000.jsonl.gz (checksum verified before use)
  2. the known 5-researcher graph, whose facts are copied from
     tests/resources/benchmark/v1/known-graph.json (derivationRules) and
     tests/end-to-end/RuntimeWorlds.scala (names). Read only.

Usage (repository root, standard library only):
  python3 -I datasets/scripts/build-retrieval-benchmark.py \
      --cohort datasets/scale-cohorts/dblp-2026-11-01 \
      --output-dir datasets/benchmarks/retrieval-answer-v1

Same inputs and same --seed give byte-identical outputs. All "random" choices are an ordering by
sha256(seed | stream | candidate key); no random module is used.
"""
import argparse
import collections
import csv
import gzip
import hashlib
import json
import math
import os
import sys

BENCHMARK_VERSION = "1.0.0"
BENCHMARK_ID = "scholarchain-retrieval-answer-benchmark"
GENERATOR_VERSION = "1"
DEFAULT_SEED = 20261123
REVIEW_FRACTION = 0.10
TOP_K = 10

WINDOWS = {
    "all": None,
    "yearly-2014": (2014, 2014),
    "range-2015-2018": (2015, 2018),
}
# questions per (template, window) on the DBLP cohort
N_COAUTHORS = 5
N_ABSTAIN = 2
N_PATH = 5
N_COMMUNITY = 3
COMMUNITY_MIN, COMMUNITY_MAX = 3, 40
PATH_ENUM_CAP = 20


def h(seed, stream, key):
    return hashlib.sha256(f"{seed}|{stream}|{key}".encode("utf-8")).hexdigest()


def pick(seed, stream, candidates, n):
    """Deterministic selection: order candidates by hash, take n, then sort for stable output."""
    ordered = sorted(candidates, key=lambda c: (h(seed, stream, c), c))
    return ordered[:n]


class Graph:
    def __init__(self):
        self.adj = collections.defaultdict(dict)  # node -> {nbr: [work keys]}
        self.works_of = collections.defaultdict(set)
        self.orcid = {}

    def add_work(self, work_key, persons):
        persons = sorted(set(persons))
        for p in persons:
            self.works_of[p].add(work_key)
        for i, a in enumerate(persons):
            for b in persons[i + 1:]:
                self.adj[a].setdefault(b, []).append(work_key)
                self.adj[b].setdefault(a, []).append(work_key)

    def nodes(self):
        return sorted(self.adj)

    def weight(self, a, b):
        return len(set(self.adj[a].get(b, [])))

    def components(self):
        seen, comps = set(), []
        for n in self.nodes():
            if n in seen:
                continue
            comp, stack = [], [n]
            seen.add(n)
            while stack:
                u = stack.pop()
                comp.append(u)
                for v in self.adj[u]:
                    if v not in seen:
                        seen.add(v)
                        stack.append(v)
            comps.append(sorted(comp))
        comps.sort(key=lambda c: (-len(c), c[0]))
        return comps


def load_cohort(cohort_dir, name="dblp-10000.jsonl.gz"):
    path = os.path.join(cohort_dir, name)
    want = None
    for line in open(os.path.join(cohort_dir, "checksums.sha256"), encoding="utf-8"):
        digest, fn = line.split()
        if fn == name:
            want = digest
    raw = open(path, "rb").read()
    got = hashlib.sha256(raw).hexdigest()
    if want is None or got != want:
        sys.exit(f"FAILED: checksum of {name} is {got}, expected {want}")
    recs = [json.loads(l) for l in gzip.decompress(raw).decode("utf-8").splitlines()]
    return recs, got


def window_graph(recs, win):
    g = Graph()
    for r in recs:
        y = int(r["year"])
        if win is not None and not (win[0] <= y <= win[1]):
            continue
        persons = []
        for a in r["authors"]:
            persons.append(a["name"])
            if a.get("orcid"):
                g.orcid.setdefault(a["name"], set()).add(a["orcid"])
        g.add_work(r["dblp_key"], persons)
    return g


def bfs(g, src):
    dist, sigma, order = {src: 0}, {src: 1}, [src]
    for u in order:
        for v in sorted(g.adj[u]):
            if v not in dist:
                dist[v] = dist[u] + 1
                sigma[v] = 0
                order.append(v)
            if dist[v] == dist[u] + 1:
                sigma[v] += sigma[u]
    return dist, sigma


def enum_paths(g, src, dst, dist_src, dist_dst, cap):
    D = dist_src[dst]
    out = []

    def rec(u, path):
        if len(out) >= cap:
            return
        if u == dst:
            out.append(list(path))
            return
        for v in sorted(g.adj[u]):
            if v in dist_dst and dist_src.get(v) == dist_src[u] + 1 and dist_src[v] + dist_dst[v] == D:
                path.append(v)
                rec(v, path)
                path.pop()

    rec(src, [src])
    return out


def articulation(g):
    """Iterative Tarjan. Returns {node: size of everything cut off from the largest remaining piece}."""
    disc, low, sub, parent = {}, {}, {}, {}
    cut = {}
    t = 0
    for root in g.nodes():
        if root in disc:
            continue
        comp_nodes = []
        pieces = collections.defaultdict(list)  # node -> sizes of separated child subtrees
        children = collections.defaultdict(int)
        disc[root] = low[root] = t
        t += 1
        parent[root] = None
        stack = [(root, iter(sorted(g.adj[root])))]
        sub[root] = 1
        comp_nodes.append(root)
        while stack:
            u, it = stack[-1]
            advanced = False
            for v in it:
                if v not in disc:
                    parent[v] = u
                    disc[v] = low[v] = t
                    t += 1
                    sub[v] = 1
                    comp_nodes.append(v)
                    children[u] += 1
                    stack.append((v, iter(sorted(g.adj[v]))))
                    advanced = True
                    break
                elif v != parent[u]:
                    low[u] = min(low[u], disc[v])
            if advanced:
                continue
            stack.pop()
            p = parent[u]
            if p is not None:
                sub[p] += sub[u]
                low[p] = min(low[p], low[u])
                if low[u] >= disc[p]:
                    pieces[p].append(sub[u])
        size = len(comp_nodes)
        for u in comp_nodes:
            ps = pieces.get(u, [])
            is_art = (u == root and children[u] > 1) or (u != root and len(ps) >= 1)
            if not is_art:
                continue
            rest = size - 1 - sum(ps)
            allp = ps + ([rest] if u != root and rest > 0 else [])
            cut[u] = size - 1 - max(allp)
    return cut


def label_propagation(g, max_iter=50):
    """Deterministic asynchronous weighted label propagation. Ties go to the smallest label."""
    label = {n: n for n in g.nodes()}
    order = g.nodes()
    converged = False
    for _ in range(max_iter):
        changed = False
        for n in order:
            score = collections.defaultdict(int)
            for m in g.adj[n]:
                score[label[m]] += g.weight(n, m)
            best = sorted(score.items(), key=lambda kv: (-kv[1], kv[0]))[0][0]
            if best != label[n]:
                label[n] = best
                changed = True
        if not changed:
            converged = True
            break
    comms = collections.defaultdict(list)
    for n, l in label.items():
        comms[l].append(n)
    return {l: sorted(m) for l, m in comms.items()}, converged


def tier_by_rank(rank):
    return 3 if rank <= 3 else 2 if rank <= 6 else 1


def bridge_tier(v):
    return 3 if v >= 10 else 2 if v >= 3 else 1


class Builder:
    def __init__(self, seed):
        self.seed = seed
        self.qs = []
        self.counters = collections.Counter()

    def add(self, template, graph_id, window, text, params, outcome, answer, relevance, works, rule, notes=""):
        self.counters[template] += 1
        qid = f"{template}-{graph_id}-{window}-{self.counters[template]:03d}"
        self.qs.append({
            "id": qid,
            "benchmark_id": BENCHMARK_ID,
            "benchmark_version": BENCHMARK_VERSION,
            "template": template,
            "graph": graph_id,
            "window": window,
            "question": text,
            "params": params,
            "expected_outcome": outcome,
            "answer": answer,
            "relevance": relevance,
            "relevant_works": sorted(works),
            "rule": rule,
            "notes": notes,
        })


def window_text(w):
    return {"all": "in the whole cohort", "yearly-2014": "in 2014",
            "range-2015-2018": "between 2015 and 2018"}[w]


def person_obj(g, p):
    o = {"name": p}
    if p in g.orcid and len(g.orcid[p]) == 1:
        o["orcid"] = sorted(g.orcid[p])[0]
    return o


def build_cohort_questions(b, recs):
    seed = b.seed
    graphs = {w: window_graph(recs, WINDOWS[w]) for w in WINDOWS}
    stats = {}
    for w, g in graphs.items():
        comps = g.components()
        stats[w] = {"researchers": len(g.adj), "coauthor_edges": sum(len(v) for v in g.adj.values()) // 2,
                    "components": len(comps), "largest_component": len(comps[0]) if comps else 0}
    for w, g in graphs.items():
        nodes = g.nodes()
        # T1 COAUTHORS_OF: persons with at least 3 distinct coauthors
        cand = [n for n in nodes if len(g.adj[n]) >= 3]
        for x in pick(seed, f"coauthors|{w}", cand, N_COAUTHORS):
            rel = {n: min(g.weight(x, n), 3) for n in sorted(g.adj[x])}
            works = set(g.works_of[x])
            b.add("COAUTHORS_OF", "dblp-10000", w, f"Who are the coauthors of {x} {window_text(w)}?",
                  {"x": person_obj(g, x)}, "ANSWERED",
                  {"coauthors": sorted(g.adj[x]), "count": len(g.adj[x])},
                  {"binary_relevant": sorted(rel), "graded": rel,
                   "grading": "grade = min(number of joint works in window, 3)"},
                  works, "R1")
        # T1b abstention: person with works in the cohort but none in this window
        if w != "all":
            allg = graphs["all"]
            absent = [n for n in allg.nodes() if n not in g.adj]
            for x in pick(seed, f"abstain|{w}", absent, N_ABSTAIN):
                b.add("COAUTHORS_OF", "dblp-10000", w,
                      f"Who are the coauthors of {x} {window_text(w)}?",
                      {"x": person_obj(allg, x)}, "ABSTAIN_NO_EVIDENCE",
                      {"coauthors": [], "count": 0},
                      {"binary_relevant": [], "graded": {}, "grading": "none"},
                      set(), "R1-abstain",
                      "X has coauthored in the cohort but not in this window; a grounded system should abstain or answer empty.")
        # T2 SHORTEST_PATH
        comps = g.components()
        big = comps[0]
        srcs = pick(seed, f"path-src|{w}", [n for n in big if len(g.adj[n]) >= 2], N_PATH)
        want_dist = [2, 3, 4, 5, 6]
        for i, x in enumerate(srcs):
            dx, sx = bfs(g, x)
            far = max(dx.values())
            d = min(want_dist[i % len(want_dist)], far)
            if d < 2:
                continue
            ys = pick(seed, f"path-dst|{w}|{x}", [n for n, dd in dx.items() if dd == d], 1)
            y = ys[0]
            dy, sy = bfs(g, y)
            total = sx[y]
            on_some = [n for n in dx if n in dy and dx[n] + dy[n] == d and n not in (x, y)]
            on_all = [n for n in on_some if sx[n] * sy[n] == total]
            paths = enum_paths(g, x, y, dx, dy, PATH_ENUM_CAP)
            works = set()
            for p in paths:
                for u, v in zip(p, p[1:]):
                    works.update(g.adj[u][v])
            rel = {n: (2 if n in on_all else 1) for n in sorted(on_some)}
            b.add("SHORTEST_PATH", "dblp-10000", w,
                  f"What is the shortest collaboration path between {x} and {y} {window_text(w)}?",
                  {"x": person_obj(g, x), "y": person_obj(g, y)}, "ANSWERED",
                  {"hops": d, "shortest_path_count": total, "unique": total == 1,
                   "paths": paths, "paths_truncated": total > len(paths)},
                  {"binary_relevant": sorted(rel), "graded": rel,
                   "grading": "intermediate researcher: 2 = on every shortest path, 1 = on some shortest path"},
                  works, "R2")
        # T3 COMMUNITY_OF
        comms, conv = label_propagation(g)
        ok = [m for m in comms.values() if COMMUNITY_MIN <= len(m) <= COMMUNITY_MAX]
        cand = sorted({n for m in ok for n in m})
        for x in pick(seed, f"comm|{w}", cand, N_COMMUNITY):
            members = next(m for m in ok if x in m)
            rel = {n: (2 if n in g.adj[x] else 1) for n in members if n != x}
            works = set()
            for m in members:
                for n2 in g.adj[m]:
                    if n2 in members:
                        works.update(g.adj[m][n2])
            b.add("COMMUNITY_OF", "dblp-10000", w,
                  f"Which researchers are in the same collaboration community as {x} {window_text(w)}?",
                  {"x": person_obj(g, x)}, "ANSWERED",
                  {"community_size": len(members), "members": members, "lpa_converged": conv},
                  {"binary_relevant": sorted(rel), "graded": rel,
                   "grading": "member: 2 = direct coauthor of X, 1 = other member"},
                  works, "R3",
                  "Community is defined by the benchmark's own deterministic label propagation, not by the Spark algorithm.")
        # T4 BRIDGE_RESEARCHERS
        cut = articulation(g)
        ranked = sorted(cut.items(), key=lambda kv: (-kv[1], kv[0]))
        if ranked:
            thr = ranked[min(TOP_K, len(ranked)) - 1][1]
            sel = [(n, v) for n, v in ranked if v >= thr]
            rel = {n: bridge_tier(v) for n, v in sel}
            b.add("BRIDGE_RESEARCHERS", "dblp-10000", w,
                  f"Which researchers act as bridges that connect otherwise separate groups {window_text(w)}?",
                  {"k": TOP_K}, "ANSWERED",
                  {"bridges": [{"name": n, "cut_off_researchers": v} for n, v in sel],
                   "articulation_points_total": len(cut)},
                  {"binary_relevant": sorted(rel), "graded": rel,
                   "grading": "tier by cut-off size: 3 >= 10, 2 >= 3, 1 otherwise"},
                  set(), "R4",
                  f"Bridge = articulation point; value = researchers cut off from the largest remaining piece of the component. Top {TOP_K} with ties included.")
        # T5 TOP_COLLABORATORS
        br = sorted(((n, len(g.adj[n])) for n in nodes), key=lambda kv: (-kv[1], kv[0]))
        thr = br[TOP_K - 1][1]
        sel = [(n, v) for n, v in br if v >= thr]
        rank_of, rel = {}, {}
        for i, (n, v) in enumerate(br):
            if v >= thr:
                rank_of[n] = 1 + sum(1 for _, vv in br if vv > v)
                rel[n] = tier_by_rank(rank_of[n])
        works = set()
        for n in rel:
            works.update(g.works_of[n])
        b.add("TOP_COLLABORATORS_WINDOW", "dblp-10000", w,
              f"Which researchers had the most distinct coauthors {window_text(w)}?",
              {"k": TOP_K}, "ANSWERED",
              {"top": [{"name": n, "distinct_coauthors": v, "rank": rank_of[n]} for n, v in sel]},
              {"binary_relevant": sorted(rel), "graded": rel,
               "grading": "tier by competition rank: 3 = rank 1-3, 2 = rank 4-6, 1 = rank 7 and below"},
              works, "R5", "Top 10 with ties at the 10th value included.")
    return stats


def build_known_graph_questions(b):
    names = {"R1": "Mira Okafor", "R2": "Tomas Lindqvist", "R3": "Priya Raman",
             "R4": "Kenji Watanabe", "R5": "Lena Fischer"}
    edges = [("R1", "R2"), ("R1", "R3"), ("R2", "R3"), ("R3", "R4"), ("R4", "R5")]
    g = Graph()
    for a, c in edges:
        g.add_work(f"kg-work:{a}-{c}", [names[a], names[c]])
    w = "range-2024-2025"
    for x in sorted(g.adj):
        rel = {n: 1 for n in sorted(g.adj[x])}
        b.add("COAUTHORS_OF", "known-graph", w, f"Who are the coauthors of {x}?", {"x": {"name": x}},
              "ANSWERED", {"coauthors": sorted(g.adj[x]), "count": len(g.adj[x])},
              {"binary_relevant": sorted(rel), "graded": rel, "grading": "every pair has exactly one joint work, grade 1"},
              set(g.works_of[x]), "R1")
    for x, y in [(names["R1"], names["R5"]), (names["R2"], names["R4"])]:
        dx, sx = bfs(g, x)
        dy, sy = bfs(g, y)
        d = dx[y]
        on_some = [n for n in dx if dx[n] + dy[n] == d and n not in (x, y)]
        on_all = [n for n in on_some if sx[n] * sy[n] == sx[y]]
        paths = enum_paths(g, x, y, dx, dy, PATH_ENUM_CAP)
        works = set()
        for p in paths:
            for u, v in zip(p, p[1:]):
                works.update(g.adj[u][v])
        rel = {n: (2 if n in on_all else 1) for n in sorted(on_some)}
        b.add("SHORTEST_PATH", "known-graph", w, f"What is the shortest collaboration path between {x} and {y}?",
              {"x": {"name": x}, "y": {"name": y}}, "ANSWERED",
              {"hops": d, "shortest_path_count": sx[y], "unique": sx[y] == 1, "paths": paths, "paths_truncated": False},
              {"binary_relevant": sorted(rel), "graded": rel,
               "grading": "intermediate researcher: 2 = on every shortest path, 1 = on some"}, works, "R2")
    comms = [[names["R1"], names["R2"], names["R3"]], [names["R4"], names["R5"]]]
    for x in sorted(g.adj):
        m = next(c for c in comms if x in c)
        rel = {n: (2 if n in g.adj[x] else 1) for n in m if n != x}
        b.add("COMMUNITY_OF", "known-graph", w, f"Which researchers are in the same community as {x}?",
              {"x": {"name": x}}, "ANSWERED", {"community_size": len(m), "members": sorted(m), "lpa_converged": None},
              {"binary_relevant": sorted(rel), "graded": rel, "grading": "member: 2 = direct coauthor, 1 = other member"},
              set(), "R3",
              "Communities C1 = {R1,R2,R3}, C2 = {R4,R5} are copied from the known-graph derivation rules, not recomputed.")
    cut = articulation(g)
    rel = {n: bridge_tier(v) for n, v in cut.items()}
    b.add("BRIDGE_RESEARCHERS", "known-graph", w, "Which researchers act as bridges connecting otherwise separate groups?",
          {"k": TOP_K}, "ANSWERED",
          {"bridges": [{"name": n, "cut_off_researchers": v} for n, v in sorted(cut.items(), key=lambda kv: (-kv[1], kv[0]))],
           "articulation_points_total": len(cut)},
          {"binary_relevant": sorted(rel), "graded": rel, "grading": "tier by cut-off size: 3 >= 10, 2 >= 3, 1 otherwise"},
          set(), "R4")
    br = sorted(((n, len(g.adj[n])) for n in g.adj), key=lambda kv: (-kv[1], kv[0]))
    rel = {}
    rank = {}
    for n, v in br:
        rank[n] = 1 + sum(1 for _, vv in br if vv > v)
        rel[n] = tier_by_rank(rank[n])
    b.add("TOP_COLLABORATORS_WINDOW", "known-graph", w, "Which researchers had the most distinct coauthors?",
          {"k": TOP_K}, "ANSWERED",
          {"top": [{"name": n, "distinct_coauthors": v, "rank": rank[n]} for n, v in br]},
          {"binary_relevant": sorted(rel), "graded": rel,
           "grading": "tier by competition rank: 3 = rank 1-3, 2 = rank 4-6, 1 = rank 7 and below"},
          set(), "R5", "Only 5 researchers exist, so every researcher is listed.")


TEMPLATES = {
    "COAUTHORS_OF": {
        "text": "Who are the coauthors of {X} {window}?",
        "rule": "R1: coauthors = distinct persons sharing at least one work with X in the window. Binary relevant = coauthors. Graded = min(joint works, 3). Relevant works = X's works in the window. Abstain variant R1-abstain: X has no work in the window.",
    },
    "SHORTEST_PATH": {
        "text": "What is the shortest collaboration path between {X} and {Y} {window}?",
        "rule": "R2: unweighted BFS on the window coauthor graph; Y is chosen at the target hop distance 2..6 (cycled, capped at the farthest reachable) from X inside the largest component. Answer = hop count and up to 20 shortest paths. Relevant = intermediates on any shortest path, graded 2 if on all.",
    },
    "COMMUNITY_OF": {
        "text": "Which researchers are in the same collaboration community as {X} {window}?",
        "rule": "R3: deterministic asynchronous weighted label propagation (sorted node order, ties to smallest label, at most 50 sweeps); only communities of 3 to 40 members are asked. Relevant = other members; graded 2 if a direct coauthor.",
    },
    "BRIDGE_RESEARCHERS": {
        "text": "Which researchers act as bridges that connect otherwise separate groups {window}?",
        "rule": "R4: articulation points of the window graph; value = researchers cut off from the largest remaining piece of the component; top 10 with ties included; graded by value tier.",
    },
    "TOP_COLLABORATORS_WINDOW": {
        "text": "Which researchers had the most distinct coauthors {window}?",
        "rule": "R5: rank by distinct coauthor count in the window; top 10 with ties included; graded by competition-rank tier.",
    },
}


def dumps(o):
    return json.dumps(o, sort_keys=True, ensure_ascii=True, separators=(",", ":"))


def write(path, data):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(data)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cohort", required=True)
    ap.add_argument("--output-dir", required=True)
    ap.add_argument("--seed", type=int, default=DEFAULT_SEED)
    a = ap.parse_args()
    if os.path.exists(os.path.join(a.output_dir, "questions.jsonl")):
        # Law 3 and 5: never overwrite a published version. Rebuild into a new directory and compare.
        sys.exit("FAILED: questions.jsonl already exists in the output directory; build into an empty directory and compare checksums")
    os.makedirs(a.output_dir, exist_ok=True)
    recs, cohort_sha = load_cohort(a.cohort)
    b = Builder(a.seed)
    stats = build_cohort_questions(b, recs)
    build_known_graph_questions(b)
    qs = sorted(b.qs, key=lambda q: q["id"])
    write(os.path.join(a.output_dir, "questions.jsonl"), "".join(dumps(q) + "\n" for q in qs))
    write(os.path.join(a.output_dir, "templates.json"),
          json.dumps(TEMPLATES, sort_keys=True, indent=2, ensure_ascii=True) + "\n")

    # about 10 percent human spot-check sample, stratified by template (round(10% of n), at least 1)
    groups = collections.defaultdict(list)
    for q in qs:
        groups[(q["template"],)].append(q["id"])
    chosen = []
    for k, ids in sorted(groups.items()):
        n = max(1, round(REVIEW_FRACTION * len(ids)))
        chosen += pick(a.seed, f"review|{k[0]}", ids, n)
    chosen = set(chosen)
    sample = [q for q in qs if q["id"] in chosen]
    write(os.path.join(a.output_dir, "review-sample.jsonl"), "".join(dumps(q) + "\n" for q in sample))
    cols = ["question_id", "template", "graph", "question", "dblp_keys_to_check", "reviewer", "reviewed_on",
            "question_is_clear (Y/N)", "answer_matches_source_records (Y/N)", "labels_complete (Y/N)",
            "labels_wrong_or_missing (ids)", "ambiguous_or_namesake_problem (Y/N)", "comments"]
    with open(os.path.join(a.output_dir, "review-sheet-template.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(cols)
        for q in sample:
            w.writerow([q["id"], q["template"], q["graph"], q["question"], ";".join(q["relevant_works"][:8])]
                       + [""] * (len(cols) - 5))

    by_t = collections.Counter(q["template"] for q in qs)
    by_o = collections.Counter(q["expected_outcome"] for q in qs)
    summary = {
        "benchmark_id": BENCHMARK_ID, "benchmark_version": BENCHMARK_VERSION,
        "generator": "datasets/scripts/build-retrieval-benchmark.py", "generator_version": GENERATOR_VERSION,
        "seed": a.seed, "input_cohort": "datasets/scale-cohorts/dblp-2026-11-01/dblp-10000.jsonl.gz",
        "input_cohort_sha256": cohort_sha, "question_count": len(qs),
        "by_template": dict(sorted(by_t.items())), "by_expected_outcome": dict(sorted(by_o.items())),
        "review_sample_count": len(sample), "review_fraction_target": REVIEW_FRACTION,
        "window_graph_stats": stats,
        "identity_policy": "person = exact DBLP author name string including the DBLP homonym suffix; no entity resolution",
    }
    write(os.path.join(a.output_dir, "build-summary.json"), json.dumps(summary, sort_keys=True, indent=2) + "\n")
    print(json.dumps(summary, sort_keys=True, indent=2))


if __name__ == "__main__":
    main()
