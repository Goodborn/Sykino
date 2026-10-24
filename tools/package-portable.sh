#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Packs the PC app for any Linux: a folder with the app (Java included), install.sh, the menu entry and icon.
# Uses the app tools/package-linux.sh just built (or builds it).
#   tools/package-portable.sh <versionCode> <versionName>   -> prints the archive path
# JB_BETA=1: Sykino Beta, which installs beside Sykino (tools/edition.sh)
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
code="${1:?versionCode}" name="${2:?versionName}"
. tools/edition.sh
app="desktop/build/compose/binaries/main/app/$id"
[ -x "$app/bin/$id" ] || ./gradlew -q :desktop:createDistributable -Pjb.versionCode="$code" -Pjb.versionName="$name" -Pjb.beta="$beta" >&2

top="$id-$name-linux-x86_64"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/$top"
cp -a "$app" "$work/$top/$id"
edition packaging/linux/install.sh > "$work/$top/install.sh"; chmod 755 "$work/$top/install.sh"
edition packaging/linux/sykino.desktop > "$work/$top/$id.desktop"
cp LICENSE NOTICE "$work/$top/"
printf '%s\n' "$name" > "$work/$top/VERSION"
magick shared/src/commonMain/composeResources/drawable/logo.png -resize 512x512 -background none -gravity center -extent 512x512 "$work/$top/$id.png"
mkdir -p build/linux
out="build/linux/$top.tar.gz"
tar -C "$work" -czf "$out" "$top"
echo "$out"
