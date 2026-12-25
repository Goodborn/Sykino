#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds signed releases for in-app updates. A platform is only rebuilt when its files changed
# (PLATFORMS=android|linux|windows|all to force).
#
#   tools/publish.sh ["what's new"]
#       to ~/Android/sykino-updates (served on port 8097 by tools/update-container.sh)
#   tools/publish.sh --dir <folder> ["what's new"]
#       to a folder the Jellyfin server copies to <server>/web/sykino-app/
#   tools/publish.sh --container <name> ["what's new"]
#       straight into a running Jellyfin container (test servers)
#
# Jellyfin only serves file types it knows, so for it the APK is named Sykino.apk.zip.
#
# version.json: phones/TVs read its "app" entry, the Linux PC app its "pc" entry, the Windows one "windows".
#
# Publishing to the home update service also makes a release on GitHub (Goodborn/Sykino), where
# everyone else gets theirs; JB_GITHUB=0 skips it.
#
# Sykino Beta, its own app beside Sykino, gets every change first:
#   tools/publish.sh --beta ["what's new"]      (from the beta branch)
#       into each update service's beta/ folder and GitHub's "beta" pre-release, which only Sykino Beta asks.
# Sykino itself is published from main only, once a beta is given the go-ahead (tools/promote.sh).
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}" ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

mode=lan dest="$HOME/Android/sykino-updates"
JB_BETA=0; [ "${1:-}" = --beta ] && { JB_BETA=1; shift; }
export JB_BETA
. tools/edition.sh
case "${1:-}" in
  --dir) mode=dir dest="${2:?folder}"; shift 2 ;;
  --container) mode=container dest="${2:?container name}"; shift 2 ;;
esac
# what users see in the update, one line each: "New: …", "Changed: …", "Removed: …", and
# "Tweak: …" for work behind the scenes, kept vague ("Security update", "Performance update").
# Admin-only changes get "Admin " in front ("Admin New: …"): only admins see those lines.
notes="${1:-Tweak: Performance and stability improvements}"
apkname=Sykino.apk; [ "$mode" = lan ] || apkname=Sykino.apk.zip
git diff --quiet HEAD -- || { echo "commit your changes first (releases record the commit they're built from)"; exit 1; }
head=$(git rev-parse HEAD)
# Sykino Beta from the beta branch, Sykino from main (test servers take either)
branch=$(git branch --show-current)
if [ "$mode" != container ]; then
  [ $JB_BETA = 1 ] && [ "$branch" != beta ] && { echo "Sykino Beta is published from the beta branch (this is $branch)"; exit 1; }
  [ $JB_BETA = 0 ] && [ "$branch" != main ] && { echo "Sykino is published from main (this is $branch): tools/publish.sh --beta, or tools/promote.sh"; exit 1; }
fi
# one release at a time on this PC (two sessions publishing at once both took the same version number, and a PC
# can't update from a version to the same one): a second one waits here until the first has written its version.json
exec 9>"${XDG_RUNTIME_DIR:-/tmp}/sykino-publish.lock"
flock -n 9 || { echo "another release is being published; waiting for it to finish" >&2; flock 9; }
sub=""; [ $JB_BETA = 1 ] && sub=beta/
[ -n "$sub" ] && [ "$mode" != container ] && dest="$dest/beta"
old="$dest/version.json"; [ "$mode" = lan ] && [ -f "$old" ] || old=""

# which platforms changed since their last release
changed() {  # $1 = android|linux|windows
  local since
  since=$([ -n "$old" ] && python3 -c 'import json,sys;v=json.load(open(sys.argv[1]));print(v.get({"android":"app","linux":"pc"}.get(sys.argv[2],sys.argv[2]),{}).get("commit",""))' "$old" "$1" || true)
  [ -z "$since" ] && return 0
  git cat-file -e "$since^{commit}" 2>/dev/null || return 0
  local skip='^shared/src/desktopMain/'; [ "$1" != android ] && skip='^shared/src/androidMain/'
  local paths='^(app/|shared/|gradle/|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties)'
  [ "$1" = linux ] && paths='^(desktop/|packaging/linux/|shared/|gradle/|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties)'
  [ "$1" = windows ] && paths='^(desktop/|packaging/windows/|tools/package-windows\.sh|shared/|gradle/|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties)'
  git diff --name-only "$since" HEAD | grep -E "$paths" | grep -vqE "$skip"
}
want="${PLATFORMS:-auto}"
github="${JB_GITHUB:-$([ "$mode" = lan ] && echo 1 || echo 0)}"
# a GitHub release carries every app, so it always builds both
[ "$github" = 1 ] && want=all
do_android=0 do_linux=0 do_windows=0
case "$want" in
  all) do_android=1 do_linux=1 do_windows=1 ;;
  android) do_android=1 ;;
  linux) do_linux=1 ;;
  windows) do_windows=1 ;;
  auto) changed android && do_android=1
        if [ "$mode" != container ]; then changed linux && do_linux=1; changed windows && do_windows=1; fi ;;
esac
[ "$mode" = container ] && do_linux=0 do_windows=0
command -v makepkg >/dev/null || do_linux=0
command -v wixl >/dev/null || do_windows=0
[ $do_android = 1 ] || [ $do_linux = 1 ] || [ $do_windows = 1 ] || { echo "nothing changed for phone/TV or PC since the last release"; exit 0; }
# PC and GitHub releases are signed with the update key: missing, stop now rather than after the builds
key="${JB_UPDATE_KEY:-$(dirname "$PWD")/sykino-signing/update-ed25519.pem}"
if [ $do_linux = 1 ] || [ $do_windows = 1 ] || [ "$github" = 1 ]; then
  [ -f "$key" ] || { echo "PC update key not found ($key): set JB_UPDATE_KEY" >&2; exit 1; }
fi

# with SignPath switched on (packaging/windows/SIGNING.md) the Windows app is built and signed on GitHub, else here and
# unsigned. JB_SIGN_WINDOWS=0 leaves the signing out once (SignPath out of order)
sign_windows=0
if [ $do_windows = 1 ] && [ "$github" = 1 ] && [ "${JB_SIGN_WINDOWS:-1}" = 1 ]; then
  on=0; tools/sign-windows.sh --on || on=$?
  case $on in 0) sign_windows=1 ;; 1) ;; *) echo "try again, or JB_SIGN_WINDOWS=0 to publish it unsigned" >&2; exit 1 ;; esac
fi

code=$(( 3000000 + $(date +%s) / 60 - 29453760 ))
# what people see: 1.0, 1.1, 1.2 … one step up with every Sykino Beta; Sykino takes the number of the Beta it
# was promoted from (updates go by $code, never by this). JB_VERSION=2.0 starts a new main number.
name=$(python3 - "$HOME/Android/sykino-updates" "$JB_BETA" "${JB_VERSION:-}" <<'PY'
import json, re, sys
root, beta, forced = sys.argv[1], sys.argv[2] == "1", sys.argv[3]
if forced: print(forced); sys.exit()
def entries(p):
    try: return [e for e in json.load(open(p)).values() if isinstance(e, dict) and re.fullmatch(r"\d+\.\d+", e.get("versionName", ""))]
    except Exception: return []
stable, betas = entries(f"{root}/version.json"), entries(f"{root}/beta/version.json")
newest = lambda es: max(es, key=lambda e: e.get("versionCode", 0), default=None)
b, s = newest(betas), newest(stable)
if not beta and b and (s is None or b["versionCode"] > s["versionCode"]): print(b["versionName"]); sys.exit()
nums = [tuple(map(int, e["versionName"].split("."))) for e in stable + betas]
print("1.0" if not nums else "%d.%d" % (max(nums)[0], max(nums)[1] + 1))
PY
)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
# About shows what this version and the one before it brought, built into the app (never fetched):
# build/release-notes/sykino-notes.json, newest first, from this release's notes and the platform's last ones
bake_notes() {  # $1 = app|pc
  mkdir -p build/release-notes
  python3 - "$1" "$name" "$notes" "$old" > build/release-notes/sykino-notes.json <<'PY'
import json, sys
key, name, notes, old = sys.argv[1:]
before = []
if old:
    try: before = json.load(open(old)).get(key, {}).get("history", [])
    except Exception: pass
mine = [{"versionName": name, "notes": notes}] + [{"versionName": h.get("versionName", ""), "notes": h.get("notes", "")} for h in before if h.get("notes")]
json.dump(mine[:2], sys.stdout)
PY
}
if [ $do_android = 1 ]; then
bake_notes app
./gradlew -q assembleGithubRelease -Pjb.versionCode="$code" -Pjb.versionName="$name" -Pjb.beta="$beta"

apk=app/build/outputs/apk/github/release/app-github-release.apk
[ -f "$apk" ] || apk=app/build/outputs/apk/github/release/app-github-release-unsigned.apk
# never hand out an unsigned or debug-signed build
signer=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
"$signer" verify "$apk" 2>/dev/null || { echo "release APK isn't signed (keystore.properties missing?)"; exit 1; }
"$signer" verify --print-certs "$apk" | grep -q "CN=Android Debug" && { echo "release APK has the debug key"; exit 1; }

cp "$apk" "$tmp/$apkname"
# its start-up profiles (AGP writes one per profile format): handed to Android with an update, the app is compiled as it
# installs instead of running uncompiled until the device has sat idle (Android 12+ reads format 015, 9 to 11 format 010)
dmext=""; [ "$mode" = lan ] || dmext=.zip
dms=""
for f in app/build/outputs/apk/github/release/baselineProfiles/*/app-github-release.dm; do
  [ -f "$f" ] || continue
  case "$(unzip -p "$f" primary.prof | head -c 7 | tail -c 3)" in
    015) sdk=31 ;; 010) sdk=28 ;; *) continue ;;
  esac
  cp "$f" "$tmp/Sykino-$sdk.dm$dmext"; dms="$dms Sykino-$sdk.dm$dmext"
done
fi

# signed for password-free updates: the PC app installs only packages this key signed (the Linux one through
# its root helper). The key stays outside the repo; without it there's no PC release.
sign() {
  [ -f "$key" ] || { echo "PC update key not found ($key)"; exit 1; }
  printf '%s %s\n' "$1" "$(sha256sum "$tmp/$1" | cut -d' ' -f1)" > "$tmp/manifest"
  openssl pkeyutl -sign -inkey "$key" -rawin -in "$tmp/manifest" -out "$tmp/$1.sig"
  openssl pkeyutl -verify -pubin -inkey packaging/linux/update-key.pub -rawin -in "$tmp/manifest" -sigfile "$tmp/$1.sig" >/dev/null \
    || { echo "PC package signature doesn't check out"; exit 1; }
}
# the PC app (pacman package); only where plain files are served (not inside Jellyfin)
linux="" portable=""
if [ $do_linux = 1 ]; then
  bake_notes pc
  pkg=$(tools/package-linux.sh "$code" "$name")
  linux=$(basename "$pkg")
  cp "$pkg" "$tmp/$linux"
  sign "$linux"
  # the same app for any Linux: a folder with install.sh, updating itself without a password
  arc=$(tools/package-portable.sh "$code" "$name")
  portable=$(basename "$arc")
  cp "$arc" "$tmp/$portable"
  sign "$portable"
fi
# the Windows app (.msi, built here), signed with the same key
windows=""
if [ $do_windows = 1 ]; then
  bake_notes windows
  if [ $sign_windows = 1 ]; then msi=$(tools/sign-windows.sh "$code" "$name"); else msi=$(tools/package-windows.sh "$code" "$name"); fi
  windows=$(basename "$msi")
  cp "$msi" "$tmp/$windows"
  sign "$windows"
fi
# version.json: the platform not rebuilt keeps its entry as it was
python3 - "$code" "$name" "$apkname" "$notes" "$linux" "$tmp" "$old" "$do_android" "$head" "$windows" "$portable" "${dms:-}" <<'PY'
import hashlib, json, sys
code, name, apk, notes, linux, tmp, old, do_android, head, windows, portable, dms = sys.argv[1:]
# only the current entries are kept
v = {k: e for k, e in (json.load(open(old)) if old else {}).items() if k in ("app", "pc", "pcPortable", "windows")}
# each platform keeps its recent notes, so someone who skipped updates sees everything since theirs
def history(entry):
    return ([{"versionCode": int(code), "versionName": name, "notes": notes}] + entry.get("history", []))[:30]
if do_android == "1":
    h = hashlib.sha256(open(f"{tmp}/{apk}", "rb").read()).hexdigest()
    v["app"] = {"versionCode": int(code), "versionName": name, "apk": apk, "notes": notes, "sha256": h, "commit": head,
                "history": history(v.get("app", {}))}
    dm = {f.split("-")[1].split(".")[0]: {"file": f, "sha256": hashlib.sha256(open(f"{tmp}/{f}", "rb").read()).hexdigest()} for f in dms.split()}
    if dm: v["app"]["dm"] = dm
if linux:
    h = hashlib.sha256(open(f"{tmp}/{linux}", "rb").read()).hexdigest()
    v["pc"] = {"versionCode": int(code), "versionName": name, "file": linux, "sig": linux + ".sig", "notes": notes, "sha256": h, "commit": head,
               "history": history(v.get("pc", {}))}
if portable:
    h = hashlib.sha256(open(f"{tmp}/{portable}", "rb").read()).hexdigest()
    v["pcPortable"] = {"versionCode": int(code), "versionName": name, "file": portable, "sig": portable + ".sig", "notes": notes, "sha256": h,
                       "commit": head, "history": history(v.get("pcPortable", {}))}
if windows:
    h = hashlib.sha256(open(f"{tmp}/{windows}", "rb").read()).hexdigest()
    v["windows"] = {"versionCode": int(code), "versionName": name, "file": windows, "sig": windows + ".sig", "notes": notes, "sha256": h, "commit": head,
                    "history": history(v.get("windows", {}))}
json.dump(v, open(f"{tmp}/version.json", "w"))
PY

if [ "$mode" = container ]; then
  web=/usr/share/jellyfin/web/sykino-app/$sub
  docker exec "$dest" mkdir -p "$web"
  [ $do_android = 1 ] && docker cp "$tmp/$apkname" "$dest:$web$apkname"
  for f in ${dms:-}; do docker cp "$tmp/$f" "$dest:$web$f"; done
  docker cp "$tmp/version.json" "$dest:${web}version.json"
else
  mkdir -p "$dest"
  # APK first, version file last, so a phone never sees a version whose APK isn't there yet
  [ $do_android = 1 ] && cp "$tmp/$apkname" "$dest/$apkname.part" && mv "$dest/$apkname.part" "$dest/$apkname"
  for f in ${dms:-}; do cp "$tmp/$f" "$dest/$f.part" && mv "$dest/$f.part" "$dest/$f"; done
  if [ -n "$linux" ]; then
    find "$dest" -maxdepth 1 -name 'sykino-*.pkg.tar.zst*' ! -name "$linux" ! -name "$linux.sig" -delete
    cp "$tmp/$linux.sig" "$dest/$linux.sig"
    cp "$tmp/$linux" "$dest/$linux.part" && mv "$dest/$linux.part" "$dest/$linux"
  fi
  if [ -n "$portable" ]; then
    find "$dest" -maxdepth 1 -name 'sykino-*-linux-x86_64.tar.gz*' ! -name "$portable" ! -name "$portable.sig" -delete
    cp "$tmp/$portable.sig" "$dest/$portable.sig"
    cp "$tmp/$portable" "$dest/$portable.part" && mv "$dest/$portable.part" "$dest/$portable"
  fi
  if [ -n "$windows" ]; then
    find "$dest" -maxdepth 1 -name "${product// /}-*.msi*" ! -name "$windows" ! -name "$windows.sig" -delete
    cp "$tmp/$windows.sig" "$dest/$windows.sig"
    cp "$tmp/$windows" "$dest/$windows.part" && mv "$dest/$windows.part" "$dest/$windows"
  fi
  cp "$tmp/version.json" "$dest/version.json"
  if [ $JB_BETA = 0 ]; then
    tools/host-info.sh "$dest"   # keeps the Tailscale address current
    cp tools/install-pc.sh "$dest/install"
  fi
fi
# the release on GitHub: the apps ask it as well as the home update service (Updater.check)
if [ "$github" = 1 ] && [ -n "$linux" ] && [ $do_android = 1 ]; then
  # only the three downloads, under names that stay the same: the phone/TV app, the Windows installer and the Linux app
  # (any distro, Arch too, installed with the README's one line). The Arch package, .sig files and start-up profiles stay
  # on the home update service; what version.json says goes into a comment in the notes (Updater reads it from GitHub's API),
  # each signature written into it.
  extra=()
  win="${product// /}.msi" lin="$id-linux-x86_64.tar.gz"
  [ -n "$windows" ] && cp "$tmp/$windows" "$tmp/$win" && sign "$win" && extra+=("$tmp/$win")
  [ -n "$portable" ] && cp "$tmp/$portable" "$tmp/$lin" && sign "$lin" && extra+=("$tmp/$lin")
  mkdir -p "$tmp/gh"
  python3 - "$tmp" "$apkname" "$([ -n "$windows" ] && echo "$win")" "$([ -n "$portable" ] && echo "$lin")" <<'GH'
import base64, json, sys
tmp, apk, win, lin = sys.argv[1:]
v = json.load(open(f"{tmp}/version.json"))
gh = {}
if "app" in v:
    gh["app"] = {k: x for k, x in v["app"].items() if k != "dm"}; gh["app"]["apk"] = apk
for key, name in (("windows", win), ("pcPortable", lin)):
    if name and key in v:
        e = {k: x for k, x in v[key].items() if k != "sig"}
        e["file"] = name; e["sigData"] = base64.b64encode(open(f"{tmp}/{name}.sig", "rb").read()).decode()
        import hashlib; e["sha256"] = hashlib.sha256(open(f"{tmp}/{name}", "rb").read()).hexdigest()
        gh[key] = e
# on one line, with no ">" that could end the comment early
open(f"{tmp}/gh/data", "w").write(json.dumps(gh, separators=(",", ":")).replace(">", "\\u003e"))
GH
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
  # tagged on the commit it was built from, so that commit has to be pushed first. Sykino Beta's is one
  # pre-release tagged "beta", replaced every time (never "latest", so Sykino never sees it)
  tag="v$name" kind=(--latest)
  if [ $JB_BETA = 1 ]; then
    tag=beta kind=(--prerelease --latest=false)
    gh release delete beta --repo Goodborn/Sykino --cleanup-tag --yes >/dev/null 2>&1 || true
  fi
  body="$body
<!-- sykino-update $(cat "$tmp/gh/data") -->"
  gh release create "$tag" --repo Goodborn/Sykino --target "$head" --title "$product $name" --notes "$body" "${kind[@]}" \
    "$tmp/$apkname" "${extra[@]}" >/dev/null \
    && echo "released $product $name on GitHub ($tag)" || gh_failed=1
fi
echo "published $product $name ($code):$([ $do_android = 1 ] && echo " phone/TV")$([ -n "$linux" ] && echo " PC")$([ -n "$windows" ] && echo " Windows") -> $dest"
[ -z "${gh_failed:-}" ] || { echo "GitHub release FAILED (the home update service is current)" >&2; exit 1; }
