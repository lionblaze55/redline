# Building and testing

## Requirements

- JDK 17 or newer
- Android SDK with platform 36 (Android Studio installs it; on the command line, set `ANDROID_HOME` or create `local.properties` with `sdk.dir=...`)
- Python 3, only for the [sensor reference generator](#generated-docs)

Gradle itself comes with the project (`./gradlew`).

## Build

```
git clone https://github.com/lionblaze55/redline
cd redline
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease      # minified with R8; debug-signed unless signing env vars are set
```

Or open the folder in Android Studio and press Run.

To install on a connected phone: `./gradlew :app:installDebug`.

## Tests

```
./gradlew :app:testDebugUnitTest
```

Takes a minute or two. No device or emulator needed.

| Test class | What it covers |
|---|---|
| `ParserTest` | Reading adapter replies: CAN 11/29-bit, headers on/off, multi-frame, K-line, errors and noise. Also codes, readiness, equations |
| `EndToEndTest` | `ObdSession` against the simulator: connecting, protocol fallback, damaged replies, codes, VIN, custom PIDs, on CAN and K-line |
| `FeaturesTest` | Mode 05/06/09, module scan, J1939, CAN monitoring, DBC, Torque CSV, performance timers, CSV export |
| `ObdManagerTest` | A whole connection: what gets polled, a car that goes silent, lost signals, reconnecting, when drives end |
| `LogicTest` | The pure pieces on their own: poll plan and scheduler, filters |
| `DriveComputerTest` | Calculated values and the trip |
| `TerrainTest` | Grade, climb, the fuel model |
| `CarLinkTest`, `DashboardsTest` | Recognising cars; the Auto dashboard, dashboard files, the car list |
| `UpdatesTest` | The update check |

One class: `./gradlew :app:testDebugUnitTest --tests '*DriveComputerTest*'`. In Android Studio, click the green arrow next to any test.

Test reports: `app/build/reports/tests/testDebugUnitTest/index.html`.

## Screenshots

```
./gradlew :app:testDebugUnitTest -Pscreens=true --tests '*ScreenshotTest*'
```

Renders every main screen with Robolectric's native graphics against the simulator, in dark and light themes and in landscape, to `app/build/screens/*.png`. The first run downloads an Android runtime (a few hundred MB) and takes a few minutes. These are the images on the website and in the README; to update them, convert to WebP and copy into `docs/screenshots/` (the website build picks them up from there):

```
for f in app/build/screens/*.png; do cwebp -q 82 "$f" -o "docs/screenshots/$(basename "${f%.png}").webp"; done
```

## Checks on the code and docs

```
python3 tools/check_code.py     # every class and function has a comment, every file says what it's for
python3 tools/check_docs.py     # links, file and function names in these pages, the sensor list
```

Both run on every push. Neither needs anything installed besides Python.

## Generated docs

The [Sensor reference](Sensor-Reference.md) page is generated from `Pids.kt`. After changing PIDs or calculated values:

```
python3 tools/gen_sensor_reference.py
```

CI runs it with `--check` and fails if the committed page is out of date.

## Continuous integration

| Workflow | When | What |
|---|---|---|
| `build.yml` | Every push and pull request | Code and docs checks, unit tests, lint, release APK uploaded as an artifact |
| `release.yml` | `versionName` changes on `main` | Tests, builds and publishes a GitHub release. See [Releasing](Releasing.md) |
| `pages.yml` | Changes to `site/` or `docs/screenshots/` on `main` | Publishes the website to GitHub Pages |
| `wiki.yml` | Changes to `docs/wiki/` on `main` | Copies these pages to the GitHub wiki |
| `publish-apk.yml` | A push to the `apk-drop` branch | Publishes a signed build as a release. Its source is `tools/publish-apk.yml` |

## Updating the list of cars

The car picker reads `app/src/main/assets/vehicles.bin`, built from the EPA's `vehicles.csv`. To add newer model years, download the current file from [fueleconomy.gov](https://www.fueleconomy.gov/feg/download.shtml) and run:

```
python3 tools/build_vehicle_db.py path/to/vehicles.csv
```

The script's header describes the columns. `core/data/VehicleDb.kt` reads the file and holds the estimates for weight, drag and tank size.
