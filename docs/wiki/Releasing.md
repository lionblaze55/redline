# Releasing

Releases are built and published by GitHub Actions. You never build a release APK by hand.

## Making a release

1. Add the changes to `CHANGELOG.md` under a heading for the new version.
2. In `app/build.gradle.kts`, increase `versionCode` by one and set `versionName` (for example `0.2.1` → `0.3.0`).
3. Commit and push to `main`.

The **Release** workflow sees that `app/build.gradle.kts` changed, reads `versionName`, and, if there's no release for that version yet:

1. runs the unit tests,
2. builds the release APK (minified with R8),
3. creates the tag `v<versionName>` and a GitHub release named *Redline v<versionName>*, marked as latest, with `redline.apk` attached.

The website and README download buttons point to `releases/latest/download/redline.apk`, so they pick up the new version automatically, and the version number on the website is filled in from `app/build.gradle.kts` when the site is published.

You can also run the workflow by hand from the Actions tab. Pushing a `v*` tag also triggers it.

## Version numbers

- `versionCode` must increase with every release; Android refuses to install a lower one over a higher one.
- `versionName` follows major.minor.patch: patch for fixes, minor for new features, major for big changes in how the app works.

## Signing

Android only installs an update over an existing app if both are signed with the same key.

Without signing secrets, the workflow signs with the build machine's debug key. GitHub's runners use a fresh debug key each time, so **updates won't install over each other** until you set up a permanent key. Set one up before telling people to rely on updates.

### Setting up a release key

1. Create a keystore once, on your own computer, and keep it safe. If you lose it, existing users must uninstall to update.
   ```
   keytool -genkeypair -v -keystore redline-release.jks -alias redline \
     -keyalg RSA -keysize 4096 -validity 10000
   ```
2. Encode it: `base64 -w0 redline-release.jks > keystore.txt` (on macOS: `base64 -i redline-release.jks -o keystore.txt`).
3. In the GitHub repository, go to **Settings › Secrets and variables › Actions** and add:

   | Secret | Value |
   |---|---|
   | `SIGNING_KEYSTORE_BASE64` | the contents of `keystore.txt` |
   | `SIGNING_STORE_PASSWORD` | the keystore password |
   | `SIGNING_KEY_ALIAS` | `redline` (or the alias you chose) |
   | `SIGNING_KEY_PASSWORD` | the key password |

4. Delete `keystore.txt`. Never commit the keystore.

From the next release on, APKs are signed with your key. Anyone with a debug-signed version installs the first release-signed version by uninstalling first (their logs and settings are lost); after that, updates install normally.

Locally, the same environment variables (`REDLINE_KEYSTORE`, `REDLINE_STORE_PASSWORD`, `REDLINE_KEY_ALIAS`, `REDLINE_KEY_PASSWORD`) sign a local `assembleRelease`.

## If a release fails

Open the failed run in the Actions tab. The usual causes are a failing test (fix it and push again; the workflow retries because the release still doesn't exist) or a wrong signing secret (the "Test and build" step fails at `packageRelease`).
