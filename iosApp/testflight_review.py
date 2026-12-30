#!/usr/bin/env python3
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

"""After a build reaches TestFlight: fill in everything Apple's Beta App Review asks for and send the build to it.

Sets the test information (what Sykino is, the feedback email), the contact for Apple's reviewer, the sign-in the
reviewer uses (a Jellyfin server that answers from the internet), puts the build in the "Public" group with the
public link on, and submits it for review. Run by .github/workflows/ios.yml after the upload; plain Python, no extras
(openssl signs the key).

Environment: KEY_ID, ISSUER_ID, KEY_PATH (the App Store Connect key), VERSION, BUILD (the build sent),
REVIEW_CONTACT ("First Last, email, phone"), REVIEW_SERVER, REVIEW_USER, REVIEW_PASSWORD.
DRY_RUN=1 prints what would be sent instead of sending it.
"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

API = "https://api.appstoreconnect.apple.com/v1"
BUNDLE_ID = "app.sykino"
GROUP = "Public"
LOCALE = "en-US"

DESCRIPTION = (
    "Sykino plays the films and series on your own Jellyfin media server: browse your library, watch with the "
    "subtitles and audio track you choose, carry on where you left off on any device, and cast to a TV."
)
WHATS_NEW = "Sign in to your Jellyfin server and watch something: browsing, playing, subtitles and casting."


def env(name, default=""):
    return os.environ.get(name, default).strip()


DRY = env("DRY_RUN") == "1"


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def der_to_raw(der):
    # openssl gives an ASN.1 ECDSA signature; JWT wants the two 32-byte numbers side by side
    def read_int(buf, i):
        assert buf[i] == 0x02
        n = buf[i + 1]
        return buf[i + 2:i + 2 + n], i + 2 + n
    assert der[0] == 0x30
    i = 3 if der[1] & 0x80 else 2
    r, i = read_int(der, i)
    s, _ = read_int(der, i)
    return r.lstrip(b"\0").rjust(32, b"\0") + s.lstrip(b"\0").rjust(32, b"\0")


_token = (0, "")


def token():
    global _token
    now = int(time.time())
    if now < _token[0] - 60:
        return _token[1]
    head = b64(json.dumps({"alg": "ES256", "kid": env("KEY_ID"), "typ": "JWT"}).encode())
    body = b64(json.dumps({"iss": env("ISSUER_ID"), "iat": now, "exp": now + 1100, "aud": "appstoreconnect-v1"}).encode())
    signing = f"{head}.{body}".encode()
    der = subprocess.run(["openssl", "dgst", "-sha256", "-sign", env("KEY_PATH")], input=signing,
                         capture_output=True, check=True).stdout
    _token = (now + 1100, f"{head}.{body}.{b64(der_to_raw(der))}")
    return _token[1]


def call(method, path, body=None, ok_codes=(200, 201, 204)):
    url = path if path.startswith("http") else API + path
    if DRY and method != "GET":
        print(f"[dry run] {method} {url}\n{json.dumps(body, indent=2)}")
        return {"data": {"id": "dry-run", "attributes": {}}}
    req = urllib.request.Request(url, method=method, data=json.dumps(body).encode() if body is not None else None,
                                 headers={"Authorization": f"Bearer {token()}", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            text = r.read().decode()
            return json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        detail = e.read().decode(errors="replace")
        if e.code in ok_codes:
            return {}
        raise SystemExit(f"Apple said no to {method} {path} ({e.code}):\n{detail}")


def one(path):
    data = call("GET", path).get("data") or []
    return data[0] if data else None


def main():
    for name in ("KEY_ID", "ISSUER_ID", "KEY_PATH", "VERSION", "BUILD"):
        if not env(name):
            raise SystemExit(f"{name} is missing")

    contact = [p.strip() for p in env("REVIEW_CONTACT").split(",")]
    server, user, password = env("REVIEW_SERVER"), env("REVIEW_USER"), env("REVIEW_PASSWORD")
    missing = []
    if len(contact) != 3 or not all(contact) or " " not in contact[0]:
        missing.append('REVIEW_CONTACT ("First Last, email, phone")')
    if not (server and user and password):
        missing.append("REVIEW_PASSWORD (the review sign-in)")
    if missing:
        raise SystemExit("Missing GitHub secrets: " + "; ".join(missing) + " (see iosApp/TESTFLIGHT.md)")
    name, email, phone = contact
    first, last = name.split(" ", 1)

    app = one(f"/apps?filter[bundleId]={BUNDLE_ID}")
    if not app:
        raise SystemExit(f"No app with bundle ID {BUNDLE_ID} in App Store Connect (step 2 of iosApp/TESTFLIGHT.md)")
    app_id = app["id"]

    # wait for Apple to finish processing the upload (usually 5 to 30 minutes)
    version, build_no = env("VERSION"), env("BUILD")
    deadline = time.time() + 90 * 60
    while True:
        build = one(f"/builds?filter[app]={app_id}&filter[version]={build_no}"
                    f"&filter[preReleaseVersion.version]={version}&limit=1")
        state = build["attributes"].get("processingState") if build else "not there yet"
        print(f"build {version} ({build_no}): {state}", flush=True)
        if state == "VALID":
            break
        if state in ("FAILED", "INVALID"):
            raise SystemExit("Apple couldn't process the build; App Store Connect → TestFlight shows why")
        if time.time() > deadline:
            raise SystemExit("Apple is still processing after 90 minutes; send it to review from App Store Connect")
        time.sleep(60)
    build_id = build["id"]

    # test information: what Sykino is, where feedback goes
    loc = one(f"/betaAppLocalizations?filter[app]={app_id}&filter[locale]={LOCALE}") or one(f"/apps/{app_id}/betaAppLocalizations")
    attrs = {"description": DESCRIPTION, "feedbackEmail": email}
    if loc:
        call("PATCH", f"/betaAppLocalizations/{loc['id']}",
             {"data": {"type": "betaAppLocalizations", "id": loc["id"], "attributes": attrs}})
    else:
        call("POST", "/betaAppLocalizations",
             {"data": {"type": "betaAppLocalizations", "attributes": {"locale": LOCALE, **attrs},
                       "relationships": {"app": {"data": {"type": "apps", "id": app_id}}}}})

    # what Apple's reviewer needs: who to contact, and a Jellyfin server to sign in to
    notes = (
        "Sykino is a player for Jellyfin, the free self-hosted media server; it has no content or accounts of its "
        "own, so it needs a Jellyfin server to show anything.\n\n"
        "To review it:\n"
        "1. Open Sykino, pick a language, then tap \"Enter an address yourself\".\n"
        f"2. Enter the server address {server} and tap Go.\n"
        f"3. Tap the user \"{user}\" (or type it) and enter the password from the sign-in fields above.\n"
        "4. Browse the library and play any film.\n\n"
        "All media on this server is public domain or freely licensed."
    )
    if "demo.jellyfin.org" in server:
        notes += " It is the Jellyfin project's public demo server, which resets daily."
    call("PATCH", f"/betaAppReviewDetails/{app_id}",
         {"data": {"type": "betaAppReviewDetails", "id": app_id, "attributes": {
             "contactFirstName": first, "contactLastName": last, "contactEmail": email, "contactPhone": phone,
             "demoAccountRequired": True, "demoAccountName": user, "demoAccountPassword": password,
             "notes": notes}}})

    # what to test, for this build
    bl = one(f"/builds/{build_id}/betaBuildLocalizations")
    if bl:
        call("PATCH", f"/betaBuildLocalizations/{bl['id']}",
             {"data": {"type": "betaBuildLocalizations", "id": bl["id"], "attributes": {"whatsNew": WHATS_NEW}}})
    else:
        call("POST", "/betaBuildLocalizations",
             {"data": {"type": "betaBuildLocalizations", "attributes": {"locale": LOCALE, "whatsNew": WHATS_NEW},
                       "relationships": {"build": {"data": {"type": "builds", "id": build_id}}}}})

    # the public group, with its link on
    group = one(f"/betaGroups?filter[app]={app_id}&filter[name]={GROUP}&filter[isInternalGroup]=false")
    if not group:
        group = call("POST", "/betaGroups",
                     {"data": {"type": "betaGroups", "attributes": {
                         "name": GROUP, "publicLinkEnabled": True, "publicLinkLimitEnabled": False,
                         "feedbackEnabled": True},
                         "relationships": {"app": {"data": {"type": "apps", "id": app_id}}}}})["data"]
    elif not group["attributes"].get("publicLinkEnabled"):
        call("PATCH", f"/betaGroups/{group['id']}",
             {"data": {"type": "betaGroups", "id": group["id"], "attributes": {"publicLinkEnabled": True}}})
    call("POST", f"/betaGroups/{group['id']}/relationships/builds",
         {"data": [{"type": "builds", "id": build_id}]})

    # off to Beta App Review (a build Apple already approved, or one waiting, is fine as it is)
    call("POST", "/betaAppReviewSubmissions",
         {"data": {"type": "betaAppReviewSubmissions",
                   "relationships": {"build": {"data": {"type": "builds", "id": build_id}}}}},
         ok_codes=(200, 201, 204, 409))

    link = (group.get("attributes") or {}).get("publicLink")
    print(f"Sykino {version} ({build_no}) is with Apple's Beta App Review (the first one takes about a day).")
    print(f"Public link, works once Apple approves: {link}" if link else
          "The public link shows in App Store Connect → TestFlight → Public once Apple approves.")


if __name__ == "__main__":
    sys.exit(main())
