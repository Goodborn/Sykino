#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Packs the PC app for any Linux: a folder with the app (Java included), install.sh, the menu entry and icon.
# Uses the app tools/package-linux.sh just built (or builds it).
#   tools/package-portable.sh <versionCode> <versionName>   -> prints the archive path
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
code="${1:?versionCode}" name="${2:?versionName}"
app=desktop/build/compose/binaries/main/app/sykino
[ -x "$app/bin/sykino" ] || ./gradlew -q :desktop:createDistributable -Pjb.versionCode="$code" -Pjb.versionName="$name" >&2

top="sykino-$name-linux-x86_64"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/$top"
cp -a "$app" "$work/$top/sykino"
cp packaging/linux/install.sh packaging/linux/sykino.desktop LICENSE NOTICE "$work/$top/"
printf '%s\n' "$name" > "$work/$top/VERSION"
magick shared/src/commonMain/composeResources/drawable/logo.png -resize 512x512 -background none -gravity center -extent 512x512 "$work/$top/sykino.png"
mkdir -p build/linux
out="build/linux/$top.tar.gz"
tar -C "$work" -czf "$out" "$top"
echo "$out"
