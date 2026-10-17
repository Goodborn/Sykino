#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Writes host.json into the updates folder: this PC's Tailscale address and name, so phones and
# TVs can learn how to reach the server away from home (they can't list Tailscale peers).
set -euo pipefail
dir="${1:-$HOME/Android/sykino-updates}"
command -v tailscale >/dev/null || { echo '{}' > "$dir/host.json"; exit 0; }
tailscale status --json 2>/dev/null | python3 -c '
import json, sys
s = json.load(sys.stdin).get("Self", {})
print(json.dumps({"tailscale": {"name": s.get("DNSName", "").rstrip("."), "ips": [i for i in s.get("TailscaleIPs", []) if "." in i]}}))
' > "$dir/host.json.part" && mv "$dir/host.json.part" "$dir/host.json"
