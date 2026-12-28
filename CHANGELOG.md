# Changelog

All notable changes to Redline. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [semantic versioning](https://semver.org/).

## Unreleased

## [0.5.10] - 2026-12-28

### Changed
- For developers: the biggest files are split up so each has one job, and every class and function says what it's for. The wiki now has a user guide and a developer guide, with new pages on getting started, how the code works, debugging, saved data and yearly upkeep.
- Crash reports from released versions show readable names and line numbers.

## [0.5.9] - 2026-12-27

### Changed
- One polling rule for every car, old or new. Engine speed, road speed and airflow are read most often, then the gauges on screen, then everything else that's being recorded, and a sensor whose value is moving goes ahead of one that isn't. This replaces the separate rules for slow sensors, off-screen sensors, custom sensors and older cars.
- Exported drive logs hold every reading, up to 20 rows a second. Before, they were cut down to four rows a second, which threw readings away on modern cars.
- A car that's still starting up when Redline connects is given up to 10 seconds to say which sensors it has, instead of Redline guessing.
- Battery voltage is read every 4 seconds everywhere, which leaves more room for the engine sensors.

### Fixed
- A car that stopped answering while driving was declared switched off, and the drive was cut in two. Now it only counts as switched off if it was standing still. Otherwise the drive goes on, GPS keeps the distance going, and the status says "Lost the car, retrying".
- When the car goes silent on the move, Redline resets the adapter, and if that isn't enough it disconnects and connects again by itself. Before, you had to do that by hand. The drive carries on in the same log. The reason the adapter gave is written to the adapter log.
- One damaged reply made every later request smaller, so all sensors updated at a slower rate for the rest of the drive. The request size is now measured once, at connect.
- Recording slowed down whenever no gauges were on screen, for example with Settings open.

## [0.5.8] - 2026-12-26

### Changed
- Older cars that answer one sensor per request (K-line and J1850) give only three or four readings a second, so the gauges no longer all wait for each other. Engine speed and airflow are read every cycle; the other sensors take turns, and the ones whose values are moving go first. The rev counter updates roughly twice as often as before.
- An exported drive log now says how many sensors the car reported and how long one reading took at connect.

### Fixed
- A car could connect with no engine sensors at all (empty dashboard, only phone sensors under Live data) when its sensor list arrived cut short. Redline now asks again, and if it still has no list, tries the common sensors one by one.

## [0.5.7] - 2026-12-26

### Changed
- A recorded drive now holds every sensor the car has, not only the ones that were on screen. The extra sensors share whatever room each polling cycle has to spare, and the ones that are changing (fuel trim, timing, oxygen sensors) are read more often than the ones that aren't (fuel level, distance counters), so the gauges you're watching barely slow down.
- Older cars (K-line and J1850, such as a 1998 Volvo) are read faster where the adapter allows it. Redline tells the adapter not to wait for further replies when only one computer is on the bus; if the adapter can't do that, it lets the adapter shorten its own wait instead. Each is tested at connect and only kept if the car still answers, and the time per reading is written to the adapter log.

## [0.5.6] - 2026-12-26

### Changed
- When the car is switched off but the adapter stays connected, the status at the top reads "Car is off" and the recording dot goes out straight away, so it's clear the drive has ended.

### Fixed
- Boost and estimated boost assumed sea-level air pressure on cars that don't report it, which reads low at altitude (about 0.5 psi at 300 m, 2.3 psi at 1,500 m). The phone's barometer or GPS altitude is used instead.
- Estimated boost lagged by several seconds on older cars that answer slowly, and could miss a short burst of boost entirely.

## [0.5.5] - 2026-12-26

### Added
- Redline now works out which of your cars is connected. A car it hasn't seen before gets a one-time "Which car is this?" question. After that, cars that report a VIN are recognised by it, and older cars that don't are recognised by which sensors they have.

### Changed
- The drive being recorded belongs to the car named at the top of the dashboard. Choosing a different car while connected moves the whole drive to it.
- The update check also runs when you come back to the app after more than 12 hours, not only on a fresh launch.

### Fixed
- Switching cars during a recording left the drive filed under the old car.
- Connecting to a car with the wrong one selected saved its sensor list under the wrong car.

## [0.5.4] - 2026-12-26

### Changed
- Housekeeping, with no change to how the app behaves: the two largest source files are split so each screen and helper has its own file, the polling plan, speedometer error and terrain logic are separate classes with their own tests, and unused code is gone.
- The wiki's Architecture page has a table of which file holds what, and the docs check now fails if a page names a source file that doesn't exist.

## [0.5.3] - 2026-12-23

### Changed
- A drive now ends when the car is switched off, even if the adapter stays connected. Recording pauses the moment the car stops answering; after 30 seconds of silence the drive is saved, ending at switch-off. Starting the car again begins a new drive. A shorter silence, such as a stall and restart, carries on in the same drive.
- After a lost connection Redline no longer gives up after 30 seconds. It keeps trying quietly (every 15 seconds, then once a minute) and reconnects when the adapter wakes up. Opening the app makes it try at once.
- While parked with the adapter still connected, Redline checks for the engine every few seconds instead of continuously.

## [0.5.2] - 2026-12-23

### Added
- Tap a gauge on the dashboard to see its full name and what it measures.
- Exported CSV files start with the car, VIN, start time, adapter and protocol, so a shared file says which car it came from.

### Changed
- Gauge labels are written out in words: "Intake air temp" and "Long fuel trim" rather than "IAT" and "LTFT B1", "O2 before cat" rather than "O2 B1S1". Labels can run to two lines.
- Speedometer error is averaged over moments at a steady speed above 30 km/h. It used to compare single readings, which showed errors of 20% or more while accelerating or braking.

### Fixed
- Gauges kept showing old readings while nothing was coming from the car, for example during a trouble-code scan or a stalled Bluetooth link. They now clear after 8 seconds and come back when the car answers.
- Speedometer error compared GPS with a speed reading that could be many seconds old, and showed figures like 330%.
- The phone's barometer reads higher at speed, which made braking look like a steep descent (a 20% downgrade in one log) and added false climb to every drive. The effect is now measured against GPS on each drive and removed.
- Estimated boost showed a burst of pressure when the throttle snapped open, even on engines without a turbo.
- Fuel flow and engine power showed small readings with the ignition on and the engine stopped.

## [0.5.1] - 2026-12-23

### Added
- Drives are tied to a car. Each drive in Logs shows its car, chips at the top filter the list to one car, and a drive (or several at once) can be moved to another car. Older drives are matched by VIN where possible.

### Changed
- On the dashboard, the pencil and ⋮ menu sit together at the top right. Customize is on the pencil and Reset to Auto is in the menu, each in one place only.

## [0.5.0] - 2026-12-23

### Added
- **A dashboard for each car.** Switch cars from the top of the Dashboard tab and the dashboard switches with it. If a car reports its VIN, Redline switches to it by itself when you connect.
- **Auto dashboard.** A new car's dashboard is laid out from the sensors that car reports, so every gauge shows something. Customize it to make it your own, or reset back to Auto.
- **Copy, share, save and import dashboards** from the ⋮ menu on the Dashboard tab.
- **Car picker.** Add a car by year, make, model and engine, and its engine size, fuel, tank, weight and drag are filled in from the EPA's fuel economy data (US cars and light trucks, 1984–2020). Tank, weight and drag are estimates you can correct under Edit details.
- **Estimated boost** for turbo cars that don't report manifold pressure, worked out from airflow.
- **Select and delete several drives** at once in Logs.

### Fixed
- After the engine was switched off, gauges kept showing the last readings and fuel kept being counted. Engine values now clear when the car stops answering.
- A sensor that was no longer being read kept its last value in the widget and the broadcast to other apps.
- CSV export carried a sensor's last value forward for the rest of the drive, so sensors that weren't being read looked frozen. They now show as gaps.
- GPS altitude was height above GPS's reference shape, not sea level, which is about 30 m off in the eastern US. Android 14 and later now show height above sea level.
- Barometer altitude showed an uncorrected reading for the first seconds and lined itself up with the first GPS fix, which is often the least accurate.

### Changed
- Existing layouts carry over as the dashboard of the car that was selected. Other cars start on Auto.

## [0.4.3] - 2026-12-23

### Fixed
- Fuel used on a drive was only counted properly while a fuel value was on screen, which also threw off expected vs actual fuel. Fuel is now read for the whole recording. Older drives with patchy fuel readings no longer show a comparison. If you set a fuel baseline before this version, set it again from a new drive.
- Trip distance and fuel kept adding up from the last reading after its sensor stopped being read, and came out short on slow K-line cars with a lot of sensors on screen.
- Resetting the trip during a drive made that drive's recorded distance and fuel wrong.
- Alerts now work for sensors that aren't on screen, and the home-screen widget's sensors are always read.
- A road grade gauge on its own stayed blank with recording off.
- The barometer lining up with GPS could count as up to 15 m of climb.
- **Check now** no longer opens the update popup on top of the settings page.
- **Undo remove** could put a gauge back on the wrong page. The dashboard edit buttons no longer run off narrow screens.

### Changed
- **Delete page** and **Reset layout** ask before doing it.

## [0.4.2] - 2026-12-18

### Added
- Update checks. When the app opens it asks GitHub whether there's a newer release, and if there is, a popup shows what's changed with a **Download** button. **Never show updates again** turns the popup off for good; you can still check from **Settings › Updates**, and turn the popup back on there.

### Changed
- Releases are signed with a permanent key, so from this version on, updates install over the previous version. Coming from 0.4.1 or earlier, uninstall the old version once first.
- Each release now comes with a SHA-256 checksum for the APK.
- Plainer headlines on the website.

## [0.4.1] - 2026-12-14

### Added
- Quicker dashboard editing: in edit mode each gauge has arrows to move it and an ✕ to remove it, with **Undo remove** at the bottom of the page.
- Pin and hide sensors in Live data. Long-press a sensor (or use the buttons in its expanded row) to pin it to a group at the top or hide it. Hidden sensors sit in a collapsed group at the bottom and aren't polled while the tab is open, so the rest update faster. Pins and hides are saved.

## [0.4.0] - 2026-12-13

### Added
- **Terrain and fuel** in the drive viewer: an elevation profile, total climb and descent, the steepest grades, and how much fuel the drive should have taken next to what the car burned. A physics model works out the expected figure from the profile's weight, drag and fuel type, and it can be calibrated to your car by marking an ordinary drive as the baseline. Also shows where the energy went: speeding up, air resistance, tyres, climbing and idling.
- Live **road grade** (`calc.grade`) and **trip climb/descent** (`trip.climb`, `trip.descent`) for gauges.
- Uses the phone's **barometer** for altitude where it has one (`baro.alt`). It's far steadier than GPS and needs no permission.
- Rolling resistance is now editable in the vehicle profile.

### Changed
- When an adapter doesn't answer ELM327 commands, the error now mentions that brand scan tools (XTOOL, Launch, Autel, ThinkCar) only work with their own app.
- The road dyno corrects for slope using the live road grade, so pulls no longer need a flat road. The result says which slope it corrected for.

## [0.3.0] - 2026-12-13

### Changed
- Renamed from Tinkerdash back to **Redline**. The app ID is now `dev.redline.obd`, so Android treats it as a new app: install Redline, then uninstall Tinkerdash. Settings, dashboards and logs from Tinkerdash don't carry over.
- The release download is now `redline.apk`, the Tasker broadcast action is `dev.redline.obd.LIVE_DATA`, and the signing environment variables start with `REDLINE_`.
- The project moved to github.com/lionblaze55/redline and the website to lionblaze55.github.io/redline. Old GitHub links redirect.

## [0.2.3] - 2026-12-12

### Fixed
- Live values could occasionally be lost or overwritten when phone sensors (GPS, G-meter) and the car updated at the same moment.
- A storage error while recording (for example a full phone) could look like a lost connection and cause reconnect loops. Recording now stops quietly instead.
- Two drives starting within the same second no longer overwrite each other's log.
- When auto-start connected in the background, Android refused the background service because of its GPS part, so the connection could be stopped. It now falls back to running without GPS for that drive.
- The connect screen asked for Bluetooth and notification permissions at the same time, and Android dropped the second request. It now asks once for Bluetooth, notifications and, with GPS logging on, location, so route maps work without visiting Settings first.
- Fuel economy thresholds entered in mpg or km/L (gauge colours and alerts) were stored wrongly, and "above" and "below" were reversed for alerts. Alerts can now also use DBC signals.

### Added
- Auto-start settings point out when battery optimisation will stop auto-start from working, with a button to change it.

### Known issues
- Still signed with a temporary key: uninstall the previous version before installing this one.

## [0.2.2] - 2026-12-11

### Added
- A trip reset button (the circular arrow) on dashboard pages that show trip figures, with a confirmation.
- The Tasker broadcast also sends every value under a variable-friendly name (`pid_01_0C`, `calc_boost`, `adapter_voltage`), since Tasker variable names can't contain dots.
- A wiki with a page for every feature, a sensor reference generated from the code, and developer guides (architecture, code recipes, protocol notes, releasing).
- Contributor tooling: issue and pull request templates, Dependabot, `.editorconfig`, a changelog, and a docs check in CI.
- In-depth code comments across the OBD core, the simulator and the screens.
- CI now checks wiki links, publishes an Android lint report, and syncs the wiki; release notes come from this changelog.

### Changed
- Custom PID equations are parsed once and cached instead of on every poll.
- Gauge lookups for built-in sensors are a map lookup instead of rebuilding the sensor list.
- Dependencies moved to a Gradle version catalog (`gradle/libs.versions.toml`); unused lifecycle libraries removed; Gradle build cache enabled.
- Website: rebuilt with a shared stylesheet instead of inline styles, explicit image sizes to avoid layout shift, smaller screenshots (about 40% less to download), one fewer web font, and the version and APK size filled in automatically at publish time. Screenshots now live only in `docs/screenshots/`.

### Fixed
- Bluetooth LE writes on Android 13+ compared the result with the wrong constant (harmless today because both are 0, but fragile).
- Removed a literal byte-order-mark character from the Torque CSV importer's source.

### Known issues
- Still signed with a temporary key: uninstall the previous version before installing this one.

## [0.2.1] - 2026-12-11

### Changed
- The gauge in the app icon and logo is now symmetrical.

### Known issues
- Release APKs so far are signed with a temporary key, so 0.2.1 doesn't install over 0.2.0; uninstall 0.2.0 first.

## [0.2.0] - 2026-12-11

First public release.

### Added
- Bluetooth Classic, Bluetooth LE and Wi-Fi adapters, with fallbacks for clone quirks.
- CAN, ISO 9141-2, KWP2000, J1850 and J1939 protocols, with automatic detection.
- Dashboards with dial, bar, digital and graph gauges, full-screen dashboard mode and HUD mirror.
- Live data for every supported PID, with history.
- Trouble codes (stored, pending, permanent), clearing, readiness, freeze frame and vehicle info.
- All-module scan over UDS and KWP2000, Mode 06 and Mode 05 test results, Mode 09 emissions details.
- Drive logs with GPS route maps, graphs, CSV export and replay.
- Performance timers: 0–60, quarter mile, braking, road dyno and G-meter.
- Vehicle profiles, alerts with tone and voice, custom PIDs with Torque-format CSV import and export.
- CAN bus monitor with DBC signal decoding.
- Auto-start with the car's Bluetooth, home-screen widget, Tasker broadcast and HTTP upload.
- A built-in simulator for a CAN car, a K-line car and a J1939 truck.

[0.3.0]: https://github.com/lionblaze55/redline/releases/tag/v0.3.0
[0.2.3]: https://github.com/lionblaze55/redline/releases/tag/v0.2.3
[0.2.2]: https://github.com/lionblaze55/redline/releases/tag/v0.2.2
[0.2.1]: https://github.com/lionblaze55/redline/releases/tag/v0.2.1
[0.2.0]: https://github.com/lionblaze55/redline/releases/tag/v0.2.0
