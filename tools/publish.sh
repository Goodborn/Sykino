#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the phone/TV app and the PC app, signs both and releases them on GitHub (Goodborn/Sykino),
# where every Sykino checks for updates.
#
#   tools/publish.sh ["what's new"]
#
# The release is tagged on the commit it's built from, so commit and push first.
# version.json: phones/TVs read its "app" entry, the PC app its "pc" entry.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}" ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

# what users see in the update, one line each: "New: …", "Changed: …", "Removed: …", and
# "Tweak: …" for work behind the scenes, kept vague ("Security update", "Performance update").
# Admin-only changes get "Admin " in front ("Admin New: …"): only admins see those lines.
notes="${1:-Tweak: Performance and stability improvements}"
apkname=Sykino.apk
git diff --quiet HEAD -- || { echo "commit your changes first (releases record the commit they're built from)"; exit 1; }
head=$(git rev-parse HEAD)
git fetch -q origin main && git merge-base --is-ancestor HEAD origin/main || { echo "push first: GitHub tags the release on this commit"; exit 1; }

command -v makepkg >/dev/null || { echo "makepkg is needed for the PC app"; exit 1; }

code=$(( 3000000 + $(date +%s) / 60 - 29453760 ))
name=$(date +%Y.%m.%d-%H%M)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
# the release before: its notes go on in the history
old="$tmp/old/version.json"
gh release download --repo Goodborn/Sykino --pattern version.json --dir "$tmp/old" 2>/dev/null || old=""
./gradlew -q assembleGithubRelease -Pjb.versionCode="$code" -Pjb.versionName="$name"

apk=app/build/outputs/apk/github/release/app-github-release.apk
[ -f "$apk" ] || apk=app/build/outputs/apk/github/release/app-github-release-unsigned.apk
# never hand out an unsigned or debug-signed build
signer=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
"$signer" verify "$apk" 2>/dev/null || { echo "release APK isn't signed (keystore.properties missing?)"; exit 1; }
"$signer" verify --print-certs "$apk" | grep -q "CN=Android Debug" && { echo "release APK has the debug key"; exit 1; }

cp "$apk" "$tmp/$apkname"

# the PC app (pacman package)
pkg=$(tools/package-linux.sh "$code" "$name")
linux=$(basename "$pkg")
cp "$pkg" "$tmp/$linux"
# signed for password-free updates: the app's root helper installs only packages this key signed.
# The key stays outside the repo; without it there's no PC release.
key="${JB_UPDATE_KEY:-$(dirname "$PWD")/sykino-signing/update-ed25519.pem}"
[ -f "$key" ] || { echo "PC update key not found ($key)"; exit 1; }
sign() {
  printf '%s %s\n' "$1" "$(sha256sum "$tmp/$1" | cut -d' ' -f1)" > "$tmp/manifest"
  openssl pkeyutl -sign -inkey "$key" -rawin -in "$tmp/manifest" -out "$tmp/$1.sig"
  openssl pkeyutl -verify -pubin -inkey packaging/linux/update-key.pub -rawin -in "$tmp/manifest" -sigfile "$tmp/$1.sig" >/dev/null \
    || { echo "PC package signature doesn't check out"; exit 1; }
}
sign "$linux"

# version.json, with each app's recent notes
python3 - "$code" "$name" "$apkname" "$notes" "$linux" "$tmp" "$old" "$head" <<'PY'
import hashlib, json, sys
code, name, apk, notes, linux, tmp, old, head = sys.argv[1:]
# only the two current entries are kept
v = {k: e for k, e in (json.load(open(old)) if old else {}).items() if k in ("app", "pc")}
# each platform keeps its recent notes, so someone who skipped updates sees everything since theirs
def history(entry):
    return ([{"versionCode": int(code), "versionName": name, "notes": notes}] + entry.get("history", []))[:30]
h = hashlib.sha256(open(f"{tmp}/{apk}", "rb").read()).hexdigest()
v["app"] = {"versionCode": int(code), "versionName": name, "apk": apk, "notes": notes, "sha256": h, "commit": head,
            "history": history(v.get("app", {}))}
h = hashlib.sha256(open(f"{tmp}/{linux}", "rb").read()).hexdigest()
v["pc"] = {"versionCode": int(code), "versionName": name, "file": linux, "sig": linux + ".sig", "notes": notes, "sha256": h, "commit": head,
           "history": history(v.get("pc", {}))}
json.dump(v, open(f"{tmp}/version.json", "w"))
PY

# the release on GitHub, where every Sykino looks for updates
  cp "$tmp/$linux" "$tmp/sykino-x86_64.pkg.tar.zst"   # stable name for the README's download button
  # readable notes for the release page: headings and bullets, admin-only lines marked as such
  body=$(printf '%s\n' "$notes" | python3 -c '
import sys
groups = {}
for l in sys.stdin.read().splitlines():
    l = l.strip()
    if not l: continue
    admin = l.startswith("Admin ")
    l = l.removeprefix("Admin ")
    tag, _, text = l.partition(": ")
    if not text: tag, text = "Tweak", l
    title = {"New": "New", "Changed": "Changed", "Removed": "Removed"}.get(tag, "Tweaks")
    groups.setdefault(title, []).append(("(Admins) " if admin else "") + text)
for t in ["New", "Changed", "Removed", "Tweaks"]:
    if t in groups: print("### " + t); print("\n".join("- " + x for x in groups[t])); print()
')
  gh release create "v$name" --repo Goodborn/Sykino --target "$head" --title "Sykino $name" --notes "$body" --latest \
    "$tmp/version.json" "$tmp/$apkname" "$tmp/$linux" "$tmp/$linux.sig" "$tmp/sykino-x86_64.pkg.tar.zst" >/dev/null \
    || { echo "GitHub release failed"; exit 1; }
echo "released Sykino $name ($code) on GitHub: phone/TV and PC"
