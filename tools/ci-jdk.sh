#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# The Java tools the Windows installer is made with, for GitHub's machines: jlink only cuts a Windows runtime of exactly
# its own version, so this has to be the version tools/package-windows.sh names. Downloaded once, checked, prints its folder.
set -euo pipefail
cd "$(dirname "$0")/.."
SHA=ce79869e1307ed8ee1e2baa86a412b1eb5b75d10a01006d788a6f968bcfaee94
version=$(sed -n 's/^JDK_VERSION=//p' tools/package-windows.sh)
file="OpenJDK21U-jdk_x64_linux_hotspot_${version/+/_}.tar.gz"
home="$HOME/Android/sykino-jdk/jdk-$version"
if [ ! -x "$home/bin/jlink" ]; then
  tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
  curl -fsSL --retry 3 -o "$tmp/$file" "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-${version/+/%2B}/$file"
  echo "$SHA  $tmp/$file" | sha256sum -c --quiet - >&2 || { echo "$file doesn't match its checksum (a new JDK_VERSION needs a new SHA here)" >&2; exit 1; }
  mkdir -p "$(dirname "$home")"; tar -C "$(dirname "$home")" -xzf "$tmp/$file"
fi
echo "$home"
