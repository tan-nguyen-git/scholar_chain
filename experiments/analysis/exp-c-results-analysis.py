#!/usr/bin/env python3
"""Read-only analysis of exp-c local scalability raw results. Writes nothing.
Inputs: target/phase15-logs/exp-c/run-records.jsonl and cmp-scale-*.log (raw, never edited).
Run: python3 -I experiments/analysis/exp-c-results-analysis.py
Not a registered script (docs/agents.md section 8): an analysis helper under experiments/**.
"""
import json, glob, os, statistics as st
R = '/Users/roserobot456/Projects/scholar_chain/target/phase15-logs/exp-c'
rows = [json.loads(l) for l in open(R + '/run-records.jsonl')]
valid = [r for r in rows if r['type'] == 'run' and not r['aborted']]
print('valid runs', len(valid), 'aborted records', sum(1 for r in rows if r['type'] == 'run' and r['aborted']))
for key in ('wall_seconds', 'spark_context_uptime_ms'):
    for c in ('scale-10k', 'scale-50k'):
        d = {}
        for r in valid:
            if r['cohort'] == c:
                d.setdefault(r['n'], []).append(r[key])
        base = d[1] if 1 in d else d[4]
        b = st.mean(base)
        print(key, c, 'baseline N=%d' % (1 if 1 in d else 4))
        for n in sorted(d):
            m = st.mean(d[n])
            e = b / m / n if 1 in d else (b / m) / (n / 4)
            print(' N=%2d runs=%s mean=%.1f S=%.3f E=%.3f S_range=[%.3f, %.3f]' % (
                n, d[n], m, b / m, e, min(base) / max(d[n]), max(base) / min(d[n])))
tot = bad = 0
mx = 0.0
for f in sorted(glob.glob(R + '/cmp-scale-*.log')):
    A = B = None
    n = 0
    m = 0.0
    for l in open(f):
        if l.startswith('A {'):
            A = json.loads(l[2:])
        elif l.startswith('B {'):
            B = json.loads(l[2:])
        elif l.startswith('MISMATCH'):
            n += 1
            nonfloat = [k for k in A if A[k] != B.get(k) and not (isinstance(A[k], float) and isinstance(B.get(k), float))]
            if set(A) != set(B):
                nonfloat.append('keys')
            if nonfloat:
                bad += 1
            for k in A:
                if isinstance(A[k], float) and isinstance(B[k], float) and A[k] != B[k]:
                    m = max(m, abs(A[k] - B[k]) / max(abs(A[k]), abs(B[k]), 1e-300))
            mx = max(mx, m)
            A = B = None
    tot += n
    print(os.path.basename(f), 'mismatch_rows', n, 'max_rel_float_diff %.3g' % m)
print('total mismatch rows', tot, 'with non-float difference', bad, 'max_rel_float_diff %.3g' % mx)
