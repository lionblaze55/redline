# Architecture

Redline is a single-module Android app written in Kotlin with Jetpack Compose. There's no dependency-injection framework, no database and no network backend; the code is meant to be read top to bottom.

This page is the map. To see the parts working together, take the [code tour](Code-Tour.md).

## Layers

```
┌──────────────────────────────────────────────────────────────┐
│ ui/            Compose screens, gauges, theme                │
├──────────────────────────────────────────────────────────────┤
│ RedlineApp     builds and wires everything (composition root)│
│ Store          settings, per-car dashboards, PIDs, profiles, │
│                alerts                                        │
│ ObdService     foreground service that keeps the link alive  │
│ PhoneSensors, AlertPlayer, AutoStartReceiver, LiveWidget,    │
│ Integrations, UpdateChecker: the Android-facing helpers      │
├──────────────────────────────────────────────────────────────┤
│ core/ObdManager   connection lifecycle, polling, live values │
│ core/PollPlan     which PIDs are wanted, and whose turn it is│
│ core/DriveComputer, DriveRecording, DriveReplay, AlertWatch  │
│ core/obd          ObdSession, ResponseParser, Pids, Glossary,│
│                   Dtc, Monitors, J1939, Expression           │
│ core/elm          ElmConnection: command/response framing    │
│ core/transport    Classic BT, BLE, Wi-Fi, simulator          │
│ core/data         models, units, sessions, Auto dashboard,   │
│                   car list, Torque CSV                       │
│ core/can          DBC parsing, CAN monitor helpers           │
│ core/perf         timers, dyno, speed-density, terrain/fuel  │
└──────────────────────────────────────────────────────────────┘
```

The rule that keeps this maintainable: **nothing in `core/` depends on Compose or the UI**, and apart from the three Android transports, `core/` is plain Kotlin. That's what lets the whole OBD stack run in ordinary JVM unit tests against the simulator.

## From adapter to gauge

1. A **Transport** moves bytes. Each kind of link (Bluetooth Classic SPP, BLE GATT, TCP, the simulator) is reduced to `connect()`, `write(bytes)` and a channel of incoming bytes.
2. **ElmConnection** sends an ASCII command plus CR and reads until the `>` prompt. It handles fragmented reads (BLE notifications are 20 bytes), stray NULs, echo, and timeouts (it interrupts the adapter with a CR and resyncs on the next prompt). A mutex makes each exchange atomic; `batch {}` holds it across several commands, for example to change the header, send a request and restore the header with nothing slipping in between.
3. **ObdSession** speaks OBD on top of that: initialisation, protocol detection, supported PID discovery, batched Mode 01 requests, trouble codes, Mode 02/05/06/09, the module scan, custom PIDs, J1939 and CAN monitoring.
4. **ResponseParser** turns raw adapter output into one `EcuMessage` per ECU, with headers, ISO-TP framing and checksums removed.
5. **Pids** decodes each PID's bytes into a value in canonical metric units.
6. **ObdManager** runs the poll loop. Screens call `subscribe(owner, keys)` with the value keys they display; `PollPlan` works out which sensors that needs, `PollScheduler` picks what each request asks for, and the manager decodes the replies and publishes `values: StateFlow<Map<String, Double>>`. On the way they go to `DriveComputer` for the calculated values, `DriveRecording` for the log and `AlertWatch` for alerts.
7. **Compose screens** collect `values` and convert to display units with `UnitFormatter` at the last moment.

## Where things live

Paths are relative to `app/src/main/java/dev/redline/obd/`. Each file starts with a comment saying what it is for, and every class and function has one too.

**The app itself**

| File | What's in it |
|---|---|
| `RedlineApp.kt` | Builds the long-lived objects and connects them. Start here. |
| `MainActivity.kt` | The one Android activity: hosts the screens, handles full screen and keeping the screen on. |
| `ObdService.kt` | The "Connected to ..." notification that stops Android from closing the app. No logic. |
| `Store.kt` | Everything saved between runs. See [Saved data](Saved-Data.md). |
| `CarLink.kt` | Which saved car a connection belongs to: recognising it by VIN or by its sensors, and asking when it can't tell. |
| `DashFile.kt` | The dashboard file format, for sharing and for storage. |
| `UpdateChecker.kt` | Asks GitHub for a newer release. |
| `PhoneSensors.kt` | GPS, barometer and accelerometer as live values. |
| `AlertPlayer.kt` | Alert tones and speech. |
| `AutoStartReceiver.kt` | Connects when the car's own Bluetooth does. |
| `LiveWidget.kt` | The home-screen widget. |
| `Integrations.kt` | The Tasker broadcast and HTTP upload. |
| `Links.kt` | Project links, and two small helpers. |

**`core/`: talking to the car, without any screens**

| File | What's in it |
|---|---|
| `core/ObdManager.kt` | One connection from start to finish: connecting and reconnecting, the poll loop, a car that goes silent, and the live values every screen reads. |
| `core/ConnState.kt` | The small types it publishes: connection state, log lines. |
| `core/PollPlan.kt` | `PollPlan`: which sensors are wanted right now. `PollScheduler`: what the next request asks for, with one rule for every car. |
| `core/DriveComputer.kt` | Calculated values (boost, fuel, power, range, grade) and the trip computer. |
| `core/DriveRecording.kt` | When a drive starts, pauses and ends. |
| `core/DriveReplay.kt` | Playing a drive back on the gauges. |
| `core/AlertWatch.kt` | Noticing that a value has crossed an alert's limit. |
| `core/transport/Transport.kt` | What every kind of link has to provide, and how an adapter is remembered. |
| `core/transport/ClassicBtTransport.kt`, `BleTransport.kt`, `WifiTransport.kt` | The three real links. |
| `core/transport/DemoTransport.kt` | The simulator: a software ELM327 with a car behind it. |
| `core/elm/ElmConnection.kt` | Sending one command and collecting its reply. |
| `core/obd/ObdSession.kt` | Talking OBD: connecting, polling, trouble codes, freeze frame, the module scan, J1939. |
| `core/obd/ResponseParser.kt` | Turning the adapter's text into messages, and the list of protocols. |
| `core/obd/Pids.kt` | Every standard sensor and calculated value: key, name, gauge label, unit, range, formula. |
| `core/obd/Glossary.kt` | The plain explanation shown when a gauge is tapped. |
| `core/obd/Dtc.kt` | Trouble codes and their meanings, and emissions readiness. |
| `core/obd/Monitors.kt` | On-board test results (Mode 05 and 06). |
| `core/obd/J1939.kt` | Heavy-duty trucks. |
| `core/obd/Expression.kt` | The equations in custom PIDs. |
| `core/data/Models.kt` | Settings, cars, dashboard pages, alerts, units, and which values a car can provide. |
| `core/data/AutoDash.kt` | The Auto dashboard's layout. |
| `core/data/VehicleDb.kt` | The year, make and model list. |
| `core/data/Sessions.kt` | Drive files: writing, reading, CSV export. Also the history behind live graphs. |
| `core/data/TorqueCsv.kt` | Importing and exporting custom PIDs. |
| `core/can/Dbc.kt` | DBC files and the CAN monitor. |
| `core/perf/Performance.kt` | Sprint, drag and brake timers, the road dyno, airflow formulas, speedometer error. |
| `core/perf/Terrain.kt` | Grade, climb, the barometer's speed correction, and the expected-fuel model. |
| `core/update/Updates.kt` | Comparing versions and reading GitHub's list of releases. |

**`ui/`: the screens**

| File | What's in it |
|---|---|
| `ui/RedlineRoot.kt` | The five tabs and the status bar at the top. |
| `ui/theme/Theme.kt` | Colours and type. |
| `ui/components/Common.kt` | The shared pieces: panels, rows, switches, the "are you sure?" dialog. Look here before writing one. |
| `ui/components/Gauges.kt` | The four gauge styles, and the line chart. |
| `ui/components/RouteMap.kt`, `AlertBanner.kt`, `Updates.kt` | The route map, the alert banner, the update popup and its settings. |
| `ui/screens/Dashboard.kt` | The Dashboard tab and its edit mode. |
| `ui/screens/DashCars.kt` | The bar above it: the car switcher, the ⋮ menu, "Which car is this?". |
| `ui/screens/TileEditor.kt` | Adding or changing one gauge. |
| `ui/screens/DashboardMode.kt` | Full-screen Dashboard mode and the HUD. |
| `ui/screens/ConnectSheet.kt` | Choosing an adapter. |
| `ui/screens/Live.kt` | The Live data tab. |
| `ui/screens/Diagnose.kt`, `DiagnoseExtras.kt` | The Diagnose tab; its module scan and test results. |
| `ui/screens/Sessions.kt` | The Logs tab: the list of drives. |
| `ui/screens/DriveViewer.kt`, `DriveTerrain.kt` | One drive: charts, map, summary, export; its climb and fuel use. |
| `ui/screens/More.kt` | The More menu. Each page under it has a file of its own: |
| `ui/screens/SettingsScreen.kt` | Settings |
| `ui/screens/Vehicles.kt`, `VehiclePicker.kt` | Cars, and choosing one by year, make and model |
| `ui/screens/AlertsScreen.kt` | Alerts |
| `ui/screens/PerformanceSuite.kt` | Performance |
| `ui/screens/CustomPidsScreen.kt` | Custom PIDs |
| `ui/screens/CanMonitor.kt` | CAN bus monitor |
| `ui/screens/ConsoleScreen.kt` | Adapter console |
| `ui/screens/IntegrationsScreen.kt` | Automation and sharing |
| `ui/screens/AboutScreen.kt` | About |

`tools/check_docs.py` fails the build if a file is missing from this list or no longer exists, so it can't go out of date.

## Value keys

Every value is identified by a string key used everywhere: dashboards, alerts, logs, broadcasts and uploads. `01.0C` is PID 0C (RPM), `calc.boost` is calculated, `trip.*` the trip computer, `gps.*` and `accel.*` phone sensors, `adapter.voltage`, `custom.<id>`, `can.<id>.<signal>`, `j1939.*`. Keys are a stable interface: saved dashboards and logs refer to them, so **never rename an existing key**. The [Sensor reference](Sensor-Reference.md) lists them all.

## Units

Values are stored and processed in canonical metric units: km/h, °C, kPa, L, g/s, L/100 km, kW, N·m. Conversion to the user's units happens only in `UnitFormatter`, at display time. This keeps logs, alerts and integrations independent of display settings.

## State and persistence

`Store` keeps settings, cars, dashboards, custom PIDs and alerts, and `SessionStore` keeps drives. [Saved data](Saved-Data.md) says where, in what form, and how to change it safely.

`ObdManager` is given functions (`settings: () -> AppSettings` and so on) and not values. It always sees the current ones without having to be told about changes, and tests can pass their own.

## Threads and coroutines

- `RedlineApp.scope` (a `SupervisorJob` on `Dispatchers.Default`) runs the connection loop, integrations and alert collection.
- Transports read on a dedicated thread (Classic and Wi-Fi) or GATT callbacks (BLE) and push into an unlimited `Channel`.
- UI state comes from `StateFlow`s collected in Compose. Alerts are a `SharedFlow` so each event is delivered once.
- `ObdService` holds no logic; it's a foreground service so Android doesn't kill the process while connected.

## Testing

- `ParserTest`: raw adapter output samples through the parser and decoders.
- `EndToEndTest` and `FeaturesTest`: `ObdSession` against `DemoTransport`, the software ELM327, with realistic delays off.
- `ObdManagerTest`: the whole manager against the simulator: what gets polled, trip totals, ignition off, stalls, when a drive ends, reconnecting.
- `LogicTest`: the pure pieces on their own: the poll plan and scheduler, speedometer error, the spike filter, live terrain.
- `DriveComputerTest`: the calculated values and the trip computer.
- `TerrainTest`: grade, climb, the barometer's speed correction and the fuel model.
- `CarLinkTest`: recognising a car by VIN or by its sensors, the "which car is this?" question, and a drive following a change of car.
- `DashboardsTest`: the Auto dashboard, per-car dashboards, the dashboard file format and the car list.
- `UpdatesTest`: the update check.
- `ScreenshotTest`: Robolectric renders of every screen, run on demand.

See [Building and testing](Building-and-Testing.md).

## Design decisions

- **No DI framework, no database.** The app has one connection and a few kinds of saved data. Constructor parameters and SharedPreferences are enough, and anyone can follow them.
- **The simulator is a real ELM327 emulation**, not a fake repository. Tests exercise the same code paths as real hardware, including timeouts, framing and protocol quirks.
- **Speed-ups are tested, not assumed.** Multi-PID requests, physical addressing and the response-count shortcut are each verified with a real request at connect time, because many clones accept commands they don't implement.
- **One polling rule for every car.** Each sensor has an interval, and whichever has waited longest compared with its interval is asked for next. Important and changing sensors have short intervals. A modern car that answers six sensors per request and a K-line car that manages three or four readings a second run the same code; there are no lists of slow sensors and no per-protocol cycles. When no drive is being recorded, only what's on screen is polled.
- **No bundled third-party PID lists or DBC files.** Users import their own, which keeps licensing simple.
