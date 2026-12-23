#!/usr/bin/env bash
# Publishes the current version as a GitHub release, from a build signed on this machine.
#
#   REDLINE_KEYSTORE=/path/to/redline-release.jks REDLINE_STORE_PASSWORD=... \
#   REDLINE_KEY_ALIAS=redline REDLINE_KEY_PASSWORD=... tools/drop-release.sh
#
# 1. Runs the unit tests and builds the release APK signed with the release key.
# 2. Force-pushes it to the apk-drop branch with its version and the current main commit.
# 3. The "Publish APK" workflow on that branch creates the release v<version> with the changelog
#    section as notes and a SHA-256 checksum, then rebuilds the website.
#
# Run it after the version bump is pushed to main. A version that already has a release is skipped.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -z "${REDLINE_KEYSTORE:-}" ] || [ ! -f "$REDLINE_KEYSTORE" ]; then
  echo "REDLINE_KEYSTORE isn't set to the release keystore; refusing to publish a debug-signed APK." >&2
  echo "See docs/wiki/Releasing.md." >&2
  exit 1
fi
if [ -n "$(git status --porcelain)" ]; then
  echo "There are uncommitted changes; commit and push them first so the release matches main." >&2
  exit 1
fi
if [ "$(git ls-remote origin refs/heads/main | cut -f1)" != "$(git rev-parse HEAD)" ]; then
  echo "HEAD isn't what's on GitHub's main; push it first so the release tag has a commit to point at." >&2
  exit 1
fi

version=$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
commit=$(git rev-parse HEAD)
./gradlew -q :app:testDebugUnitTest :app:assembleRelease

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/release" "$work/.github/workflows"
cp app/build/outputs/apk/release/app-release.apk "$work/release/redline.apk"
echo "$version" > "$work/release/version.txt"
echo "$commit" > "$work/release/commit.txt"
cp tools/publish-apk.yml "$work/.github/workflows/publish-apk.yml"

remote=$(git remote get-url origin)
name=$(git config user.name); email=$(git config user.email)
(
  cd "$work"
  git init -q -b apk-drop
  git add -A
  git -c user.name="$name" -c user.email="$email" commit -q -m "Redline $version (built from $commit)"
  git push -q -f "$remote" apk-drop:apk-drop
)
echo "Pushed Redline $version to apk-drop; the Publish APK workflow will release it."
