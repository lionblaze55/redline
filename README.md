# Redline

[![Build](https://github.com/lionblaze55/redline/actions/workflows/build.yml/badge.svg)](https://github.com/lionblaze55/redline/actions/workflows/build.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Support on Ko-fi](https://img.shields.io/badge/Support%20on-Ko--fi-FF5E5B?logo=ko-fi&logoColor=white)](https://ko-fi.com/lionblaze55)

Redline is an OBD-II app for Android. Plug a cheap adapter into your car and you get live gauges, trouble codes, drive logs and performance timers, without the cluttered screens most OBD apps have. It's written in Kotlin with Jetpack Compose and is compatible with most Bluetooth and Wi-Fi OBD-II adapters, including budget ELM327 clones.

<p>
  <img src="docs/screenshots/01-dashboard.webp" width="200" alt="Dashboard">
  <img src="docs/screenshots/03-live.webp" width="200" alt="Live data">
  <img src="docs/screenshots/04-diagnose.webp" width="200" alt="Diagnostics">
  <img src="docs/screenshots/16-session.webp" width="200" alt="Drive log">
</p>
<p>
  <img src="docs/screenshots/20-drive-mode-landscape-kline.webp" width="812" alt="Dashboard mode in landscape">
</p>
<p>
  <img src="docs/screenshots/05-modules-and-tests.webp" width="200" alt="All-module scan">
  <img src="docs/screenshots/10-can-monitor.webp" width="200" alt="CAN bus monitor">
  <img src="docs/screenshots/19-performance-quarter.webp" width="200" alt="Quarter mile timer">
  <img src="docs/screenshots/17-terrain.webp" width="200" alt="Climb and expected fuel per drive">
</p>

**[Website](https://lionblaze55.github.io/redline/) · [Docs](https://github.com/lionblaze55/redline/wiki) · [⬇ Download the latest APK](https://github.com/lionblaze55/redline/releases/latest/download/redline.apk)** · [All releases](https://github.com/lionblaze55/redline/releases) · [Support on Ko-fi](https://ko-fi.com/lionblaze55)

You'll need Android 7.0 or newer. Don't have an adapter yet? The app has a built-in simulator, so you can try everything first.

## What it does

### Connecting
- Works with OBDLink and other STN adapters, Vgate, vLinker, Veepeak, Konnwei, and the no-name "v1.5" and "v2.1" clones, over Bluetooth Classic, Bluetooth LE or Wi-Fi.
- Speaks every OBD-II protocol: CAN (11 and 29-bit, 500k and 250k), ISO 9141-2, KWP2000 and J1850 PWM/VPW. It also picks up J1939 heavy-duty trucks on its own.
- On CAN cars it asks for up to six values at once, so the gauges update quickly. If your car or adapter can't handle that, it backs off.
- If the connection drops (cranking the engine does this to a lot of adapters), it reconnects by itself.

### Watching
- Dashboards you build yourself from dials, bars, numbers and graphs, with warning and alarm colours.
- Dashboard mode: full screen on a black background, swipe between pages, mirror it for a windshield HUD, and the screen stays on.
- Every sensor the car reports, each with a graph of the last 60 seconds.
- Calculated values like boost, fuel economy, fuel flow, AFR, power, torque and range. Cars without a MAF sensor get an airflow estimate from manifold pressure.
- Phone sensors too: GPS speed, altitude from GPS or the barometer, live road grade, how far off your speedometer is, and a G-meter.
- Alerts that beep and talk to you ("Coolant temperature high, 232 degrees") when something goes past a limit you set.

### Diagnosing
- Stored, pending and permanent codes, freeze frame, readiness monitors, VIN and ECU info.
- A scan of the other modules (ABS, airbag, body, transmission, cluster) over UDS or KWP2000 on CAN cars. You can clear codes one module at a time.
- Mode 06 test results with their pass limits, including misfire counts for each cylinder, and Mode 05 O2 sensor tests on older cars.
- Calibration checksums and how often each emissions monitor has run.
- J1939 fault codes, described in plain English.

### Recording
- Each drive shows its climbs and grades and how much fuel it should have taken, so you can tell a hilly route from a car that's using too much.
- Each car has its own dashboard. It starts as an Auto layout built from the sensors that car reports, and you can customize, copy and share it.
- Add a car by year, make and model and its details are filled in for you (US cars, 1984–2020).
- Pin the sensors you watch to the top of Live data and hide the ones you never read.
- Every drive gets logged with its GPS route. Scrub through the graphs, see the route coloured by any sensor, play it back on the dashboard, or export it as CSV.
- Performance timers: 0–60 and 0–100, quarter mile with the usual splits and trap speeds, 60–0 braking, a road dyno for power and torque curves, and a G-meter.

### Going further
- Custom PIDs with your own headers and Torque-style equations like `(A*256+B)/4`. You can import and export Torque-format CSV files.
- A CAN bus monitor. Load a DBC file (opendbc from comma.ai is a good place to start) and put things like wheel speeds or steering angle on a dashboard.
- Profiles for each car, with engine size, fuel type, tank size and weight.
- Automation: start when your car's Bluetooth connects and save the log when it disconnects. There's also a home-screen widget, a broadcast for Tasker (`dev.redline.obd.LIVE_DATA`), and JSON upload to your own server.
- An adapter console and a traffic log you can share when something isn't working.
- The simulator covers a CAN car, a K-line car and a J1939 truck, plus a CAN broadcast bus, so every screen works without hardware.

Redline doesn't ship anyone else's PID lists or DBC files. You bring the ones you want.

## Documentation

The [wiki](https://github.com/lionblaze55/redline/wiki) explains every feature in detail: [getting started](docs/wiki/Getting-Started.md), [choosing an adapter](docs/wiki/Choosing-an-Adapter.md), [diagnostics](docs/wiki/Diagnostics.md), [custom PIDs](docs/wiki/Custom-PIDs.md), [automation](docs/wiki/Automation-and-Integrations.md), [troubleshooting](docs/wiki/Troubleshooting.md) and more. Its source is in [`docs/wiki/`](docs/wiki/), so it's updated through normal pull requests.

## Building it

You'll need JDK 17 or newer and Android SDK 36. Open the project in Android Studio, or build from the command line:

```
git clone https://github.com/lionblaze55/redline
cd redline
```

```
./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest    # parser, equation and end-to-end tests against the simulator
./gradlew :app:testDebugUnitTest -Pscreens=true --tests '*ScreenshotTest*'   # renders screens to app/build/screens
```

Before sending a pull request, also run `python3 tools/check_docs.py` (wiki links and the generated sensor reference). [CONTRIBUTING.md](CONTRIBUTING.md) has the ground rules, and the wiki's [architecture](docs/wiki/Architecture.md) and [code recipes](docs/wiki/Code-Recipes.md) pages explain how to make common changes.

Releases are built by GitHub Actions when `versionName` in `app/build.gradle.kts` changes on `main`; see [Releasing](docs/wiki/Releasing.md). Changes are listed in [CHANGELOG.md](CHANGELOG.md).

## How the code is laid out

```
core/transport   ClassicBt (SPP + insecure + channel-1 fallbacks), Ble (known UART layouts + auto-detect), Wifi, Demo
core/elm         ElmConnection: prompt framing, fragmentation, echo stripping, timeout resync
core/obd         Monitors (Mode 05/06/09), J1939 decoding, ResponseParser (headers, ISO-TP, legacy), ObdSession (init/negotiation, polling, DTCs, VIN, freeze frame,
                 custom PIDs), Pids (SAE J1979 table), Dtc (+ descriptions, readiness), Expression (Torque equations)
core/data        Units/formatting, settings, vehicle profiles, car list, Auto dashboard, alerts, session recording, CSV export, Torque CSV import
core/can         DBC parser/decoder and CAN monitor helpers
core/perf        Drag/sprint/brake timers, road dyno, speed-density airflow, terrain and fuel model
core/ObdManager  connection lifecycle, poll planning by subscription, derived values, trip computer
ui/              Compose screens and Canvas gauges
```

Nothing in `core/` depends on Compose, and apart from the Android transports it's plain Kotlin, so it all runs in ordinary JVM tests.

## Adapter tips

- Pair Classic Bluetooth adapters in Android settings first. The PIN is usually `1234` or `0000`. BLE adapters don't need pairing.
- If the adapter connects but the car doesn't answer, turn the ignition on or start the engine.
- Cheap clone timing out? Turn on **Settings › Slow adapter mode** and set adaptive timing to *Off*.
- K-line cars (a lot of European cars from the late '90s and early 2000s) take 3–5 seconds to wake up on the first request. That's normal.

## Support

Redline is free and will stay that way. If it saved you a trip to the shop, you can buy me a coffee:

[![Support me on Ko-fi](https://img.shields.io/badge/Buy%20me%20a%20coffee-Ko--fi-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white)](https://ko-fi.com/lionblaze55)

## License

GPL-3.0-or-later, see [LICENSE](LICENSE). The list of cars in the picker comes from the US EPA's fuel economy data ([fueleconomy.gov](https://www.fueleconomy.gov/feg/download.shtml)), which is in the public domain. Issues and pull requests are welcome. If you're reporting a connection problem, please attach the log from More › Adapter console › Share.
