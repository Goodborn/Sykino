#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Sykino Beta was given the go-ahead: its changes become Sykino. Merges beta into main, pushes it and
# publishes Sykino from main (tools/publish.sh), then goes back to beta, level with main.
#   tools/promote.sh ["what's new"]
# Without notes, Sykino gets every line of the betas published since the last Sykino release, once each.
set -euo pipefail
cd "$(dirname "$0")/.."
git diff --quiet HEAD -- || { echo "commit your changes first"; exit 1; }
[ "$(git branch --show-current)" = beta ] || { echo "run this from the beta branch"; exit 1; }
updates="$HOME/Android/sykino-updates"

notes="${1:-}"
if [ -z "$notes" ]; then
  notes=$(python3 - "$updates/version.json" "$updates/beta/version.json" <<'PY'
import json, sys
def load(p):
    try: return json.load(open(p))
    except Exception: return {}
stable, beta = load(sys.argv[1]), load(sys.argv[2])
since = max((e.get("versionCode", 0) for e in stable.values() if isinstance(e, dict)), default=0)
lines = []
# oldest first, so the list reads in the order things were made
for key in ("app", "pc", "windows"):
    for h in reversed(beta.get(key, {}).get("history", [])):
        if h.get("versionCode", 0) > since:
            lines += [l.strip() for l in h.get("notes", "").splitlines() if l.strip()]
print("\n".join(dict.fromkeys(lines)))
PY
)
fi
[ -n "$notes" ] || { echo "no beta since the last Sykino release: nothing to promote"; exit 1; }
echo "Sykino gets:"; printf '  %s\n' "$notes"

git push origin beta
git switch main
git pull --ff-only origin main
# main only ever moves forward to beta; a fix made straight on main is merged in
git merge --ff-only beta 2>/dev/null || git merge --no-edit beta
git push origin main
trap 'git switch beta && git merge --ff-only main && git push origin beta' EXIT
tools/publish.sh "$notes"
