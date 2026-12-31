#!/usr/bin/env bash
# Builds static/hero3d.js from hero3d.src.js (three.js is bundled in and trimmed to what is used).
# Needs Node: npm install three@0.188.0 esbuild@0.25.0 in a scratch folder, then pass that folder.
set -euo pipefail
NM=${1:?folder that holds node_modules with three and esbuild}
HERE=$(cd "$(dirname "$0")" && pwd)
NODE_PATH="$NM/node_modules" "$NM/node_modules/.bin/esbuild" "$HERE/hero3d.src.js" --bundle --minify --format=esm --target=es2020 \
  --legal-comments=eof --outfile="$HERE/../src/main/resources/static/hero3d.js"
