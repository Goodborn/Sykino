#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Brings a GitHub release made by an older tools/publish.sh down to what people download: the phone/TV app, the
# Windows installer and the Linux app, with what version.json says (each signature in it) hidden in the notes, as publish.sh makes now.
#   tools/tidy-release.sh v0.94          Sykino's release
#   JB_BETA=1 tools/tidy-release.sh beta  Sykino Beta's
set -euo pipefail
cd "$(dirname "$0")/.."
tag="${1:?release tag}"
. tools/edition.sh
key="${JB_UPDATE_KEY:-$(dirname "$PWD")/sykino-signing/update-ed25519.pem}"
updates="$HOME/Android/sykino-updates"; [ "$beta" = true ] && updates="$updates/beta"
win="${product// /}.msi" lin="$id-linux-x86_64.tar.gz" apk=Sykino.apk
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
gh release download "$tag" --repo Goodborn/Sykino --dir "$tmp" --pattern "$win" --pattern "$lin"
for f in "$win" "$lin"; do
  printf '%s %s\n' "$f" "$(sha256sum "$tmp/$f" | cut -d' ' -f1)" > "$tmp/manifest"
  openssl pkeyutl -sign -inkey "$key" -rawin -in "$tmp/manifest" -out "$tmp/$f.sig"
  openssl pkeyutl -verify -pubin -inkey packaging/linux/update-key.pub -rawin -in "$tmp/manifest" -sigfile "$tmp/$f.sig" >/dev/null
done
gh release view "$tag" --repo Goodborn/Sykino --json body --jq .body > "$tmp/body"
python3 - "$tmp" "$updates/version.json" "$apk" "$win" "$lin" <<'PY'
import base64, hashlib, json, re, sys
tmp, full, apk, win, lin = sys.argv[1:]
v = json.load(open(full)); gh = {}
if "app" in v: gh["app"] = {k: x for k, x in v["app"].items() if k != "dm"}; gh["app"]["apk"] = apk
for key, name in (("windows", win), ("pcPortable", lin)):
    if key in v:
        e = {k: x for k, x in v[key].items() if k != "sig"}
        e["file"] = name; e["sha256"] = hashlib.sha256(open(f"{tmp}/{name}", "rb").read()).hexdigest()
        e["sigData"] = base64.b64encode(open(f"{tmp}/{name}.sig", "rb").read()).decode()
        gh[key] = e
body = re.sub(r"\n*<!-- sykino-update .*? -->", "", open(f"{tmp}/body").read(), flags=re.S).rstrip()
data = json.dumps(gh, separators=(",", ":")).replace(">", "\\u003e")
open(f"{tmp}/body", "w").write(f"{body}\n<!-- sykino-update {data} -->\n")
PY
gh release edit "$tag" --repo Goodborn/Sykino --notes-file "$tmp/body" >/dev/null
gh release view "$tag" --repo Goodborn/Sykino --json assets --jq '.assets[].name' | while read -r a; do
  case "$a" in "$apk"|"$win"|"$lin") ;; *) gh release delete-asset "$tag" "$a" --repo Goodborn/Sykino --yes >/dev/null ;; esac
done
echo "$tag: $(gh release view "$tag" --repo Goodborn/Sykino --json assets --jq '[.assets[].name]|join(", ")')"
