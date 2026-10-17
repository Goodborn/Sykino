#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Opens an Android emulator window (phone or Google TV) and installs the newest Sykino build.
#   tools/emulator.sh phone|tv
# Your PC's Jellyfin is reachable from inside the emulator at http://10.0.2.2:8096 (updates come from :8097)
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}" ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
kind="${1:-phone}"
case "$kind" in
  phone) avd=jb-phone port=5572 ;;
  tv)    avd=jb-tv    port=5570 ;;
  *) echo "usage: $0 phone|tv"; exit 1 ;;
esac
adb="$ANDROID_HOME/platform-tools/adb"
serial="emulator-$port"

if ! "$adb" -s "$serial" get-state >/dev/null 2>&1; then
  "$ANDROID_HOME/emulator/emulator" -avd "$avd" -gpu host -port "$port" -no-boot-anim >/dev/null 2>&1 &
  until [ "$("$adb" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
fi

# the same build phones get (tools/publish.sh); a local test build if nothing is published yet
apk="$HOME/Android/sykino-updates/Sykino.apk"
if [ ! -f "$apk" ]; then apk=app/build/outputs/apk/github/debug/app-github-debug.apk; [ -f "$apk" ] || ./gradlew -q assembleGithubDebug; fi
"$adb" -s "$serial" install -r -d "$apk" >/dev/null
"$adb" -s "$serial" shell am start -n app.sykino/app.sykino.client.MainActivity >/dev/null
echo "Sykino is running in the $kind emulator."
