#!/usr/bin/env python3
"""Read-only: size of Spark event-log lines for the local exp-b reproduction runs.
Method: for each run, the rolled files eventlog/eventlog_v2_*/events_<n>_*.zstd are decompressed with
`zstdcat` in numeric order, each file read line by line (a line = one event, newline-delimited JSON).
Length is in characters (UTF-8 decode, errors=replace); bytes are also shown. The event name is the
value of the first "Event" key of the line (regex on the line start; the class prefix org.apache.spark.sql.execution.ui. is ignored). Plan events =
SparkListenerSQLAdaptiveExecutionUpdate + SparkListenerSQLExecutionStart.
Reports per run: events (all lines), largest line (any event) in chars and its event name, lines over 10 MB
and 50 MB (decimal: 10,000,000 and 50,000,000 characters), plan-event
count, total plan-event chars, and plan-event largest / over-10MB / over-50MB.
Also prints sha256 of every input file. Writes nothing. Run: python3 -I experiments/analysis/exp-b-plan-event-sizes.py
Not a registered script; analysis helper under experiments/**.
"""
import glob, hashlib, re, subprocess, os
B = '/Users/roserobot456/Projects/scholar_chain/target/phase15-runs/exp-b-local-repro'
PLAN = ('SparkListenerSQLAdaptiveExecutionUpdate', 'SparkListenerSQLExecutionStart')
rx = re.compile(rb'^\{"Event":"([A-Za-z.$]+)"')
T10, T50 = 10_000_000, 50_000_000
def num(p): return int(re.search(r'events_(\d+)_', p).group(1))
for run in ('N-evlog-4g', 'AFTER-evlog-4g', 'AFTER2-evlog-4g', 'AFTER3-evlog-4g'):
    files = sorted(glob.glob(f'{B}/{run}/eventlog/eventlog_v2_*/events_*.zstd'), key=num)
    n = mx = o10 = o50 = pn = ptot = pmx = p10 = p50 = 0
    mxev = ''
    for f in files:
        print('INPUT', run, os.path.basename(f), hashlib.sha256(open(f, 'rb').read()).hexdigest())
        p = subprocess.Popen(['zstdcat', f], stdout=subprocess.PIPE)
        for line in p.stdout:
            line = line.rstrip(b'\n')
            L = len(line.decode('utf-8', 'replace'))
            m = rx.match(line); ev = m.group(1).decode() if m else '?'
            n += 1
            if L > mx: mx, mxev = L, ev
            o10 += L > T10; o50 += L > T50
            if ev.rsplit('.', 1)[-1] in PLAN:
                pn += 1; ptot += L; pmx = max(pmx, L); p10 += L > T10; p50 += L > T50
        assert p.wait() == 0
    print(f'RESULT {run} files={len(files)} events={n} largest_chars={mx} largest_event={mxev} over10M={o10} over50M={o50} | plan_events={pn} plan_total_chars={ptot} plan_total_MB={ptot/1e6:.1f} plan_largest={pmx} plan_over10M={p10} plan_over50M={p50}')
