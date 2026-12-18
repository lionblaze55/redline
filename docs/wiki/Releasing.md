# Releasing

Every release is signed with the same permanent key, so new versions install over old ones. The key never goes into the repository.

## Making a release

1. Add a section for the new version at the top of `CHANGELOG.md` (`## [0.4.2] - 2026-12-18`, then the notes).
2. In `app/build.gradle.kts`, increase `versionCode` by one and set `versionName`.
3. Commit and push to `main`.
4. Publish it, in one of two ways.

**From a signed build (how it's done now).** Run `tools/drop-release.sh` with the signing variables set:

```
REDLINE_KEYSTORE=/path/to/redline-release.jks REDLINE_STORE_PASSWORD=... \
REDLINE_KEY_ALIAS=redline REDLINE_KEY_PASSWORD=... tools/drop-release.sh
```

It runs the unit tests, builds the signed release APK, and force-pushes it to the `apk-drop` branch along with its version and the `main` commit it was built from. The **Publish APK** workflow on that branch (`tools/publish-apk.yml`, copied there by the script) then:

1. creates the tag `v<version>` on that `main` commit,
2. creates the GitHub release *Redline <version>*, marked as latest, with `redline.apk`, its SHA-256 checksum, and that version's changelog section as notes,
3. rebuilds the website so it shows the new version and download size.

The branch only ever holds the latest drop, so it doesn't grow. The script refuses to run without the keystore, so a debug-signed APK can't be published by accident, and it refuses to run with uncommitted changes, so the release always matches `main`.

**Fully on GitHub.** If the key is stored in the repository secrets (below), the **Release** workflow does all of this by itself whenever `versionName` changes on `main`. Without the secrets it skips quietly and leaves releasing to the drop.

Either way, a version that already has a release is never published twice.

The website and README download buttons point to `releases/latest/download/redline.apk`, so they always get the newest version.

## Version numbers

- `versionCode` must increase with every release; Android refuses to install a lower one over a higher one.
- `versionName` follows major.minor.patch: patch for fixes, minor for new features, major for big changes in how the app works.

## Signing

Android only installs an update over an existing app if both are signed with the same key. Keep a backup of `redline-release.jks` and its password somewhere safe and private. If the key is lost, the next version can't update existing installs.

For the fully-on-GitHub route, add these in **Settings › Secrets and variables › Actions**:

| Secret | Value |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | the keystore, base64-encoded (`base64 -w0 redline-release.jks`) |
| `SIGNING_STORE_PASSWORD` | the keystore password |
| `SIGNING_KEY_ALIAS` | `redline` |
| `SIGNING_KEY_PASSWORD` | the key password |

Locally, `./gradlew :app:assembleRelease` signs with the same key when the `REDLINE_*` variables are set, and with the debug key otherwise.

## If a release fails

Open the failed run in the Actions tab. If the drop was published but the workflow failed, fix the cause and run `tools/drop-release.sh` again; nothing is published twice.
