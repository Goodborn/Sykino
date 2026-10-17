#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the Google Play version (no in-app updater) as an app bundle for the Play Console.
#   tools/play-bundle.sh [versionCode] [versionName]   -> prints the .aab path
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}" ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
code="${1:-$(( 3000000 + ($(date +%s) / 60) - 29453760 ))}" name="${2:-$(date +%Y.%m.%d-%H%M)}"
./gradlew -q bundlePlayRelease -Pjb.versionCode="$code" -Pjb.versionName="$name" >&2
echo app/build/outputs/bundle/playRelease/app-play-release.aab
