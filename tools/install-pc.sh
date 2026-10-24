#!/bin/sh
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Installs or updates Sykino on another Linux PC or VM from the update service (the pacman package on
# Arch-based systems, the portable folder on any other):
#   curl 10.0.2.2:8097/install | sh      (QEMU VM; otherwise use the server's address)
set -e
gw=$(ip route 2>/dev/null | awk '/^default/ {print $3; exit}')
for h in ${JB_HOST:-} 10.0.2.2:8097 ${gw:+$gw:8097}; do
  v=$(curl -fsS --max-time 4 "http://$h/version.json" 2>/dev/null) && break
done
[ -n "$v" ] || { echo "Can't reach the update service. Set JB_HOST=server-ip:8097 and try again."; exit 1; }
if command -v pacman >/dev/null 2>&1; then
  f=$(printf '%s' "$v" | grep -o 'sykino-[^"]*\.pkg\.tar\.zst' | head -n1)
  echo "Downloading $f from $h"
  curl -fL --progress-bar -o "/tmp/$f" "http://$h/$f"
  # sudo, or the desktop's password prompt (pkexec), or su on a bare system without either
  if command -v sudo >/dev/null 2>&1; then sudo pacman -U --needed --noconfirm "/tmp/$f"
  elif command -v pkexec >/dev/null 2>&1; then pkexec pacman -U --needed --noconfirm "/tmp/$f"
  else su -c "pacman -U --needed --noconfirm '/tmp/$f'"
  fi
  rm -f "/tmp/$f"
  echo "Done. Open Sykino from the app menu."
else
  f=$(printf '%s' "$v" | grep -o 'sykino-[^"]*-linux-x86_64\.tar\.gz' | head -n1)
  echo "Downloading $f from $h"
  d=$(mktemp -d)
  curl -fL --progress-bar -o "$d/$f" "http://$h/$f"
  tar -xzf "$d/$f" -C "$d" && sh "$d"/sykino-*-linux-x86_64/install.sh
  rm -rf "$d"
fi
