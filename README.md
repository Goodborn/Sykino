<p align="center"><img src="screenshots/hero.webp" width="100%" alt="Sykino. Your own cinema. On every screen. A beautiful home for your Jellyfin films, free, with no ads."></p>

<p align="center">
  <img alt="Google TV" src="https://img.shields.io/badge/Google%20TV-000?style=flat-square&logo=googletv&logoColor=E8C27E">
  <img alt="Android" src="https://img.shields.io/badge/Android-000?style=flat-square&logo=android&logoColor=E8C27E">
  <img alt="Linux" src="https://img.shields.io/badge/Linux-000?style=flat-square&logo=linux&logoColor=E8C27E">
  <img alt="Windows" src="https://img.shields.io/badge/Windows-000?style=flat-square&logo=windows&logoColor=E8C27E">
  <img alt="For Jellyfin" src="https://img.shields.io/badge/For%20Jellyfin-000?style=flat-square&logo=jellyfin&logoColor=E8C27E">
  <img alt="Free, no ads, no tracking" src="https://img.shields.io/badge/Free%20·%20No%20ads%20·%20No%20tracking-E8C27E?style=flat-square">
  <a href="LICENSE"><img alt="Open source, GPL 3.0" src="https://img.shields.io/badge/Open%20source-GPL%203.0-000?style=flat-square&labelColor=E8C27E"></a>
</p>

<p align="center"><img src="screenshots/screens.webp" width="100%" alt="Sykino on a TV and a phone, a film's page and the player, in black and champagne"></p>

<p align="center"><img src="screenshots/only.webp" width="100%" alt="Only in Sykino: Find a line, Bedtimes, Stutter rescue, Your profile, and server set-up in three answers"></p>
<p align="center"><img src="screenshots/better.webp" width="100%" alt="Better in Sykino: Clarity, Film Pace, the picture kept when only the sound is converted, Hush, a Kids profile and Watch party"></p>
<p align="center"><img src="screenshots/features.webp" width="100%" alt="And all the rest: original quality, skip intros, chapters, subtitles, sleep timer, player lock, downloads, search by story, finds your server, who's watching, server admin, updates itself"></p>

<h2 align="center">How to install</h2>

<p align="center">
  <a href="https://github.com/Goodborn/Sykino/releases/latest/download/Sykino.apk"><img src="screenshots/get-android.webp" height="96" alt="Download for Android"></a>
  <a href="#google-tv"><img src="screenshots/get-tv.webp" height="96" alt="Install on Google TV"></a>
  <a href="#linux-pc"><img src="screenshots/get-pc.webp" height="96" alt="Download for Linux"></a>
</p>

### Android phone
Tap **Download for Android** on your phone, open the file and tap **Install**.<br>
<sub>Android 8 or newer. Your phone may ask to allow installs from the browser. That's normal outside the Play Store.</sub>

### Google TV
Install **[Downloader](https://play.google.com/store/apps/details?id=com.esaba.downloader)** from the TV's app store, then type this address into it:

```
github.com/Goodborn/Sykino/releases/latest/download/Sykino.apk
```

### Linux PC
Any Linux (CachyOS, Arch, Ubuntu, Mint, Fedora, Debian…): open a terminal, paste this one line and press Enter:

```bash
sh -c 'u=https://github.com/Goodborn/Sykino/releases/latest/download d=$(mktemp -d); if command -v pacman >/dev/null; then curl -fL -o "$d/sykino.pkg.tar.zst" "$u/sykino-latest-x86_64.pkg.tar.zst" && sudo pacman -U --noconfirm "$d/sykino.pkg.tar.zst"; else curl -fL "$u/sykino-linux-x86_64.tar.gz" | tar -xz -C "$d" && sh "$d"/*/install.sh; fi'
```
<sub>On Arch, CachyOS or Manjaro it installs Sykino's Arch package (type your password once); on any other Linux it needs no password. Either way Sykino is in your app menu and updates itself. It plays films with mpv: install mpv from your software store if it isn't there (the installer says how).</sub>
<sub>No server yet? Sykino sets one up on this PC.</sub>

### Windows PC
Download **[Sykino.msi](https://github.com/Goodborn/Sykino/releases/latest/download/Sykino.msi)** and open it. Sykino installs in a few seconds and opens.<br>
<sub>Windows 10 or 11, 64-bit. Windows may say it protected your PC, as it does for apps it doesn't know yet: click <b>More info</b>, then <b>Run anyway</b>. No server yet? Sykino sets one up on this PC.</sub>

<p align="center"><sub>Sykino finds your home server by itself and tells you when there's an update. Your films stay on your own computer.</sub></p>

<h2 align="center">Open source</h2>

<p align="center">Every line of Sykino is here, under the <a href="LICENSE">GNU GPL 3.0</a>. Read it, build it yourself, or help make it better.<br>
<sub>Forks stay open source, keep the credit <i>"Based on Sykino by Goodborn"</i> and pick their own name and icon (<a href="NOTICE">NOTICE</a>).</sub></p>

---

<p align="center"><sub>Pictures: Blender Studio's open films, CC BY · An unofficial client for <a href="https://jellyfin.org">Jellyfin</a>, not affiliated with or endorsed by the Jellyfin project · © 2026 Goodborn, open source under the <a href="LICENSE">GNU GPL 3.0</a> · <a href="PRIVACY.md">Privacy</a></sub></p>
