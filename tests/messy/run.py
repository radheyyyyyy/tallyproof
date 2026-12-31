"""Runs the messy cases through the engine and compares every figure's verdict with expect.json.
Usage: python3 tests/messy/run.py path/to/tallyproof-engine-cli.jar   (exit code 1 if anything differs)"""
import json, os, re, subprocess, sys, tempfile, glob
HERE = os.path.dirname(os.path.abspath(__file__))
jar = sys.argv[1]
bad = 0; total = 0
for d in sorted(glob.glob(os.path.join(HERE, 'm*_*'))):
    files = os.listdir(d)
    report = [os.path.join(d, f) for f in files if f.startswith('report.')][0]
    sheets = sorted(os.path.join(d, f) for f in files if f.endswith(('.xlsx', '.csv')))
    out = subprocess.run(['java', '-jar', jar, 'prompt', report] + sheets, capture_output=True, text=True)
    if out.returncode != 0: print(d, 'prompt failed', out.stderr[-500:]); bad += 1; continue
    text = out.stdout.split('REPORT SENTENCES', 1)[1]
    sents = {}
    for line in text.splitlines():
        m = re.match(r'^\[(\d+)\] (.*)$', line)
        if m: sents[int(m.group(1))] = m.group(2)
    def where(find):
        for i, s in sents.items():
            if find in s: return i
        return -1
    recipes = json.load(open(os.path.join(d, 'recipes.json')))
    for x in recipes: x['sentence'] = where(x.pop('find'))
    tmp = tempfile.mkdtemp()
    rp = os.path.join(tmp, 'recipes.json'); json.dump(recipes, open(rp, 'w'), ensure_ascii=False)
    jo = os.path.join(tmp, 'out.json')
    c = subprocess.run(['java', '-jar', jar, 'check', report] + sheets + ['--writer', 'file:' + rp, '--json', jo], capture_output=True, text=True)
    if c.returncode != 0: print(d, 'check failed', c.stderr[-800:]); bad += 1; continue
    got = json.load(open(jo))
    got_set = [(g['sentence'], g['text'], g['verdict']) for g in got]
    want = [(where(e['find']), e['text'], e['verdict']) for e in json.load(open(os.path.join(d, 'expect.json')))]
    name = os.path.basename(d)
    for w in want:
        total += 1
        if w in got_set: continue
        bad += 1
        same = [g for g in got if g['sentence'] == w[0] and g['text'] == w[1]]
        print(f'FAIL {name}: [{w[0]}] {w[1]!r} want {w[2]}, got ' + (f"{same[0]['verdict']} (source {same[0].get('source_value')}, {same[0].get('note')})" if same else 'no such figure'))
    for g in got_set:
        if g not in want:
            bad += 1; print(f'FAIL {name}: extra figure [{g[0]}] {g[1]!r} {g[2]}  in: {sents.get(g[0], "")[:90]}')
print(f'messy cases: {total - min(bad, total)} of {total} as expected, {bad} problems')
sys.exit(1 if bad else 0)
