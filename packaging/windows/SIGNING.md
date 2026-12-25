# Signing Sykino for Windows

New users see "Windows protected your PC" because Sykino's installer isn't signed. SignPath Foundation signs open-source
apps for free. Everything on Sykino's side is ready; what's left can only be done once the repository is public, because
SignPath only accepts public projects that already have a release.

## What to expect

- **The warning doesn't vanish on the first day.** Windows then shows a verified publisher, but it still warns until enough
  people have installed Sykino: Microsoft says several weeks and hundreds of installs. Unsigned, that trust starts from zero
  with every release; signed, it can carry over to the next one.
- The publisher Windows shows is **SignPath Foundation**, not Goodborn. That's how the free certificate works.
- Every release waits for **your approval** at SignPath: one click.
- SignPath decides which projects it takes, and doesn't promise to.
- `libmpv-2.dll` stays unsigned: it isn't Sykino's own file, so SignPath doesn't allow signing it. A PC with Smart App Control
  on may still refuse it.

## 1. Before applying

1. The repository is public, with a release anyone can download.
2. Two-factor sign-in is on for your GitHub account (SignPath asks for it, and for SignPath itself).
3. The README has this section. SignPath requires it on the project's front page, so add it just before applying:

   ```markdown
   ## Code signing policy

   Free code signing provided by [SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org).

   - Committer, reviewer and approver: [Goodborn](https://github.com/Goodborn)
   - Privacy: [Sykino's privacy policy](PRIVACY.md)
   ```

## 2. Apply

Fill in the form at https://signpath.org/apply with the repository https://github.com/Goodborn/Sykino. The licence is
GPL-3.0-or-later; if they ask about NOTICE, its extra terms are the credit and name terms section 7 of the GPL allows.

## 3. Set up the project at SignPath

Once they've said yes, sign in at https://app.signpath.io:

1. Link the trusted build system **GitHub.com** to the project.
2. The project's slug is `sykino`.
3. Add two artifact configurations, pasting in the files from `packaging/windows/signpath/`:
   `sykino` (from `sykino.xml`) and `sykino-beta` (from `sykino-beta.xml`).
4. The signing policy with the real certificate has the slug `release-signing`, with you as approver.
5. Make an API token for a user who may submit to that policy.

## 4. Switch it on

On GitHub: Sykino → Settings → Secrets and variables → Actions.

- Secret `SIGNPATH_API_TOKEN`: the token.
- Variable `SIGNPATH_ORGANIZATION_ID`: the organization id SignPath shows. **This is the switch.**

From then on `tools/publish.sh` has GitHub build the Windows installer, waits for your approval at SignPath, checks who
signed what came back, and goes on. Nothing is published if any of that fails. `JB_SIGN_WINDOWS=0` leaves the signing out
once; deleting the variable switches it off.

## Trying it without SignPath

`JB_SIGN_TEST=1 tools/sign-windows.sh 3000001 0.1` goes the same way with a throwaway certificate nobody trusts.
Never hand that installer out.
