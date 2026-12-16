# Sykino on TestFlight

The iPhone app is ready for TestFlight. GitHub's Mac builds it, signs it and sends it to Apple, so no Mac is
needed here. What's left can only be done with the Apple Developer account. It's a one-time setup, about 30 minutes.

## 1. The Apple Developer account

1. Join the Apple Developer Program at https://developer.apple.com/programs/enroll/ ($99 a year).
   Use your normal Apple ID, which needs two-factor sign-in turned on. Enrolling as an individual is fine.
   Apple can take up to two days to approve it.
2. Find your **Team ID**: https://developer.apple.com/account → Membership details → Team ID (10 letters and digits).

## 2. Tell Apple about Sykino

1. Register the app's ID: https://developer.apple.com/account/resources/identifiers/add/bundleId
   - App IDs → App → Continue
   - Description: `Sykino`
   - Bundle ID: Explicit, `app.sykino`
   - Leave every capability off → Continue → Register
2. Create the app in App Store Connect: https://appstoreconnect.apple.com/apps → **+** → New App
   - Platform: iOS
   - Name: `Sykino`. The name must be free on the App Store; if it's taken, try `Sykino Player`. People see this name.
   - Primary language: English (U.K.) or English (U.S.)
   - Bundle ID: `app.sykino` (from the list)
   - SKU: `sykino`
   - User access: Full access

## 3. A key so GitHub can send builds

1. App Store Connect → Users and Access → Integrations → App Store Connect API → Team Keys → **+**
   - Name: `GitHub`
   - Access: **Admin**. Admin is needed so Apple's cloud signing can make the certificate by itself.
2. **Download the key** (a `.p8` file). Apple lets you download it only once, so keep it somewhere safe.
3. Note the **Key ID** (next to the key) and the **Issuer ID** (above the list).

## 4. Put the four values on GitHub

Go to https://github.com/Goodborn/Sykino/settings/secrets/actions → **New repository secret**, four times:

| Name | Value |
|---|---|
| `APPLE_TEAM_ID` | the Team ID from step 1 |
| `ASC_KEY_ID` | the Key ID |
| `ASC_ISSUER_ID` | the Issuer ID |
| `ASC_KEY_P8` | the whole text of the `.p8` file (open it in a text editor; copy everything, including the BEGIN and END lines) |

GitHub keeps secrets hidden: nobody can read them back, and the build never prints them.

## 5. Send a build

Push a tag:

```bash
git tag ios-testflight-1 refs/heads/main && git push origin refs/tags/ios-testflight-1
```

The build takes about 11 minutes on GitHub's Mac, which is about 110 of the 2,000 free Mac minutes a month. It takes
the version number of the release with the same code; TestFlight needs a higher number each time, which Sykino's
numbers always are. Delete the tag afterwards. Apple then checks the build, usually within minutes, and it appears in
App Store Connect → Sykino → TestFlight.

## 6. Get it on phones

**You, and up to 100 people on your App Store Connect team:** TestFlight → Internal Testing → **+** → add yourself.
There's no review, so it's ready to install straight away.

**Anyone else, through a link (up to 10,000 people):**
1. TestFlight → External Testing → **+** → a group called `Friends` → add the build.
2. Fill in Test Information:
   - a feedback email
   - a line on what to test, for example "Watching films from your own Jellyfin server"
   - **Sign-in information for Apple's reviewer.** Sykino needs a Jellyfin server, so give them a server address
     that works from the internet and an account on it. You could make a separate user with a few films on your
     own server, or use https://demo.jellyfin.org/stable if its sign-in works for you. Without a server they can
     sign in to, Apple turns the build down.
3. Submit for review. The first build takes about a day; later builds are usually quicker.
4. Turn on **Public Link** and share it.

**What the other person does:** install **TestFlight** from the App Store, open the link, tap **Install**. New builds
show up in TestFlight by themselves. Each build lasts 90 days, so send a new one at least that often.

## Good to know

- The TestFlight build doesn't offer its own updates, because TestFlight brings them. The GitHub `Sykino.ipa`
  (for SideStore or LiveContainer) still opens the download page when a new version is out.
- `iosApp/Sykino/PrivacyInfo.xcprivacy` is what the app tells Apple about privacy. For the App Store's privacy page,
  the matching answers are:
  - Data Used to Track You: none.
  - Data Not Linked to You: Diagnostics (crash data and other diagnostic data), only when someone sends a problem
    report.
- Going from TestFlight to the real App Store later uses the same account and build. It also needs screenshots, a
  description and a privacy policy page.
