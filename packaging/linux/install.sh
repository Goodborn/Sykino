#!/bin/sh
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Installs Sykino for this user on any Linux (no password, no package manager): run it from the unpacked
# sykino-<version>-linux-x86_64 folder. Sykino goes in ~/.local/share/sykino/<version>, "current" points at it,
# and it's in the app menu. Running it again (or a newer one) updates; Sykino also updates itself this way.
#   ./install.sh            install or update
#   ./install.sh --remove   take it off again (your settings stay)
set -e
here=$(cd "$(dirname "$0")" && pwd)
data=${XDG_DATA_HOME:-$HOME/.local/share}
root="$data/sykino"
bin="$HOME/.local/bin"

if [ "${1:-}" = "--remove" ]; then
  rm -rf "$root" "$bin/sykino" "$data/applications/sykino.desktop" "$data/icons/hicolor/512x512/apps/sykino.png"
  echo "Sykino is removed."
  exit 0
fi

version=$(cat "$here/VERSION")
mkdir -p "$root" "$bin" "$data/applications" "$data/icons/hicolor/512x512/apps"
# the new version beside the one that may be running, then "current" switched over in one step
rm -rf "$root/$version.part"
cp -a "$here/sykino" "$root/$version.part"
rm -rf "$root/$version"
mv "$root/$version.part" "$root/$version"
ln -sfn "$version" "$root/current.part" && mv -T "$root/current.part" "$root/current"
# only this one and the one before it are kept (that may be the one running now); by install time, not name,
# since names went from dates (2026.10.25-1754) to plain numbers (1.0)
ls -1t "$root" | grep -v '^current' | grep -vxF "$version" | tail -n +2 | while read -r old; do rm -rf "${root:?}/$old"; done

cat > "$bin/sykino" <<EOF
#!/bin/sh
# libmpv needs C number formatting, set before the app starts
export LC_NUMERIC=C
exec "$root/current/bin/sykino" "\$@"
EOF
chmod 755 "$bin/sykino"
cp "$here/sykino.png" "$data/icons/hicolor/512x512/apps/sykino.png"
# (in quotes: a home folder may have a space in its name)
exec_line=$(printf 'Exec="%s/sykino" %%U' "$bin" | sed 's/[&|\\]/\\&/g')
sed "s|^Exec=.*|$exec_line|" "$here/sykino.desktop" > "$data/applications/sykino.desktop"
command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$data/applications" >/dev/null 2>&1 || true

echo "Sykino $version is installed. Open it from your app menu."
# films play through mpv's library, which comes from the system
# (ldconfig lives in sbin, which isn't on a normal user's PATH on Debian and others)
if ! { ldconfig -p || /sbin/ldconfig -p || /usr/sbin/ldconfig -p; } 2>/dev/null | grep -q 'libmpv\.so'; then
  echo
  echo "One more thing: Sykino plays films with mpv. Install it from your software store, or:"
  if command -v apt-get >/dev/null 2>&1; then echo "  sudo apt install libmpv2      (older systems: libmpv1)"
  elif command -v dnf >/dev/null 2>&1; then echo "  sudo dnf install mpv-libs     (if some films then stay black: Fedora has their formats in RPM Fusion)"
  elif command -v zypper >/dev/null 2>&1; then echo "  sudo zypper install libmpv2"
  elif command -v pacman >/dev/null 2>&1; then echo "  sudo pacman -S mpv"
  else echo "  the 'libmpv' (or 'mpv') package"
  fi
fi
