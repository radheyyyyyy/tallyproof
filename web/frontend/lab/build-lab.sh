#!/usr/bin/env bash
# Builds the 3D ideas in /lab: static/lab/a.js, b.js, c.js, and a page for each that is the home page with that idea in it.
set -euo pipefail
NM=${1:?folder that holds node_modules with three and esbuild}
HERE=$(cd "$(dirname "$0")" && pwd); OUT="$HERE/../../src/main/resources/static/lab"
mkdir -p "$OUT"
for c in a b c; do
  NODE_PATH="$NM/node_modules" "$NM/node_modules/.bin/esbuild" "$HERE/$c.js" --bundle --minify --format=esm --target=es2020 --legal-comments=eof --outfile="$OUT/$c.js"
done
python3 - "$OUT" <<'PY'
import sys, re
out = sys.argv[1]
home = open(out + '/../index.html').read()
names = {'a': 'Glass mark', 'b': 'Marked-up pages', 'c': 'The checking lens'}
for k, n in names.items():
    h = home.replace('<script type="module" src="/hero3d.js"></script>', '<script type="module" src="/lab/%s.js"></script>' % k)
    h = re.sub(r'<title>.*?</title>', '<title>3D idea %s: %s | Tickfig lab</title>' % (k.upper(), n), h, flags=re.S)
    h = h.replace('<meta charset="utf-8">', '<meta charset="utf-8"><meta name="robots" content="noindex">', 1)
    h = h.replace('<script src="/index.js"></script>', '')
    h = h.replace('__BASE__', '')
    h = re.sub(r'<link rel="canonical"[^>]*>\n?', '', h)
    open('%s/%s.html' % (out, k), 'w').write(h)
PY
