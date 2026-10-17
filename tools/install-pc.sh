#!/bin/sh
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Installs or updates Sykino on another Arch-based PC or VM from the update service:
#   curl 10.0.2.2:8097/install | sh      (QEMU VM; otherwise use the server's address)
set -e
gw=$(ip route 2>/dev/null | awk '/^default/ {print $3; exit}')
for h in ${JB_HOST:-} 10.0.2.2:8097 ${gw:+$gw:8097}; do
  v=$(curl -fsS --max-time 4 "http://$h/version.json" 2>/dev/null) && break
done
[ -n "$v" ] || { echo "Can't reach the update service. Set JB_HOST=server-ip:8097 and try again."; exit 1; }
f=$(printf '%s' "$v" | grep -o 'sykino-[^"]*\.pkg\.tar\.zst' | head -n1)
echo "Downloading $f from $h"
curl -fL --progress-bar -o "/tmp/$f" "http://$h/$f"
sudo pacman -U --needed --noconfirm "/tmp/$f"
rm -f "/tmp/$f"
echo "Done. Open Sykino from the app menu."
