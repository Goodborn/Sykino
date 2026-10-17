#!/usr/bin/env bash
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# The update service as a container: serves ~/Android/sykino-updates on port 8097.
# docker start|stop sykino-updates
set -euo pipefail
dir="$HOME/Android/sykino-updates"
mkdir -p "$dir"
if ! docker inspect sykino-updates >/dev/null 2>&1; then
  docker run -d --name sykino-updates --restart unless-stopped -p 8097:80 \
    -v "$dir:/usr/share/nginx/html:ro" nginx:alpine >/dev/null
fi
"$(dirname "$0")/host-info.sh" "$dir"
cp "$(dirname "$0")/install-pc.sh" "$dir/install"
docker start sykino-updates >/dev/null
echo "update service running on port 8097"
