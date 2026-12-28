# Maintenance

What it takes to keep Redline working over the years, for one person with little time.

## If you do nothing

The app goes on working. It has no server and no accounts, and needs no subscriptions. Three things reach the internet, and the rest works without them:

| What | Used for | If it goes away |
|---|---|---|
| GitHub | The update check, downloads, the website | The app stops offering updates |
| OpenStreetMap tiles | The map behind a drive's route | The route is drawn without a map |
| Your own server, if you set one up | Live upload | Only that feature stops |

What does wear out is the build: new versions of Android and of the build tools appear every year. Skipping a year is fine. After three or four, catching up is a weekend's work.

## Now and then

- **Problem reports.** Ask for the shared adapter log; [Debugging](Debugging.md) says how to read it.
- **Dependency updates.** GitHub opens pull requests for them (Dependabot). If the build passes on one, merge it. If it fails, close it and do the update by hand when you have time. Nothing breaks if you leave them.

## Once a year

**A new Android version.** In `app/build.gradle.kts`, raise `compileSdk` first. Build and fix any errors. Then raise `targetSdk`, and read Google's page on "behavior changes" for that version, looking for these, which Redline depends on: Bluetooth permissions, foreground services, location, and notifications. Test on a real phone with a real adapter: connect, turn the screen off for a few minutes, and check that it's still recording.

`minSdk` is the oldest Android supported (24 is Android 7). Raise it only when a library forces you to.

**Library versions.** They're all in `gradle/libs.versions.toml`. Update in this order, building and running the tests after each:

1. Gradle itself: `./gradlew wrapper --gradle-version <new>`
2. `agp`, the Android build plugin. Its release notes say which Gradle it needs.
3. `kotlin`
4. `compose-bom`, which sets all the Compose versions at once
5. the rest

Major versions of `agp` can need changes to the build files; Android Studio's **AGP Upgrade Assistant** makes most of them.

After updating Compose, [render the screenshots](Building-and-Testing.md#screenshots) and look through them. That's the quickest way to see if a screen has changed.

**The list of cars.** Add the new model year: [Updating the list of cars](Building-and-Testing.md#updating-the-list-of-cars).

## The signing key

This is the only thing you can't replace. Android installs an update only if it's signed with the same key as the installed app. If `redline-release.jks` or its password is lost, everyone has to uninstall, losing their drives, before they can install your next version.

Keep two copies of the file and the password in different places, neither of them in the repository. Anyone who has the key can publish something that installs over Redline as if it came from you.

To check that a copy still works:

```
keytool -list -keystore redline-release.jks
```

## Keeping the code easy to work on

Three checks run on every push, and you can run them yourself:

| Check | What it makes sure of |
|---|---|
| `./gradlew :app:testDebugUnitTest` | The app still does what it did |
| `python3 tools/check_code.py` | Every class and function has a comment saying what it's for |
| `python3 tools/check_docs.py` | Links work, every source file is described in [Architecture](Architecture.md), every file and function the developer pages name still exists, and the sensor list is up to date |

If one of them gets in the way, it's short and has no dependencies, so change it.

A few habits do the rest:

- **One job per file.** If you can't say what a file is for in one sentence, split it. Past about 400 lines, ask yourself.
- **Comments say why.** What the code does, you can read. Why it's there (a car that answers oddly, an adapter that lies) you can't.
- **A bug fix comes with a test** that fails without it. Otherwise the bug comes back.
- **Write the changelog line while you still remember.** It becomes the release notes and the text in the app's update popup.

## Going back

Every release has a tag, so `git checkout v0.5.9` gives you exactly that version's code. `git log --oneline -- path/to/File.kt` lists what happened to a file, and `git bisect` finds the change that broke something.

To take a bad release back, don't delete it. Fix it, or revert the change with `git revert`, and publish a higher version. Android won't install an older one over a newer one.

## Taking over, or making your own version

The licence (GPL-3.0) lets anyone publish a changed version, as long as its source is public under the same licence. Change these:

| What | Where |
|---|---|
| The app's id, so both can be installed side by side | `applicationId` in `app/build.gradle.kts`. Leave `namespace` alone, as it's only used inside the code |
| The name | `app_name` in `app/src/main/res/values/strings.xml` |
| The links and the update check | `Links.kt` and `UpdateChecker.kt`. Leave the update check pointing at Redline and it will offer your users the wrong app |
| The signing key | Make your own: `keytool -genkeypair -v -keystore my.jks -alias mykey -keyalg RSA -keysize 4096 -validity 10000` |
| Website, README, Ko-fi link | `site/index.html`, `README.md`, `Links.kt` |

The website is published from the `gh-pages` branch: in the repository's **Settings › Pages**, choose "Deploy from a branch" and `gh-pages`. The wiki has to be created once by hand (open the Wiki tab and save any page) before the workflow can fill it.
