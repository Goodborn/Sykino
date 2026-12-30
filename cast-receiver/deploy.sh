#!/bin/sh
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Puts Sykino's Cast player (index.html) online as a Cloudflare worker: https://cast.<account>.workers.dev/
# Needs ~/.config/sykino/cloudflare.env (CLOUDFLARE_ACCOUNT_ID, CLOUDFLARE_API_TOKEN). Safe to run again.
set -e
. "$HOME/.config/sykino/cloudflare.env"
API="https://api.cloudflare.com/client/v4/accounts/$CLOUDFLARE_ACCOUNT_ID"
AUTH="Authorization: Bearer $CLOUDFLARE_API_TOKEN"
cd "$(dirname "$0")"
TMP=$(mktemp -d)
python3 - "$TMP/worker.js" <<'PY'
import json, sys
html = open("index.html", encoding="utf-8").read()
open(sys.argv[1], "w").write("const PAGE = " + json.dumps(html) + ";\n" + """
export default {
  fetch() {
    return new Response(PAGE, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "public, max-age=300" } });
  },
};
""")
PY
META='{"main_module":"worker.js","compatibility_date":"2025-01-01"}'
curl -s -X PUT -H "$AUTH" -F "metadata=$META;type=application/json" -F "worker.js=@$TMP/worker.js;type=application/javascript+module" "$API/workers/scripts/cast" | python3 -c "import sys,json;d=json.load(sys.stdin);print('upload:',d['success'],d.get('errors') or '')"
curl -s -X POST -H "$AUTH" -H "content-type: application/json" -d '{"enabled":true}' "$API/workers/scripts/cast/subdomain" | python3 -c "import sys,json;d=json.load(sys.stdin);print('address on:',d['success'],d.get('errors') or '')"
rm -rf "$TMP"
