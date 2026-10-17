#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# A throwaway Jellyfin for testing, with short generated films, on 127.0.0.1:18096
# (the emulators reach it at http://10.0.2.2:18096). Never touches a real server.
#
#   tools/test-server.sh          create it (or start it if it exists)
#   tools/test-server.sh --reset  delete it and start over
#
# Profiles: jbadmin, Mia, Alex, Sam, TV with PIN 1111; Kids without one.
set -euo pipefail
name=jb-v2-test port=18096 pin=1111
root="$HOME/Android/jb-test-server"
url="http://127.0.0.1:$port"

if [ "${1:-}" = --reset ]; then docker rm -f "$name" >/dev/null 2>&1 || true; rm -rf "$root"; fi
mkdir -p "$root/config" "$root/media/movies" "$root/media/tv"

# --- films: 2-minute test pictures under real titles, so the server finds posters and details
clip() {  # clip <file> [seconds] [size] [codec args...]
  local out="$1" secs="${2:-120}" size="${3:-426x240}"; shift 3 || true
  [ -f "$out" ] && return
  mkdir -p "$(dirname "$out")"
  local codec=("$@"); [ ${#codec[@]} -gt 0 ] || codec=(-c:v libx264 -preset ultrafast -crf 30)
  ffmpeg -loglevel error -f lavfi -i "testsrc2=size=$size:rate=24:duration=$secs" \
    -f lavfi -i "sine=frequency=440:duration=$secs" "${codec[@]}" -c:a aac -b:a 64k -shortest "$out"
}
m="$root/media/movies"
for t in "Toy Story (1995)" "Toy Story 2 (1999)" "Toy Story 3 (2010)" "Shrek (2001)" "Shrek 2 (2004)" \
         "The Lord of the Rings The Fellowship of the Ring (2001)" "The Lord of the Rings The Two Towers (2002)" \
         "The Pope's Exorcist (2023)" "Finding Nemo (2003)" "Frozen (2013)" "Inside Out (2015)" "Coco (2017)" "Moana (2016)"; do
  clip "$m/$t/$t.mkv" 120 426x240
done
# one film, two versions
clip "$m/Up (2009)/Up (2009) - 360p.mkv" 120 640x360
clip "$m/Up (2009)/Up (2009) - 4K AV1.mkv" 20 3840x2160 -c:v libsvtav1 -preset 12 -crf 50
# a subtitle file sitting beside the film rather than inside it, so "external" tracks can be checked
printf '1\n00:00:02,000 --> 00:00:06,000\nThis line lives in a separate file.\n\n2\n00:00:40,000 --> 00:00:45,000\nStill here.\n' \
  > "$m/Up (2009)/Up (2009) - 360p.en.srt"
# named chapters (the last one is the credits) and an .srt
tf="$m/Test Film (2020)"
if [ ! -f "$tf/Test Film (2020).mkv" ]; then
  mkdir -p "$tf"; clip "$root/raw.mkv" 120 426x240
  printf ';FFMETADATA1\n' > "$root/ch.txt"
  for c in "0 30 Opening" "30 60 The Journey" "60 95 Showdown" "95 120 End Credits"; do
    set -- $c; s=$1 e=$2; shift 2
    printf '[CHAPTER]\nTIMEBASE=1/1\nSTART=%s\nEND=%s\ntitle=%s\n' "$s" "$e" "$*" >> "$root/ch.txt"
  done
  ffmpeg -loglevel error -i "$root/raw.mkv" -i "$root/ch.txt" -map_metadata 1 -map_chapters 1 -c copy "$tf/Test Film (2020).mkv"
  printf '1\n00:00:02,000 --> 00:00:06,000\nHello from the test film.\n\n2\n00:00:40,000 --> 00:00:45,000\nStill here.\n' > "$tf/Test Film (2020).en.srt"
  rm -f "$root/raw.mkv" "$root/ch.txt"
fi
for e in 1 2 3; do clip "$root/media/tv/Bluey (2018)/Season 01/Bluey S01E0$e.mkv" 60 426x240; done

# --- server
if ! docker inspect "$name" >/dev/null 2>&1; then
  docker run -d --name "$name" -e PUID="$(id -u)" -e PGID="$(id -g)" -p "127.0.0.1:$port:8096" \
    -v "$root/config:/config" -v "$root/media/movies:/movies" -v "$root/media/tv:/tv" linuxserver/jellyfin:latest >/dev/null
fi
# its name, so it's never mistaken for a real server
[ -f "$root/config/system.xml" ] && sed -i 's#<ServerName */>#<ServerName>Sykino Test Server</ServerName>#; s#<ServerName>[^<]*</ServerName>#<ServerName>Sykino Test Server</ServerName>#' "$root/config/system.xml"
docker start "$name" >/dev/null
until curl -sf "$url/System/Info/Public" >/dev/null 2>&1; do sleep 2; done
done_wizard=$(curl -s "$url/System/Info/Public" | python3 -c 'import json,sys;print(json.load(sys.stdin).get("StartupWizardCompleted"))')
if [ "$done_wizard" = True ]; then echo "test server running at $url (stop it after testing: docker stop $name)"; exit 0; fi

auth='MediaBrowser Client="jb-test", Device="script", DeviceId="jb-test-setup", Version="1"'
api() {  # api METHOD PATH [JSON]
  curl -sf -X "$1" "$url$2" -H "Authorization: $auth${token:+, Token=\"$token\"}" -H 'Content-Type: application/json' ${3:+-d "$3"}
}
token=
until api GET /Startup/User >/dev/null 2>&1; do sleep 2; done
api POST /Startup/Configuration '{"UICulture":"en-US","MetadataCountryCode":"US","PreferredMetadataLanguage":"en"}'
api POST /Startup/User "{\"Name\":\"jbadmin\",\"Password\":\"$pin\"}"
api POST /Startup/RemoteAccess '{"EnableRemoteAccess":true,"EnableAutomaticPortMapping":false}'
api POST /Startup/Complete
token=$(api POST /Users/AuthenticateByName "{\"Username\":\"jbadmin\",\"Pw\":\"$pin\"}" | python3 -c 'import json,sys;print(json.load(sys.stdin)["AccessToken"])')

for u in Mia Alex Sam TV; do api POST /Users/New "{\"Name\":\"$u\",\"Password\":\"$pin\"}" >/dev/null; done
kid=$(api POST /Users/New '{"Name":"Kids"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["Id"])')
api GET "/Users/$kid" | python3 -c '
import json,sys; p=json.load(sys.stdin)["Policy"]; p["MaxParentalRating"]=10; p["BlockUnratedItems"]=["Movie","Series"]; print(json.dumps(p))' > "$root/kids.json"
api POST "/Users/$kid/Policy" "$(cat "$root/kids.json")"; rm -f "$root/kids.json"

# resume from any point, even a few seconds in
api GET /System/Configuration | python3 -c 'import json,sys; c=json.load(sys.stdin); c["MinResumeDurationSeconds"]=0; print(json.dumps(c))' > "$root/sys.json"
api POST /System/Configuration "$(cat "$root/sys.json")"; rm -f "$root/sys.json"

api POST "/Library/VirtualFolders?name=Movies&collectionType=movies&paths=%2Fmovies&refreshLibrary=false" '{"LibraryOptions":{}}'
api POST "/Library/VirtualFolders?name=Shows&collectionType=tvshows&paths=%2Ftv&refreshLibrary=true" '{"LibraryOptions":{}}'
api POST /Sessions/Logout || true
echo "test server ready at $url (the library scan takes a minute)"
