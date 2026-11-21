#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the PC app and packs it as a pacman package.
#   tools/package-linux.sh <versionCode> <versionName>   -> prints the package path
# JB_BETA=1: Sykino Beta, the package sykino-beta, which installs beside sykino (tools/edition.sh)
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
code="${1:?versionCode}" name="${2:?versionName}"
. tools/edition.sh
./gradlew -q :desktop:createDistributable -Pjb.versionCode="$code" -Pjb.versionName="$name" -Pjb.beta="$beta" >&2

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/src"
cp -a "desktop/build/compose/binaries/main/app/$id" "$work/src/app"
edition packaging/linux/sykino.sh > "$work/src/$id.sh"
edition packaging/linux/sykino.desktop > "$work/src/$id.desktop"
edition packaging/linux/sykino-update > "$work/src/$id-update"
edition packaging/linux/app.sykino.update.policy > "$work/src/app.$id.update.policy"
edition packaging/linux/sykino-setup > "$work/src/$id-setup"
edition packaging/linux/app.sykino.setup.policy > "$work/src/app.$id.setup.policy"
cp packaging/linux/update-key.pub LICENSE NOTICE "$work/src/"
for s in 16 22 24 32 48 64 128 256 512; do
  magick "$logo" -resize "${s}x${s}" -background none -gravity center -extent "${s}x${s}" "$work/src/icon-$s.png"
done
# pacman version: 2026.09.26-0146 -> 2026.09.26.0146; the build number as pkgrel, so a later build always
# counts as newer to pacman and the update helper, even one that shares its version name (1:0.282-3467456)
edition packaging/linux/PKGBUILD | sed -e "s/^pkgver=.*/pkgver=${name//-/.}/" -e "s/^pkgrel=.*/pkgrel=$code/" > "$work/PKGBUILD"
(cd "$work" && makepkg --noextract --nodeps --force --noconfirm -p PKGBUILD >&2)
# makepkg's srcdir is $work/src
pkg=$(ls "$work/$id"-*.pkg.tar.zst)
mkdir -p build/linux && cp "$pkg" build/linux/ && echo "build/linux/$(basename "$pkg")"
