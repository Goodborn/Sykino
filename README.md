<p align="center"><img src="screenshots/hero.webp" width="100%" alt="Sykino. Your own cinema. On every screen. Features no other Jellyfin app has, and easier to use. Free, open source, no ads."></p>

<p align="center">
  <img alt="Google TV" src="https://img.shields.io/badge/Google%20TV-000?style=flat-square&logo=googletv&logoColor=E8C27E">
  <img alt="Android" src="https://img.shields.io/badge/Android-000?style=flat-square&logo=android&logoColor=E8C27E">
  <img alt="Linux" src="https://img.shields.io/badge/Linux-000?style=flat-square&logo=linux&logoColor=E8C27E">
  <img alt="Windows" src="https://img.shields.io/badge/Windows-000?style=flat-square&logo=windows&logoColor=E8C27E">
  <img alt="For Jellyfin" src="https://img.shields.io/badge/For%20Jellyfin-000?style=flat-square&logo=jellyfin&logoColor=E8C27E">
  <img alt="Free, no ads, no tracking" src="https://img.shields.io/badge/Free%20·%20No%20ads%20·%20No%20tracking-E8C27E?style=flat-square">
  <a href="LICENSE"><img alt="Open source, GPL 3.0" src="https://img.shields.io/badge/Open%20source-GPL%203.0-000?style=flat-square&labelColor=E8C27E"></a>
</p>

<p align="center">I vibe coded Sykino for myself and have been using it at home for months. Now I've decided to share it with everyone.</p>

<p align="center"><img src="screenshots/screens.webp" width="100%" alt="Sykino on a TV and a phone, a film's page and the player, in black and champagne"></p>

<p align="center"><img src="screenshots/only.webp" width="100%" alt="Only in Sykino: server set-up in three answers, films that arrive by themselves, Find a line, Stutter rescue and a space guard. Also stuck downloads swapped, actors to follow, casting when the TV can't reach the server, and Leaving soon"></p>
<p align="center"><img src="screenshots/better.webp" width="100%" alt="Better in Sykino: requests answered from a notification, bedtimes and a daily limit for the kids, your year in films, Hush, Watch party with chat, and subtitles fixed for everyone"></p>
<p align="center"><img src="screenshots/features.webp" width="100%" alt="And all the rest: casting to any TV, original quality, Film Pace, Clarity, skip intros, downloads, search, alerts, a release calendar, six languages, and lists of what's there in the film, for finding one, on the TV and for the owner"></p>

<h2 align="center">How to install</h2>

<p align="center">
  <a href="https://github.com/Goodborn/Sykino/releases/latest/download/Sykino.apk"><img src="screenshots/get-android.webp" height="96" alt="Download for Android"></a>
  <a href="#google-tv"><img src="screenshots/get-tv.webp" height="96" alt="Install on Google TV"></a>
  <br>
  <a href="https://github.com/Goodborn/Sykino/releases/latest/download/Sykino.msi"><img src="screenshots/get-windows.webp" height="96" alt="Download for Windows"></a>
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
sh -c 'd=$(mktemp -d) && curl -fL https://github.com/Goodborn/Sykino/releases/latest/download/sykino-linux-x86_64.tar.gz | tar -xz -C "$d" && sh "$d"/*/install.sh'
```
<sub>No password needed; Sykino is in your app menu and updates itself. It plays films with mpv: install mpv from your software store if it isn't there (the installer says how).</sub>
<sub>No server yet? Sykino sets one up on this PC.</sub>

### Windows PC
Download **[Sykino.msi](https://github.com/Goodborn/Sykino/releases/latest/download/Sykino.msi)** and open it. Sykino installs in a few seconds and opens.<br>
<sub>Windows 10 or 11, 64-bit. Windows may say it protected your PC, as it does for apps it doesn't know yet: click <b>More info</b>, then <b>Run anyway</b>. No server yet? Sykino sets one up on this PC.</sub>

<p align="center"><sub>Sykino finds your home server by itself and tells you when there's an update. Your films stay on your own computer.</sub></p>

<h2 align="center">Watch over it all with Goodiecat</h2>

<p align="center">Sykino's server and its helpers (Seerr, Radarr, Sonarr, Prowlarr, qBittorrent…) on one page: what's running, what's down, how full the drives are and what's downloading, on your computer and your phone. Restart an app with a tap, and get told when one stops.<br>
<b><a href="https://github.com/Goodborn/goodiecat">Get Goodiecat</a></b> · free and open source, set up with one line</p>

<p align="center">Or watch it work: <b><a href="https://github.com/Goodborn/goodieoffice">GoodieOffice</a></b> shows the same apps as people in a little 3D office, each busy, resting or asleep under a red light.</p>

<p align="center"><a href="https://github.com/Goodborn/goodiecat"><img src="screenshots/goodiecat-dashboard.webp" width="100%" alt="Goodiecat's dashboard on a computer and a phone: server health, every app with a green or red light, sources and downloads"></a></p>
<p align="center"><a href="https://github.com/Goodborn/goodiecat"><img src="screenshots/goodiecat-app.webp" width="80%" alt="Goodiecat's phone app: open or restart an app, alerts when one goes down, setup in seconds"></a></p>

<h2 align="center">Open source</h2>

<p align="center">Every line of Sykino is here, under the <a href="LICENSE">GNU GPL 3.0</a>. Read it, build it yourself, or help make it better.<br>
<sub>Forks stay open source, keep the credit <i>"Based on Sykino by Goodborn"</i> and pick their own name and icon (<a href="NOTICE">NOTICE</a>).</sub></p>

---

<p align="center"><sub>Pictures: Blender Studio's open films, CC BY · An unofficial client for <a href="https://jellyfin.org">Jellyfin</a>, not affiliated with or endorsed by the Jellyfin project · © 2026 Goodborn, open source under the <a href="LICENSE">GNU GPL 3.0</a> · <a href="PRIVACY.md">Privacy</a></sub></p>
