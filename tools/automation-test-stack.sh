#!/usr/bin/env bash
# A throwaway automation stack for tests: Jellyfin, Seerr, Radarr, Sonarr, Prowlarr, Bazarr and
# qBittorrent on their own network (sykino-test), names ending in -sykino-test, ports 2xxxx on
# 127.0.0.1 only. It never touches any other container.
#   tools/automation-test-stack.sh up      start it (keys preseeded, printed as env lines)
#   tools/automation-test-stack.sh down    remove the containers and their data
#   tools/automation-test-stack.sh env     print the env lines for the tests
set -euo pipefail

NET=sykino-test
DIR=${SYKINO_TEST_STACK_DIR:-$HOME/Android/sykino-automation-test}
SUFFIX=-sykino-test
LABEL=app.sykino.test=yes
UID_=$(id -u); GID_=$(id -g)
# fixed test keys (this stack is local and thrown away); each has a letter, because Bazarr reads an
# all-digit key as a number and refuses it
RADARR_KEY=1111111111111111111111111111111a
SONARR_KEY=2222222222222222222222222222222b
PROWLARR_KEY=3333333333333333333333333333333c
QBIT_USER=sykino
QBIT_PASS=sykino-test-pass

servarr_config() { # name port key
  mkdir -p "$DIR/$1"
  cat > "$DIR/$1/config.xml" <<EOF
<Config>
  <BindAddress>*</BindAddress>
  <Port>$2</Port>
  <UrlBase></UrlBase>
  <ApiKey>$3</ApiKey>
  <AuthenticationMethod>Forms</AuthenticationMethod>
  <AuthenticationRequired>DisabledForLocalAddresses</AuthenticationRequired>
  <UpdateMechanism>Docker</UpdateMechanism>
  <LogLevel>info</LogLevel>
  <InstanceName>$(tr '[:lower:]' '[:upper:]' <<< "${1:0:1}")${1:1}</InstanceName>
</Config>
EOF
}

qbit_config() {
  mkdir -p "$DIR/qbittorrent/qBittorrent"
  local hash
  hash=$(python3 -I -c '
import hashlib, os, base64, sys
salt = os.urandom(16)
key = hashlib.pbkdf2_hmac("sha512", sys.argv[1].encode(), salt, 100000, 64)
print("@ByteArray(%s:%s)" % (base64.b64encode(salt).decode(), base64.b64encode(key).decode()))
' "$QBIT_PASS")
  cat > "$DIR/qbittorrent/qBittorrent/qBittorrent.conf" <<EOF
[BitTorrent]
Session\DefaultSavePath=/data/downloads
Session\TempPath=/data/downloads/incomplete

[Preferences]
WebUI\Port=8080
WebUI\Username=$QBIT_USER
WebUI\Password_PBKDF2="$hash"
WebUI\CSRFProtection=false
WebUI\HostHeaderValidation=false
EOF
}

up() {
  docker network inspect "$NET" >/dev/null 2>&1 || docker network create --label "$LABEL" "$NET" >/dev/null
  mkdir -p "$DIR"/data/{downloads,films,shows} "$DIR"/{jellyfin,seerr,bazarr/config}
  [ -f "$DIR/radarr/config.xml" ] || servarr_config radarr 7878 "$RADARR_KEY"
  [ -f "$DIR/sonarr/config.xml" ] || servarr_config sonarr 8989 "$SONARR_KEY"
  [ -f "$DIR/prowlarr/config.xml" ] || servarr_config prowlarr 9696 "$PROWLARR_KEY"
  [ -f "$DIR/qbittorrent/qBittorrent/qBittorrent.conf" ] || qbit_config

  run() { # name hostport containerport image extra...
    local alias=$1 name=$1$SUFFIX hp=$2 cp=$3 image=$4; shift 4
    docker inspect "$name" >/dev/null 2>&1 && return 0
    docker run -d --name "$name" --label "$LABEL" --network "$NET" --network-alias "$alias" --restart unless-stopped \
      -p "127.0.0.1:$hp:$cp" -e PUID="$UID_" -e PGID="$GID_" -e TZ="${TZ:-Europe/Brussels}" "$@" "$image" >/dev/null
    echo "started $name on 127.0.0.1:$hp"
  }
  run jellyfin 28096 8096 lscr.io/linuxserver/jellyfin:latest -v "$DIR/jellyfin:/config" -v "$DIR/data:/data"
  run radarr 27878 7878 lscr.io/linuxserver/radarr:latest -v "$DIR/radarr:/config" -v "$DIR/data:/data"
  run sonarr 28989 8989 lscr.io/linuxserver/sonarr:latest -v "$DIR/sonarr:/config" -v "$DIR/data:/data"
  run prowlarr 29696 9696 lscr.io/linuxserver/prowlarr:latest -v "$DIR/prowlarr:/config"
  run bazarr 26767 6767 lscr.io/linuxserver/bazarr:latest -v "$DIR/bazarr:/config" -v "$DIR/data:/data"
  run qbittorrent 28080 8080 lscr.io/linuxserver/qbittorrent:latest -e WEBUI_PORT=8080 -v "$DIR/qbittorrent:/config" -v "$DIR/data:/data"
  # Seerr runs as node (uid 1000) inside, whatever PUID says. It makes its own settings (a preseeded
  # settings.json makes its first start fail), so its key is read from there afterwards.
  run seerr 25055 5055 ghcr.io/seerr-team/seerr:latest -e LOG_LEVEL=info -v "$DIR/seerr:/app/config"
}

down() {
  for c in $(docker ps -aq --filter "label=$LABEL"); do docker rm -f "$c" >/dev/null; done
  docker network rm "$NET" >/dev/null 2>&1 || true
  # files written by the containers' own users
  [ -d "$DIR" ] && docker run --rm -v "$DIR:/x" alpine sh -c 'rm -rf /x/* /x/.[!.]* 2>/dev/null; true' && rmdir "$DIR" 2>/dev/null || true
  echo "test stack removed"
}

env_lines() {
  cat <<EOF
SY_TEST_JELLYFIN=http://127.0.0.1:28096
SY_TEST_RADARR=http://127.0.0.1:27878 SY_TEST_RADARR_KEY=$RADARR_KEY
SY_TEST_SONARR=http://127.0.0.1:28989 SY_TEST_SONARR_KEY=$SONARR_KEY
SY_TEST_PROWLARR=http://127.0.0.1:29696 SY_TEST_PROWLARR_KEY=$PROWLARR_KEY
SY_TEST_BAZARR=http://127.0.0.1:26767 SY_TEST_BAZARR_KEY=$(sed -n '/^auth:/,/^[^ ]/s/^  apikey: *//p' "$DIR/bazarr/config/config.yaml" 2>/dev/null)
SY_TEST_SEERR=http://127.0.0.1:25055 SY_TEST_SEERR_KEY=$(python3 -I -c 'import json,sys;print(json.load(open(sys.argv[1]))["main"]["apiKey"])' "$DIR/seerr/settings.json" 2>/dev/null)
SY_TEST_QBIT=http://127.0.0.1:28080 SY_TEST_QBIT_USER=$QBIT_USER SY_TEST_QBIT_PASS=$QBIT_PASS
EOF
}

case "${1:-up}" in
  up) up; env_lines ;;
  down) down ;;
  env) env_lines ;;
  *) echo "usage: $0 up|down|env" >&2; exit 2 ;;
esac
