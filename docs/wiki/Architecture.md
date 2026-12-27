# Architecture

Redline is a single-module Android app written in Kotlin with Jetpack Compose. There's no dependency-injection framework, no database and no network backend; the code is meant to be read top to bottom.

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
6. **ObdManager** runs the poll loop. Screens call `subscribe(owner, keys)` with the value keys they display; `PollPlan` works out which sensors that needs, `PollScheduler` picks what each request asks for, and the manager decodes the replies, derives calculated values, checks alert rules, writes to the drive log, and publishes `values: StateFlow<Map<String, Double>>`.
7. **Compose screens** collect `values` and convert to display units with `UnitFormatter` at the last moment.

## Where things live

Paths are relative to `app/src/main/java/dev/redline/obd/`. Each file starts with a comment saying what it is for.

| File | What's in it |
|---|---|
| `RedlineApp.kt` | Builds the store, the manager and the helpers, and connects them. Start here. |
| `Store.kt` | Everything saved between runs: settings, each car's dashboard, custom PIDs, vehicle profiles, alert rules, the DBC file. |
| `CarLink.kt` | Which saved car a connection belongs to: recognising it by VIN or by its sensors, asking when it can't tell, and keeping the drive filed under the selected car. |
| `DashFile.kt` | The shared dashboard file format (share, save, import). |
| `UpdateChecker.kt` | Asks GitHub for the latest release. |
| `PhoneSensors.kt` | GPS, barometer and accelerometer as live values. |
| `AlertPlayer.kt`, `AutoStartReceiver.kt`, `LiveWidget.kt`, `Integrations.kt` | Alert sounds, starting with the car's Bluetooth, the widget, the Tasker broadcast and HTTP upload. |
| `core/ObdManager.kt` | One connection from start to finish: connect and reconnect, the poll loop, calculated values and the trip computer, when a drive starts and ends, replay. |
| `core/PollPlan.kt` | `PollPlan`: which sensors are wanted right now. `PollScheduler`: what the next request asks for, with one rule for every car. Pure, so both are unit-tested directly. |
| `core/obd/Pids.kt` | Every standard PID and calculated value: key, name, gauge label, unit, range, formula. |
| `core/obd/Glossary.kt` | The plain-language explanation shown when a gauge is tapped. |
| `core/obd/ObdSession.kt`, `ResponseParser.kt` | Talking OBD to the car, and turning raw adapter output into messages. |
| `core/obd/Dtc.kt`, `Monitors.kt`, `J1939.kt`, `Expression.kt` | Trouble codes and readiness, on-board test results, heavy-duty trucks, custom PID formulas. |
| `core/data/Models.kt` | Settings, vehicle profile, dashboard page and tile, units, and which values a car can provide. |
| `core/data/AutoDash.kt`, `VehicleDb.kt` | The Auto dashboard layout, and the year/make/model car list. |
| `core/data/Sessions.kt` | Recording drives, reading them back, CSV export. |
| `core/perf/Performance.kt` | Sprint and drag timers, road dyno, speed-density airflow, speedometer error. |
| `core/perf/Terrain.kt` | Grade, climb, the barometer's speed correction, and the expected-fuel model. |
| `ui/RedlineRoot.kt` | The five tabs and the status bar at the top. |
| `ui/screens/Dashboard.kt`, `DashCars.kt` | Dashboard pages, edit mode, Dashboard mode; the car switcher and the ⋮ menu. |
| `ui/screens/Live.kt`, `Diagnose.kt`, `DiagnoseExtras.kt`, `Sessions.kt`, `DriveTerrain.kt` | The Live data, Diagnose and Logs tabs. |
| `ui/screens/More.kt` | The More menu, plus Settings, Custom PIDs, the adapter console and About. |
| `ui/screens/Vehicles.kt`, `VehiclePicker.kt`, `AlertsScreen.kt`, `IntegrationsScreen.kt`, `PerformanceSuite.kt`, `CanMonitor.kt` | The other pages under More, one file each. |
| `ui/components/` | Gauges and charts, shared rows and panels, the route map, the update dialog, the alert banner. |

`tools/check_docs.py` fails the build if a wiki page names a source file that doesn't exist, so this table can't quietly go out of date.

## Value keys

Every value is identified by a string key used everywhere: dashboards, alerts, logs, broadcasts and uploads. `01.0C` is PID 0C (RPM), `calc.boost` is calculated, `trip.*` the trip computer, `gps.*` and `accel.*` phone sensors, `adapter.voltage`, `custom.<id>`, `can.<id>.<signal>`, `j1939.*`. Keys are a stable interface: saved dashboards and logs refer to them, so **never rename an existing key**. The [Sensor reference](Sensor-Reference.md) lists them all.

## Units

Values are stored and processed in canonical metric units: km/h, °C, kPa, L, g/s, L/100 km, kW, N·m. Conversion to the user's units happens only in `UnitFormatter`, at display time. This keeps logs, alerts and integrations independent of display settings.

## State and persistence

- `Store` keeps settings, each car's dashboard pages, custom PIDs, vehicle profiles and alert rules in SharedPreferences, each exposed as a `StateFlow`. Every setter writes through immediately. Readers fall back to defaults for anything missing, so updates never break existing installs.
- `SessionStore` writes drive logs to `filesDir/sessions` as long-format CSV plus a properties file. See [Drive logs](Drive-Logs.md#how-logs-are-stored).
- The loaded DBC file is kept as `filesDir/current.dbc`.

`ObdManager` takes its dependencies as lambdas (`settings: () -> AppSettings` and so on). It always reads the current value without needing change notifications, and tests can pass fakes.

## Threads and coroutines

- `RedlineApp.scope` (a `SupervisorJob` on `Dispatchers.Default`) runs the connection loop, integrations and alert collection.
- Transports read on a dedicated thread (Classic and Wi-Fi) or GATT callbacks (BLE) and push into an unlimited `Channel`.
- UI state comes from `StateFlow`s collected in Compose. Alerts are a `SharedFlow` so each event is delivered once.
- `ObdService` holds no logic; it's a foreground service so Android doesn't kill the process while connected.

## Testing

- `ParserTest`: raw adapter output samples through the parser and decoders.
- `EndToEndTest` and `FeaturesTest`: `ObdSession` against `DemoTransport`, the software ELM327, with realistic delays off.
- `ObdManagerTest`: the whole manager against the simulator: what gets polled, trip totals, ignition off, stalls, when a drive ends, reconnecting.
- `LogicTest`: the pure pieces on their own: the poll plan, speedometer error, the spike filter, live terrain.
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
