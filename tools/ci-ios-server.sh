#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# A throwaway Jellyfin on a Mac (the iPhone tests in .github/workflows/ios.yml), on 127.0.0.1:8096, with short
# generated films: an MP4 the iPhone plays as it is, an MKV the server has to repackage, an AVI it has to convert.
#   tools/ci-ios-server.sh <work dir>
# Profiles: jbadmin (the owner) and Mia, both with password 1111.
set -euo pipefail
root="${1:?work dir}" port="${JF_PORT:-8096}" pin=1111
url="http://127.0.0.1:$port"
mkdir -p "$root/config" "$root/data" "$root/cache" "$root/log" "$root/media/movies" "$root/media/tv"
m="$root/media/movies"

# --- films (made here, so nothing is downloaded but the server)
pic() { ffmpeg -loglevel error -y -f lavfi -i "testsrc2=size=$2:rate=24:duration=$3" -f lavfi -i "sine=frequency=440:duration=$3" "${@:4}" -shortest "$1"; }
mkdir -p "$m/Big Buck Bunny (2008)" "$m/Sintel (2010)" "$m/Tears of Steel (2012)" "$m/Elephants Dream (2006)"
pic "$m/Big Buck Bunny (2008)/Big Buck Bunny (2008).mp4" 640x360 120 -c:v libx264 -preset ultrafast -crf 28 -c:a aac -b:a 96k -movflags +faststart
printf '1\n00:00:02,000 --> 00:00:08,000\nA line from a separate subtitle file.\n\n2\n00:00:20,000 --> 00:00:30,000\nStill here.\n' \
  > "$m/Big Buck Bunny (2008)/Big Buck Bunny (2008).en.srt"
# MKV: HEVC with AC3 sound and a subtitle inside
printf '1\n00:00:02,000 --> 00:00:10,000\nA subtitle inside the MKV.\n' > "$root/in.srt"
pic "$root/raw.mkv" 640x360 120 -c:v libx265 -preset ultrafast -crf 32 -tag:v hvc1 -c:a ac3 -b:a 192k
ffmpeg -loglevel error -y -i "$root/raw.mkv" -i "$root/in.srt" -map 0 -map 1 -c copy -metadata:s:s:0 language=eng "$m/Sintel (2010)/Sintel (2010).mkv"
rm -f "$root/raw.mkv" "$root/in.srt"
# AVI: old MPEG-4 picture and MP3 sound, which only plays converted
pic "$m/Tears of Steel (2012)/Tears of Steel (2012).avi" 640x360 90 -c:v mpeg4 -q:v 8 -c:a libmp3lame -b:a 128k
pic "$m/Elephants Dream (2006)/Elephants Dream (2006).mp4" 640x360 60 -c:v libx264 -preset ultrafast -crf 30 -c:a aac -b:a 96k
for e in 1 2; do
  mkdir -p "$root/media/tv/Pioneer One (2010)/Season 01"
  pic "$root/media/tv/Pioneer One (2010)/Season 01/Pioneer One S01E0$e.mp4" 426x240 45 -c:v libx264 -preset ultrafast -crf 32 -c:a aac
done

# --- the server: Jellyfin for macOS, the newest stable (JF_BIN: a server already here, for trying this script elsewhere)
if [ -n "${JF_BIN:-}" ]; then bin=$JF_BIN web= ff=$(command -v ffmpeg); else
list=https://repo.jellyfin.org/files/server/macos/latest-stable/arm64/
file=$(curl -sfL "$list" | grep -o 'jellyfin_[0-9.]*-arm64\.tar\.xz' | head -1)
[ -n "$file" ] || { echo "no Jellyfin download found at $list"; exit 1; }
echo "Jellyfin: $file"
curl -sfL "$list$file" -o "$root/jellyfin.tar.xz"
mkdir -p "$root/server" && tar xJf "$root/jellyfin.tar.xz" -C "$root/server"
bin=$(find "$root/server" -type f -name jellyfin -perm -u+x | head -1)
web=$(find "$root/server" -type d -name jellyfin-web | head -1)
ff=$(find "$root/server" -type f -name ffmpeg -perm -u+x | head -1); [ -n "$ff" ] || ff=$(command -v ffmpeg)
xattr -dr com.apple.quarantine "$root/server" 2>/dev/null || true
fi
echo "server: $bin, ffmpeg: $ff"
# only on this computer, on its port
cat > "$root/config/network.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<NetworkConfiguration xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema">
  <InternalHttpPort>$port</InternalHttpPort>
  <PublicHttpPort>$port</PublicHttpPort>
  <LocalNetworkAddresses><string>127.0.0.1</string></LocalNetworkAddresses>
  <AutoDiscovery>false</AutoDiscovery>
</NetworkConfiguration>
XML
args=(--datadir "$root/data" --configdir "$root/config" --cachedir "$root/cache" --logdir "$root/log" --ffmpeg "$ff")
[ -n "$web" ] && args+=(--webdir "$web") || args+=(--nowebclient)
nohup "$bin" "${args[@]}" > "$root/log/server-out.txt" 2>&1 &
echo $! > "$root/server.pid"
# (each try with a time limit: a request made while the server is still starting can otherwise wait forever)
for _ in $(seq 1 90); do curl -sf --max-time 5 "$url/System/Info/Public" >/dev/null 2>&1 && break; sleep 2; done
curl -sf --max-time 10 --retry 5 --retry-all-errors "$url/System/Info/Public"; echo

auth='MediaBrowser Client="sykino-ci", Device="mac", DeviceId="sykino-ci-setup", Version="1"'
api() { curl -sf --max-time 60 --retry 3 --retry-all-errors -X "$1" "$url$2" -H "Authorization: $auth${token:+, Token=\"$token\"}" -H 'Content-Type: application/json' ${3:+-d "$3"}; }
token=
for _ in $(seq 1 60); do api GET /Startup/User >/dev/null 2>&1 && break; sleep 2; done
api POST /Startup/Configuration '{"UICulture":"en-US","MetadataCountryCode":"US","PreferredMetadataLanguage":"en","ServerName":"Sykino Test Server"}'
api GET /Startup/User >/dev/null
api POST /Startup/User "{\"Name\":\"jbadmin\",\"Password\":\"$pin\"}"
api POST /Startup/RemoteAccess '{"EnableRemoteAccess":true,"EnableAutomaticPortMapping":false}'
api POST /Startup/Complete
token=$(api POST /Users/AuthenticateByName "{\"Username\":\"jbadmin\",\"Pw\":\"$pin\"}" | python3 -c 'import json,sys;print(json.load(sys.stdin)["AccessToken"])')
api POST /Users/New "{\"Name\":\"Mia\",\"Password\":\"$pin\"}" >/dev/null
enc() { python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1],safe=""))' "$1"; }
api POST "/Library/VirtualFolders?name=Movies&collectionType=movies&paths=$(enc "$m")&refreshLibrary=false" '{"LibraryOptions":{}}'
api POST "/Library/VirtualFolders?name=Shows&collectionType=tvshows&paths=$(enc "$root/media/tv")&refreshLibrary=true" '{"LibraryOptions":{}}'
# wait for the scan to have the films
for _ in $(seq 1 90); do
  n=$(api GET "/Items?IncludeItemTypes=Movie&Recursive=true" | python3 -c 'import json,sys;print(json.load(sys.stdin)["TotalRecordCount"])' || echo 0)
  [ "$n" -ge 4 ] && break; sleep 3
done
# and for every film's name without its year (the tests open films by name)
for _ in $(seq 1 60); do
  api GET "/Items?IncludeItemTypes=Movie&Recursive=true" | python3 -c 'import json,re,sys;sys.exit(any(re.search(r"\(\d{4}\)",i["Name"]) for i in json.load(sys.stdin)["Items"]))' && break
  sleep 3
done
api GET "/Items?IncludeItemTypes=Movie,Series&Recursive=true" | python3 -c 'import json,sys;[print("in the library:", i["Name"]) for i in json.load(sys.stdin)["Items"]]'
echo "test server ready at $url"
