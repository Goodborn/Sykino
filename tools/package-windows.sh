#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the Windows app here on Linux and packs it as an .msi, no Windows needed:
#   - the app's jars, with Compose's Windows drawing library (:desktop:windowsJars)
#   - a Java runtime cut down by this JDK's jlink from the Windows JDK of exactly the same version
#   - libmpv-2.dll (shinchiro's Windows build of libmpv)
#   - Sykino.exe (packaging/windows/launcher.c, built with clang and lld-link: Java runs inside it)
#   - the .msi (packaging/windows/Sykino.wxs, built with wixl from msitools)
# The Windows JDK and libmpv are downloaded once into ~/Android/sykino-windows-deps and checked.
#
#   tools/package-windows.sh <versionCode> <versionName>   -> prints the .msi's path
# JB_BETA=1: Sykino Beta, its own install beside Sykino's (tools/edition.sh)
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
code="${1:?versionCode}" name="${2:?versionName}"
. tools/edition.sh
deps="${JB_WINDOWS_DEPS:-$HOME/Android/sykino-windows-deps}"

JDK_VERSION=21.0.12.1+1
JDK_ZIP=OpenJDK21U-jdk_x64_windows_hotspot_21.0.12.1_1.zip
JDK_URL="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.12.1%2B1/$JDK_ZIP"
JDK_SHA=f9d6e191ab098c0d416e7d588a24420a8621cd2f4720dab2459b8b7b2d2d8b4e
MPV_7Z=mpv-dev-x86_64-20261005-git-c152964208.7z
MPV_URL="https://github.com/shinchiro/mpv-winbuild-cmake/releases/download/20261005/$MPV_7Z"
MPV_SHA=7d9dd506da6b77e6054f56052f7423d9f7eed764f85154a6221925aba37dbfb2
MODULES=java.base,java.datatransfer,java.xml,java.prefs,java.desktop,java.logging,java.security.sasl,java.naming,jdk.crypto.ec,jdk.unsupported,java.management,jdk.management

# ImageMagick 6 (Ubuntu, so GitHub's machines too) has no "magick", only "convert"
command -v magick >/dev/null || { command -v convert >/dev/null && magick() { convert "$@"; }; }
for tool in clang lld-link llvm-rc llvm-dlltool wixl wixl-heat msibuild msiinfo magick 7z bsdtar; do
  command -v "$tool" >/dev/null || { echo "missing $tool (clang, lld, llvm, msitools, imagemagick, 7zip, libarchive)" >&2; exit 1; }
done
# jlink only cuts a runtime from jmods of its own exact version
"$JAVA_HOME/bin/java" -version 2>&1 | grep -q "\"${JDK_VERSION%+*}\"" \
  || { echo "JAVA_HOME must be JDK $JDK_VERSION, the same as the Windows one" >&2; exit 1; }

fetch() {  # $1 file, $2 url, $3 sha256
  mkdir -p "$deps"
  # (makers delete older downloads: Sykino's own copy, on its "build-parts" release, is asked next)
  [ -f "$deps/$1" ] || {
    { curl -fsSL --retry 3 -o "$deps/$1.part" "$2" 2>/dev/null \
      || curl -fsSL --retry 3 -o "$deps/$1.part" "https://github.com/Goodborn/Sykino/releases/download/build-parts/$1" 2>/dev/null \
      || gh release download build-parts --repo Goodborn/Sykino -p "$1" -O "$deps/$1.part" --clobber >&2; } \
      && mv "$deps/$1.part" "$deps/$1" || { echo "$1 couldn't be downloaded" >&2; exit 1; }
  }
  echo "$3  $deps/$1" | sha256sum -c --quiet - >&2 || { echo "$1 doesn't match its checksum" >&2; rm -f "$deps/$1"; exit 1; }
}
fetch "$JDK_ZIP" "$JDK_URL" "$JDK_SHA"
fetch "$MPV_7Z" "$MPV_URL" "$MPV_SHA"
jdk="$deps/jdk-x/jdk-$JDK_VERSION"
[ -d "$jdk/jmods" ] || { rm -rf "$deps/jdk-x"; mkdir -p "$deps/jdk-x"; bsdtar -xf "$deps/$JDK_ZIP" -C "$deps/jdk-x"; }
mpv="$deps/mpv-x/${MPV_7Z%.7z}"
[ -f "$mpv/libmpv-2.dll" ] || { rm -rf "$mpv"; mkdir -p "$mpv"; 7z x -y -o"$mpv" "$deps/$MPV_7Z" >/dev/null; }

./gradlew -q :desktop:windowsJars -Pjb.versionCode="$code" -Pjb.versionName="$name" -Pjb.beta="$beta" >&2

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
app="$work/Sykino" build="$work/build"
mkdir -p "$app" "$build"
# (without java.exe, javaw.exe and keytool.exe: Sykino.exe runs Java itself, and jlink breaks their signatures, which is
# what Windows and virus scanners are wary of)
"$JAVA_HOME/bin/jlink" --module-path "$jdk/jmods" --add-modules "$MODULES" --strip-debug --strip-native-commands --no-header-files --no-man-pages \
  --compress=zip-6 --output "$app/runtime" >&2
cp -a desktop/build/windows/lib "$app/lib"
cp "$mpv/libmpv-2.dll" "$app/"
cp LICENSE "$app/LICENSE.txt"; cp NOTICE "$app/NOTICE.txt"
magick "$logo" -background none -define icon:auto-resize=256,64,48,40,32,24,20,16 "$app/sykino.ico"

# the MSI's version: three numbers (at most 255.255.65535) that grow with every release
v1=$(( code / 16777216 )) v2=$(( code / 65536 % 256 )) v3=$(( code % 65536 ))
sed -e "s/@V1@/$v1/g" -e "s/@V2@/$v2/g" -e "s/@V3@/$v3/g" -e "s/@NAME@/$name/g" -e "s/\"Sykino\"/\"$product\"/g" packaging/windows/sykino.rc > "$build/sykino.rc"
cp packaging/windows/Sykino.exe.manifest "$app/sykino.ico" "$build/"
(cd "$build" && llvm-rc /fo sykino.res sykino.rc)
for lib in kernel32 user32; do llvm-dlltool -m i386:x86-64 -d "packaging/windows/$lib.def" -l "$build/$lib.lib"; done
clang --target=x86_64-pc-windows-msvc -O2 -ffreestanding -fno-builtin -fno-stack-protector -mno-stack-arg-probe \
  -Ipackaging/windows/include -I"$JAVA_HOME/include" -c packaging/windows/launcher.c -o "$build/launcher.obj"
lld-link /nologo /entry:start /subsystem:windows /nodefaultlib /stack:1048576 \
  "$build/launcher.obj" "$build/sykino.res" "$build/kernel32.lib" "$build/user32.lib" /out:"$app/Sykino.exe" >&2

(cd "$app" && find ./runtime -type f | sort | wixl-heat -p ./ --directory-ref INSTALLDIR --component-group Runtime --var var.SourceDir --win64 > "$build/runtime.wxs")
(cd "$app" && find ./lib -type f | sort | wixl-heat -p ./ --directory-ref INSTALLDIR --component-group Lib --var var.SourceDir --win64 > "$build/lib.wxs")
# fresh component ids every build, so an update is a clean removal of the old version and an install of the
# new one (with REINSTALLMODE, see Sykino.wxs)
for f in "$build/runtime.wxs" "$build/lib.wxs"; do
  python3 -c 'import re,sys,uuid; p=sys.argv[1]; t=open(p).read(); open(p,"w").write(re.sub(r"Guid=\"\*\"", lambda m: "Guid=\"%s\"" % uuid.uuid4(), t))' "$f"
done
# Sykino Beta: its own name, folder, shortcuts and upgrade code, so it never replaces Sykino
sed -e "s/@MAIN_GUID@/$(python3 -c 'import uuid; print(uuid.uuid4())')/" -e "s/Name=\"Sykino\"/Name=\"$product\"/g" \
    -e "s/Description=\"Sykino\"/Description=\"$product\"/" -e "s/A newer Sykino/A newer $product/" \
    -e "$([ "$beta" = true ] && echo "s/UpgradeCode=\"[^\"]*\"/UpgradeCode=\"341c4960-3ef1-40f1-acef-1fd8c12bc44b\"/")" \
    packaging/windows/Sykino.wxs > "$build/Sykino.wxs"
mkdir -p build/windows
msi="build/windows/${product// /}-$name.msi"
wixl -a x64 -D SourceDir="$app" -D Version="$v1.$v2.$v3" -D Win64=yes -o "$msi" "$build/Sykino.wxs" "$build/runtime.wxs" "$build/lib.wxs" >&2
# the old version is taken away inside the install's own transaction (wixl puts it before): an update that fails
# halfway (a full disk, a file in use) puts the old Sykino back instead of leaving none
msibuild "$msi" -q "UPDATE InstallExecuteSequence SET Sequence = 1501 WHERE Action = 'RemoveExistingProducts'" >&2
order() { msiinfo export "$msi" InstallExecuteSequence | tr -d '\r' | awk -F'\t' -v a="$1" '$1 == a { print $3 }'; }
[ "$(order InstallInitialize)" -lt "$(order RemoveExistingProducts)" ] && [ "$(order RemoveExistingProducts)" -lt "$(order ProcessComponents)" ] ||
  { echo "the .msi would take the old version away outside its transaction" >&2; exit 1; }
echo "$msi"
