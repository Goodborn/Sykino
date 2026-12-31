# Sykino privacy policy

_Last updated: 30 December 2026_

Sykino is a player for your own Jellyfin media server. There are no accounts with us, no ads and no tracking. Nothing is sent to us by itself. The one thing that can reach us is a problem report, and only when you tap **Send a problem report**.

## What stays on your device

- **Your server's address and your sign-in** (an access token from your Jellyfin server), so you stay signed in. On Android the token is encrypted with a key kept in the device's secure keystore.
- **Your app settings**, like subtitle size or player layout.
- **Downloaded films and episodes**, if you download any, in the app's own storage. On a phone, uninstalling Sykino removes them.
- **The app's last crash**, if there was one. It only leaves the device inside a problem report you send.

## Problem reports

In About you can tap **Send a problem report**. It sends us:

- Sykino's version, which screen you sent it from and whether you were signed in
- the device's model (on a PC only "Linux PC" or "Windows PC") and its system version
- a number made from the app's own random ID, which only shows which reports come from the same device
- your Jellyfin server's version
- what Sykino did shortly before, the app's part of the device's log, and the last crash if there was one

Before it's sent, Sykino takes out passwords, keys, web, network and e-mail addresses, and your profile's, server's and computer's names. This is done automatically, so something unusual could be missed. Film titles may appear in the log.

Reports are stored with Cloudflare, only the developer reads them, and they are used only to fix Sykino. They are deleted after 180 days. As with any website, Cloudflare sees the internet address a report comes from; Sykino doesn't add it to the report.

If a report can't be sent, it waits on your device and goes the next time Sykino opens, or it is saved in your own Jellyfin server's log instead.

## Who Sykino talks to

- **Your Jellyfin server**, the one you choose, to show your library, play films and save where you stopped. What that server keeps is up to whoever runs it. Watch party chat goes through that server too; if someone reports a message, it's kept there for the server's owner, not sent to us.
- **The services you connect to it**, like Seerr for requests, if you or your server's owner use them.
- **TMDB** (themoviedb.org), for posters and pictures of films that aren't on your server, for example when you search for something to request. TMDB sees your internet address and which picture was asked for, as any website does.
- **GitHub**, to look for a newer version (not in the Google Play version, which Google Play updates). GitHub sees your internet address, as any website does.
- **Your TV**, when you cast. The film goes from your server to the TV. A Chromecast also loads Google's own player from Google.
- **The makers of the programs you install**, only when you ask Sykino on a PC to set up a server or its helpers: it then downloads them from their own pages.

## Permissions

- **Internet and network state**: to reach your server and notice when the connection changes.
- **Wi-Fi state, multicast and local network**: to find your server and your TVs on your home network. What it finds stays on your device.
- **Notifications**: to tell you when a film is ready, a new episode is in or someone asks for something. They come from Sykino on your own device.
- **Start after a restart, and running in the background**: to keep those notifications coming, and to keep the controls of a film you're casting.
- **Camera** (phones): only while you scan a TV's QR code to sign it in. The picture is never saved or sent.
- **Photos** (iPhone): to save your year in films, or to pick a profile picture, which goes to your own Jellyfin server.
- **The TV's home screen** (Google TV): to show what you're watching in its Continue watching row.
- **Install apps** (not in the Google Play version): to install an update when you tap Install.

## Children

Sykino doesn't collect data from children. A Jellyfin admin can set up a Kids profile that only shows family-rated films.

## This website

sykino.com has no cookies, no accounts and no visitor statistics of ours. It is hosted by Vercel, and loads its fonts from Google and a few scripts from cdnjs and unpkg. Each of them sees your internet address, as any website does.

## Changes

If this policy changes, the new version is published here with a new date.

## Contact

Questions, or a report you want deleted sooner: through the developer contact on Sykino's Google Play page, or on [GitHub](https://github.com/Goodborn/Sykino/issues).
