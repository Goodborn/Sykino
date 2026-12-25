#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# The Windows installer built on GitHub and signed by SignPath (.github/workflows/windows.yml), instead of here:
#   tools/sign-windows.sh <versionCode> <versionName>   -> prints the signed .msi's path
#   tools/sign-windows.sh --on                          -> says whether signing is switched on (exit 0) or not (1)
# Switched on by the repository variable SIGNPATH_ORGANIZATION_ID on GitHub (packaging/windows/SIGNING.md).
# JB_SIGN_TEST=1: the same way with a throwaway certificate, SignPath not needed; never for a release.
# JB_BETA=1: Sykino Beta. What's new comes from build/release-notes/sykino-notes.json, as in tools/package-windows.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
repo=Goodborn/Sykino
if [ "${1:-}" = --on ]; then
  # only "there's no such variable" means off: GitHub out of reach must not quietly make an unsigned release
  if out=$(gh api "repos/$repo/actions/variables/SIGNPATH_ORGANIZATION_ID" --jq .value 2>&1); then [ -n "$out" ]; exit; fi
  case "$out" in *"HTTP 404"*) exit 1 ;; *) echo "can't tell whether Windows signing is on: $out" >&2; exit 2 ;; esac
fi
code="${1:?versionCode}" name="${2:?versionName}"
. tools/edition.sh
kind=win-sign; [ "${JB_SIGN_TEST:-0}" = 1 ] && kind=win-test
tag="$kind-$code"
head=$(git rev-parse HEAD)
git diff --quiet HEAD -- || { echo "commit your changes first: GitHub builds what's pushed" >&2; exit 1; }

work=$(mktemp -d)
cleanup() { git push -q origin ":refs/tags/$tag" 2>/dev/null || true; git tag -d "$tag" >/dev/null 2>&1 || true; rm -rf "$work"; }
trap cleanup EXIT
python3 - "$code" "$name" "$beta" > "$work/what.json" <<'PY'
import json, sys
try: notes = json.load(open("build/release-notes/sykino-notes.json"))
except FileNotFoundError: notes = []
json.dump({"code": sys.argv[1], "name": sys.argv[2], "beta": sys.argv[3] == "true", "notes": notes}, sys.stdout)
PY
# (kept as it is: a line starting with # would be taken for a comment)
git tag -a --cleanup=verbatim -F "$work/what.json" "$tag" "$head"
git push -q origin "refs/tags/$tag" >&2

run=""
for _ in $(seq 30); do
  run=$(gh run list --repo "$repo" --workflow windows.yml --branch "$tag" -L 1 --json databaseId,headSha --jq ".[] | select(.headSha == \"$head\") | .databaseId" 2>/dev/null || true)
  [ -n "$run" ] && break; sleep 4
done
[ -n "$run" ] || { echo "GitHub didn't start the Windows build" >&2; exit 1; }
echo "GitHub is building the Windows installer: https://github.com/$repo/actions/runs/$run" >&2
[ "$kind" = win-sign ] && echo "  It waits for your approval at https://app.signpath.io (Signing requests), up to an hour." >&2
state=""
for _ in $(seq 360); do
  state=$(gh run view "$run" --repo "$repo" --json status,conclusion --jq '.status + " " + (.conclusion // "")' 2>/dev/null || true)
  case "$state" in completed*) break ;; esac; sleep 15
done
[ "$state" = "completed success" ] || { echo "the Windows build wasn't signed (${state:-no answer}): https://github.com/$repo/actions/runs/$run" >&2; exit 1; }
gh run download "$run" --repo "$repo" -n signed -D "$work/signed" >&2
msi="$work/signed/${product// /}-$name.msi"
[ -f "$msi" ] || { echo "the signed installer isn't in the run's files" >&2; exit 1; }

# what came back is this version, and signed by who it should be
tools/check-windows-signature.py "$msi" "$code" "$([ "$kind" = win-test ] && echo "Sykino test, not trusted" || echo "SignPath Foundation")" "$kind" >&2
mkdir -p build/windows
cp "$msi" "build/windows/"
echo "build/windows/$(basename "$msi")"
