#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the PC app and packs it as a pacman package.
#   tools/package-linux.sh <versionCode> <versionName>   -> prints the package path
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
code="${1:?versionCode}" name="${2:?versionName}"
./gradlew -q :desktop:createDistributable -Pjb.versionCode="$code" -Pjb.versionName="$name" >&2

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/src"
cp -a desktop/build/compose/binaries/main/app/sykino "$work/src/app"
cp packaging/linux/sykino.sh packaging/linux/sykino.desktop packaging/linux/sykino-update \
   packaging/linux/update-key.pub packaging/linux/app.sykino.update.policy LICENSE NOTICE "$work/src/"
for s in 16 22 24 32 48 64 128 256 512; do
  magick shared/src/commonMain/composeResources/drawable/logo.png -resize "${s}x${s}" -background none -gravity center -extent "${s}x${s}" "$work/src/icon-$s.png"
done
# pacman version: 2026.09.26-0146 -> 2026.09.26.0146
sed "s/^pkgver=.*/pkgver=${name//-/.}/" packaging/linux/PKGBUILD > "$work/PKGBUILD"
(cd "$work" && makepkg --noextract --nodeps --force --noconfirm -p PKGBUILD >&2)
# makepkg's srcdir is $work/src
pkg=$(ls "$work"/sykino-*.pkg.tar.zst)
mkdir -p build/linux && cp "$pkg" build/linux/ && echo "build/linux/$(basename "$pkg")"
