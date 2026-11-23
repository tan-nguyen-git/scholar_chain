#!/usr/bin/env python3
"""Phase 16, evaluation group 6 (agentic software factory): collection script.

Reads ONLY committed records (docs/agent-runs/**, docs/agents.md, git log) and one curated annotation
file (experiments/analysis/phase-16-factory-annotations.json). Writes ONLY to a new output directory,
which it refuses to reuse (raw results are written once, then checksummed).

Run (read-only on the sources; no AWS, no sbt, no network):
  python3 -I experiments/analysis/phase-16-factory-metrics.py experiments/raw/phase-16-factory-metrics-v1

Not a registered script (docs/agents.md section 8): an analysis helper under experiments/**,
like experiments/analysis/exp-c-results-analysis.py.

Counting rules are stated in the generated tables.md and in the summary report; every extracted row
carries its source file (and line where a line exists). Where a record is absent or a format is not
recognised the row says UNPARSED or UNKNOWN. Nothing here is inferred from commit authorship.
"""
import csv, glob, hashlib, json, os, re, subprocess, sys
from collections import Counter, defaultdict

ROOT = '/Users/roserobot456/Projects/scholar_chain'
RUNS = ROOT + '/docs/agent-runs'
ANNOT = ROOT + '/experiments/analysis/phase-16-factory-annotations.json'

AGENTS = ['factory-engineer', 'build-engineer', 'domain-engineer', 'dataset-engineer', 'hadoop-engineer',
          'entity-resolution-engineer', 'spark-engineer', 'storage-engineer', 'rag-engineer',
          'service-engineer', 'test-engineer', 'code-reviewer', 'infra-engineer', 'deploy-engineer',
          'experiment-engineer', 'documentation-engineer', 'incident-responder', 'dependency-updater']
ALIASES = [(r'codex-takeover', 'codex-takeover (not a roster agent)'),
           (r'code-(re-)?review', 'code-reviewer'),
           (r'(^|[-_0-9])(er)[-_]', 'entity-resolution-engineer'),
           (r'(^|[-_0-9])spark([-_.]|$)', 'spark-engineer'),
           (r'(^|[-_0-9])hadoop([-_.]|$)', 'hadoop-engineer'),
           (r'(^|[-_0-9])domain([-_.]|$)', 'domain-engineer'),
           (r'(^|[-_0-9])storage([-_.]|$)', 'storage-engineer'),
           (r'(^|[-_0-9])test([-_.]|$)', 'test-engineer'),
           (r'(^|[-_0-9])explore([-_.]|$)', 'explore (not a roster agent)')]
REVIEWER = 'code-reviewer'
NONIMPL = {REVIEWER, 'codex-takeover (not a roster agent)', 'explore (not a roster agent)'}
REPAIR_NAME = re.compile(r'repair|fix|redesign|correction|rework|rereview', re.I)

SEV = r'(BLOCKER|CRITICAL|HIGH|MAJOR|MEDIUM|LOW|MINOR|INFO(?:RMATIONAL)?)'
TIER = {'blocker': 'T1 blocker/critical', 'critical': 'T1 blocker/critical', 'high': 'T2 high/major',
        'major': 'T2 high/major', 'medium': 'T3 medium', 'low': 'T4 low/minor', 'minor': 'T4 low/minor',
        'info': 'T5 info', 'informational': 'T5 info'}
TIERS = ['T1 blocker/critical', 'T2 high/major', 'T3 medium', 'T4 low/minor', 'T5 info']


def rel(p):
    return os.path.relpath(p, ROOT)


def read_lines(p):
    with open(p, errors='replace') as f:
        return f.read().split('\n')


def agent_of(path, lines):
    for l in lines[:400]:
        m = re.match(r'^\**OWNER:?\**\s*(.+)', l)
        if m:
            for a in AGENTS:
                if a in m.group(1):
                    return a, 'OWNER line'
            break
    b = os.path.basename(path).lower()
    for a in AGENTS:
        if a in b:
            return a, 'filename'
    for rx, a in ALIASES:
        if re.search(rx, b):
            return a, 'filename alias'
    return 'UNKNOWN', 'no OWNER line and no recognised filename'


def status_of(lines):
    for i, l in enumerate(lines):
        m = re.match(r'^\**STATUS:?\**\s*(.+)', l)
        if m and '|' not in m.group(1):
            t = m.group(1)
            c = re.match(r'\W*(COMPLETE|BLOCKED-ON|FAILED|PASS)', t)
            return (c.group(1) if c else 'UNPARSED'), i + 1, t[:100]
    return 'UNPARSED', 0, ''


def verdict_of(lines):
    for i, l in enumerate(lines):
        m = re.search(r'(?i)verdict[^A-Za-z]{0,8}\**\s*(approve with findings|approve|reject|request[_ ]changes)', l)
        if m:
            return m.group(1).upper().replace(' ', '_'), i + 1
    return 'NONE', 0


def sev_items(lines):
    """Return list of (id, severity word, line number). Layered patterns, dedup by id within file."""
    out, seen, cur = [], set(), None
    p1 = re.compile(r'^\s*(?:[-*]\s*)?\**([A-Za-z]{1,6}-?\d+(?:-\d+)?[a-z]?)\**\s*[.,:|]?\s*\**\(?\s*' + SEV + r'\b(?![-\w])', re.I)
    p6 = re.compile(r'^#{2,4}\s*([A-Za-z]{1,6}-?\d+(?:-\d+)?)\s*\|\s*' + SEV + r'\b', re.I)
    p2 = re.compile(r'^\s*\**' + SEV + r'-(\d+)\b', re.I)
    p3 = re.compile(r'^\s*\d+\.\s+\**' + SEV + r'\b', re.I)
    pc = re.compile(r'^\s*([A-Za-z]+-\d+)\.\s*Severity:\s*(\w+)', re.I)
    ph = re.compile(r'^#{2,4}\s*\**' + SEV + r'\**\s*$', re.I)
    pi = re.compile(r'^\s*(?:[-*]|\d+\.)\s+\*\*')
    pt = re.compile(r'^\|?\s*([\w-]{1,8})\s*\|\s*\**' + SEV + r'\**\s*\|', re.I)
    for i, l in enumerate(lines):
        n = i + 1
        h6 = p6.match(l)
        if h6:
            if h6.group(1) not in seen:
                seen.add(h6.group(1))
                out.append((h6.group(1), h6.group(2).lower(), n))
            continue
        h = ph.match(l)
        if h:
            cur = h.group(1).lower()
            continue
        if re.match(r'^#{1,4}\s', l):
            cur = None
            continue
        hit = None
        m = pc.match(l)
        if m and m.group(2).lower() in TIER:
            hit = (m.group(1), m.group(2).lower())
        if not hit:
            m = p2.match(l)
            if m:
                hit = (m.group(1).lower() + '-' + m.group(2), m.group(1).lower())
        if not hit:
            m = p1.match(l)
            if m:
                hit = (m.group(1), m.group(2).lower())
        if not hit:
            m = pt.match(l)
            if m and m.group(1).lower() not in ('id', 'no'):
                hit = (m.group(1), m.group(2).lower())
        if not hit:
            m = p3.match(l)
            if m:
                hit = ('line%d' % n, m.group(1).lower())
        if not hit and cur and pi.match(l):
            hit = ('line%d' % n, cur)
        if hit and hit[0] not in seen:
            seen.add(hit[0])
            out.append((hit[0], hit[1], n))
    return out


def phase_of(path):
    return re.search(r'phase-(\d\d)', path).group(1)


def main(outdir):
    if os.path.exists(outdir) and os.listdir(outdir):
        sys.exit('REFUSED: %s exists and is not empty. Raw results are written once.' % outdir)
    os.makedirs(outdir, exist_ok=True)
    head = subprocess.run(['git', '-C', ROOT, 'rev-parse', 'HEAD'], capture_output=True, text=True).stdout.strip()

    # ---------------- reports
    rows = []
    for p in sorted(glob.glob(RUNS + '/phase-*/reports/*.md')):
        b = os.path.basename(p)
        if b == 'README.md' or b.endswith('-work-order.md'):
            continue
        L = read_lines(p)
        a, how = agent_of(p, L)
        st, stl, stt = status_of(L)
        v, vl = verdict_of(L) if a == REVIEWER else ('', 0)
        rows.append(dict(phase=phase_of(p), file=rel(p), agent=a, agent_basis=how, status=st, status_line=stl,
                         status_text=stt, verdict=v, verdict_line=vl, repair_named=int(bool(REPAIR_NAME.search(b)))))
    write_csv(outdir + '/reports.csv', rows)

    # ---------------- reviewer findings
    items, revfiles = [], []
    for r in rows:
        if r['agent'] != REVIEWER:
            continue
        L = read_lines(ROOT + '/' + r['file'])
        its = sev_items(L)
        revfiles.append(dict(phase=r['phase'], file=r['file'], verdict=r['verdict'], items_parsed=len(its)))
        for (i, s, n) in its:
            items.append(dict(phase=r['phase'], source=r['file'], line=n, item_id=i, severity_word=s,
                              tier=TIER[s], basis='reviewer report'))
    have = {i['phase'] for i in items}
    for ph in sorted({os.path.basename(os.path.dirname(p))[-2:] for p in glob.glob(RUNS + '/phase-*/review-findings.md')}):
        if ph in have:
            continue
        p = '%s/phase-%s/review-findings.md' % (RUNS, ph)
        its = sev_items(read_lines(p))
        revfiles.append(dict(phase=ph, file=rel(p), verdict='(review-findings.md fallback)', items_parsed=len(its)))
        for (i, s, n) in its:
            items.append(dict(phase=ph, source=rel(p), line=n, item_id=i, severity_word=s, tier=TIER[s],
                              basis='review-findings.md fallback (no parsed reviewer report items in this phase)'))
    write_csv(outdir + '/review-items.csv', items)
    write_csv(outdir + '/review-files.csv', revfiles)

    # ---------------- reviewer "no ownership violation" statements
    own = []
    for r in rows:
        if r['agent'] == REVIEWER:
            for i, l in enumerate(read_lines(ROOT + '/' + r['file'])):
                if re.search(r'(?i)\bno (file-level )?ownership violations?\b|saw no ownership violation', l):
                    own.append(dict(phase=r['phase'], source=r['file'], line=i + 1, text=l.strip()[:160]))
                    break
    write_csv(outdir + '/reviewer-no-ownership-violation-statements.csv', own)

    # ---------------- repairs.md table rows and other per-phase files
    perphase = []
    for d in sorted(glob.glob(RUNS + '/phase-[0-9][0-9]')):
        ph = d[-2:]
        names = set(os.listdir(d))
        rp = d + '/repairs.md'
        rrows = rsec = None
        if os.path.exists(rp):
            L = read_lines(rp)
            rrows = sum(1 for l in L if re.match(r'^\|\s*\d+\s*\|', l))
            rsec = sum(1 for l in L if re.match(r'^##\s', l))
        hd = d + '/human-decision.md'
        hnum = None
        if os.path.exists(hd):
            hnum = sum(1 for l in read_lines(hd) if re.match(r'^\s*\d+\.\s', l))
        repnames = [r for r in rows if r['phase'] == ph and r['repair_named'] and r['agent'] not in NONIMPL]
        idx = [int(m.group(1)) for r in rows if r['phase'] == ph
               for m in [re.search(r'repair(\d)', os.path.basename(r['file']))] if m]
        perphase.append(dict(phase=ph, reports_dir_files=sum(1 for r in rows if r['phase'] == ph),
                             has_repairs_md=int('repairs.md' in names), repairs_md_table_rows=rrows,
                             repairs_md_h2_sections=rsec, repair_named_impl_reports=len(repnames),
                             max_repairN_in_report_filenames=max(idx) if idx else 0,
                             reviewer_reports=sum(1 for r in rows if r['phase'] == ph and r['agent'] == REVIEWER),
                             human_decision_numbered_lines=hnum, has_STATE_md=int('STATE.md' in names),
                             has_briefs=int('briefs' in names)))
    write_csv(outdir + '/per-phase.csv', perphase)

    # ---------------- hook-string occurrences (NOT events)
    occ = Counter(); occ_files = defaultdict(set)
    for p in glob.glob(RUNS + '/**/*.md', recursive=True):
        if '/staged/' in p or p.endswith('phase-01/reports/factory-engineer-01.md'):
            continue
        for l in read_lines(p):
            for m in re.finditer(r'BLOCKED by guard-(?:dangerous|write-scope) \[([A-Za-z0-9-]+)\]', l):
                occ[m.group(1)] += 1
                occ_files[m.group(1)].add(rel(p))
    write_csv(outdir + '/hook-string-occurrences.csv',
              [dict(rule=k, occurrences=v, files=len(occ_files[k])) for k, v in sorted(occ.items())])

    # ---------------- provenance ledger classes
    pl = ROOT + '/docs/agent-runs/provenance-ledger.md'
    cls = Counter()
    for l in read_lines(pl):
        m = re.match(r'^\|[^|]*\|[^|]*\|\s*(U so far|U|R \(partly\), M|R|M|H|\?)\s*\|', l)
        if m:
            cls[m.group(1)] += 1
    write_csv(outdir + '/provenance-ledger-class-counts.csv', [dict(cls=k, rows=v) for k, v in sorted(cls.items())])

    # ---------------- git log
    gl = subprocess.run(['git', '-C', ROOT, 'log', '--format=%h|%ad|%an|%s', '--date=short'], capture_output=True, text=True).stdout
    open(outdir + '/git-log.txt', 'w').write(gl)
    per = Counter()
    for l in gl.strip().split('\n'):
        m = re.search(r'phase[- ]?(\d+)', l.split('|', 3)[3], re.I)
        per[m.group(1).zfill(2) if m else 'none'] += 1
    authors = Counter(l.split('|')[2] for l in gl.strip().split('\n'))
    write_csv(outdir + '/git-commits-by-phase-subject.csv', [dict(phase=k, commits=v) for k, v in sorted(per.items())])

    # ---------------- curated annotations (quote-verified)
    ann = json.load(open(ANNOT))['items']
    ver = []
    for a in ann:
        src = ROOT + '/' + a['source']
        ok = os.path.exists(src) and a['quote'] in open(src, errors='replace').read()
        ver.append(dict(id=a['id'], category=a['category'], phase=a['phase'], cls=a['cls'], source=a['source'],
                        quote_found=int(ok), quote=a['quote'], note=a['note']))
    write_csv(outdir + '/annotations-verified.csv', ver)

    # ---------------- derived tables
    T = []
    T.append('# Tables (generated by phase-16-factory-metrics.py at HEAD %s)\n' % head)

    impl = [r for r in rows if r['agent'] not in NONIMPL]
    T.append('## T1 reports by agent and STATUS (all saved reports; reviewer verdicts in T3)\n')
    byag = defaultdict(Counter)
    for r in rows:
        byag[r['agent']][r['status']] += 1
    T.append('| agent | reports | COMPLETE | PASS | BLOCKED-ON | FAILED | UNPARSED |')
    T.append('|---|---|---|---|---|---|---|')
    for a in sorted(byag):
        c = byag[a]
        T.append('| %s | %d | %d | %d | %d | %d | %d |' % (a, sum(c.values()), c['COMPLETE'], c['PASS'], c['BLOCKED-ON'], c['FAILED'], c['UNPARSED']))
    tot = Counter(r['status'] for r in rows)
    T.append('| ALL | %d | %d | %d | %d | %d | %d |\n' % (len(rows), tot['COMPLETE'], tot['PASS'], tot['BLOCKED-ON'], tot['FAILED'], tot['UNPARSED']))

    T.append('## T2 first-pass proxy by implementation agent (self-reported STATUS, NOT reviewer or human acceptance)\n')
    grp = defaultdict(list)
    for r in impl:
        grp[(r['phase'], r['agent'])].append(r)
    agg = defaultdict(lambda: Counter())
    for (ph, a), rs in grp.items():
        rs.sort(key=lambda r: r['file'])
        first = rs[0]
        later_repair = any(x['repair_named'] for x in rs[1:])
        agg[a]['groups'] += 1
        agg[a]['first_ok'] += first['status'] in ('COMPLETE', 'PASS')
        agg[a]['strict_ok'] += (first['status'] in ('COMPLETE', 'PASS')) and not later_repair
        agg[a]['first_unparsed'] += first['status'] == 'UNPARSED'
    T.append('| agent | (phase,agent) groups | first report COMPLETE or PASS | first COMPLETE and no later repair-named report from the same agent in the phase | first report UNPARSED |')
    T.append('|---|---|---|---|---|')
    G = F = S = U = 0
    for a in sorted(agg):
        c = agg[a]
        T.append('| %s | %d | %d | %d | %d |' % (a, c['groups'], c['first_ok'], c['strict_ok'], c['first_unparsed']))
        G += c['groups']; F += c['first_ok']; S += c['strict_ok']; U += c['first_unparsed']
    T.append('| ALL | %d | %d | %d | %d |\n' % (G, F, S, U))

    T.append('## T3 reviewer verdicts (code-reviewer reports saved under phase-NN/reports/)\n')
    vc = defaultdict(Counter)
    for r in rows:
        if r['agent'] == REVIEWER:
            vc[r['phase']][r['verdict']] += 1
    T.append('| phase | reviewer reports | verdicts |')
    T.append('|---|---|---|')
    for ph in sorted(vc):
        T.append('| %s | %d | %s |' % (ph, sum(vc[ph].values()), ', '.join('%s=%d' % kv for kv in sorted(vc[ph].items()))))
    T.append('')

    T.append('## T4 reviewer findings per phase by severity tier (items parsed; re-reported items counted again)\n')
    ic = defaultdict(Counter)
    for it in items:
        ic[it['phase']][it['tier']] += 1
    T.append('| phase | ' + ' | '.join(TIERS) + ' | total parsed | reviewer reports with 0 items parsed |')
    T.append('|---|' + '---|' * (len(TIERS) + 2))
    zero = defaultdict(int)
    for f in revfiles:
        if f['items_parsed'] == 0:
            zero[f['phase']] += 1
    phs = sorted(set(ic) | set(zero) | {r['phase'] for r in rows if r['agent'] == REVIEWER})
    for ph in phs:
        c = ic[ph]
        T.append('| %s | %s | %d | %d |' % (ph, ' | '.join(str(c[t]) for t in TIERS), sum(c.values()), zero[ph]))
    allc = Counter(it['tier'] for it in items)
    T.append('| ALL | %s | %d | %d |\n' % (' | '.join(str(allc[t]) for t in TIERS), len(items), sum(zero.values())))

    T.append('## T5 per-phase repair and BLOCKED-ON indicators\n')
    T.append('| phase | saved reports | BLOCKED-ON or FAILED report STATUS | repairs.md present | repairs.md table rows | repairs.md H2 sections | repair-named impl reports | max repairN in filenames | reviewer reports | numbered lines in human-decision.md |')
    T.append('|---|---|---|---|---|---|---|---|---|---|')
    for pp in perphase:
        bf = sum(1 for r in rows if r['phase'] == pp['phase'] and r['status'] in ('BLOCKED-ON', 'FAILED'))
        T.append('| %s | %d | %d | %s | %s | %s | %d | %d | %d | %s |' % (
            pp['phase'], pp['reports_dir_files'], bf, 'yes' if pp['has_repairs_md'] else 'no',
            'UNKNOWN' if pp['repairs_md_table_rows'] is None else pp['repairs_md_table_rows'],
            'UNKNOWN' if pp['repairs_md_h2_sections'] is None else pp['repairs_md_h2_sections'],
            pp['repair_named_impl_reports'], pp['max_repairN_in_report_filenames'], pp['reviewer_reports'],
            'UNKNOWN' if pp['human_decision_numbered_lines'] is None else pp['human_decision_numbered_lines']))
    T.append('')

    T.append('## T6 hook block text occurrences in agent-run records (NOT unique events; same event recurs in STATE, report, command-output)\n')
    T.append('| rule | occurrences | files |')
    T.append('|---|---|---|')
    for k, v in sorted(occ.items()):
        T.append('| %s | %d | %d |' % (k, v, len(occ_files[k])))
    T.append('')

    T.append('## T7 curated, quote-verified annotations (category, class, count) from phase-16-factory-annotations.json\n')
    cc = Counter((v['category'], v['cls']) for v in ver)
    T.append('| category | class | count |')
    T.append('|---|---|---|')
    for (c, k), n in sorted(cc.items()):
        T.append('| %s | %s | %d |' % (c, k, n))
    bad = [v for v in ver if not v['quote_found']]
    T.append('\nAnnotation quotes not found in their source: %d%s\n' % (len(bad), ''.join(' ' + b['id'] for b in bad)))

    T.append('## T8 reviewer statements of "no ownership violation" (one per reviewer report, first match)\n')
    oc = Counter(o['phase'] for o in own)
    T.append('| phase | reports containing the statement |')
    T.append('|---|---|')
    for ph in sorted(oc):
        T.append('| %s | %d |' % (ph, oc[ph]))
    T.append('')

    T.append('## T9 provenance-ledger.md class counts (row classes in the draft ledger; U unchanged, R repaired by another agent, M manually edited, H human-authored, ? UNKNOWN)\n')
    T.append('| class | rows |')
    T.append('|---|---|')
    for k, v in sorted(cls.items()):
        T.append('| %s | %d |' % (k, v))
    T.append('')

    T.append('## T10 git log\n')
    T.append('Commits: %d. Authors: %s. Commits whose subject names a phase, by phase: %s.\n' % (
        len(gl.strip().split('\n')), dict(authors), dict(sorted(per.items()))))
    open(outdir + '/tables.md', 'w').write('\n'.join(T) + '\n')

    summary = dict(head=head, reports=len(rows), reviewer_reports=len(revfiles), review_items=len(items),
                   annotations=len(ann), annotations_quote_missing=len(bad))
    json.dump(summary, open(outdir + '/counts.json', 'w'), indent=1)

    # ---------------- checksums
    lines = []
    for f in sorted(os.listdir(outdir)):
        if f == 'SHA256SUMS':
            continue
        h = hashlib.sha256(open(outdir + '/' + f, 'rb').read()).hexdigest()
        lines.append('%s  %s' % (h, f))
    open(outdir + '/SHA256SUMS', 'w').write('\n'.join(lines) + '\n')
    print(open(outdir + '/tables.md').read())
    print(json.dumps(summary))


def write_csv(path, rows):
    if not rows:
        open(path, 'w').write('')
        return
    with open(path, 'w', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)


if __name__ == '__main__':
    main(sys.argv[1])
