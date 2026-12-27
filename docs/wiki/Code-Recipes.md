# Code recipes

Step-by-step guides for the most common changes. Paths are relative to `app/src/main/java/dev/redline/obd/`.

## Add a standard PID

1. In `core/obd/Pids.kt`, add the PID's data length to `LENGTHS` if it isn't there. Without it, multi-PID replies can't be split and the PID is always requested on its own.
2. Add a `PidDef` to `Pids.ALL` with the formula from SAE J1979. The `decode` lambda gets only the data bytes, in canonical units:
   ```kotlin
   add(PidDef(0x5C, "Engine oil temperature", "Oil temp", Quantity.TEMPERATURE, 40.0, 150.0, 0,
       category = "Temperatures") { a(it) - 40 })
   ```
   There is no need to say how often to read it: `PollScheduler` reads values that change more often than ones that don't.
3. If the simulator should support it, add it to `SUPPORTED` and `pidData()` in `core/transport/DemoTransport.kt`.
4. Add a test in `ParserTest` if the formula is anything more than a scale and offset.
5. Regenerate the docs: `python3 tools/gen_sensor_reference.py`.

## Add a calculated value

1. Add a `Metric` to `Calculated` in `Pids.kt` with a new key (`calc.something`) and add it to `Calculated.ALL`.
2. In `PollPlan.of()` (`core/PollPlan.kt`), add the PIDs it needs when the key is subscribed.
3. In `ObdManager.derive()`, compute it from the current values and put it in `out`.
4. In `MetricCatalog.available()` (`core/data/Models.kt`), say which supported PIDs it needs, so it's hidden on cars that can't provide it.
5. Give it a gauge label (the `short` name: plain words, not an abbreviation) and an entry in `core/obd/Glossary.kt`.
6. Document the formula in the wiki's [Calculated values](Calculated-Values.md) page and regenerate the sensor reference.

## Change a gauge label or its explanation

The label on a tile is the `short` name in `core/obd/Pids.kt`. Use words a driver would recognise ("Intake air temp", not "IAT") and keep it under about 22 characters so it fits on two lines. The text shown when a gauge is tapped is in `core/obd/Glossary.kt`: a sentence or two on what the value measures and, where it holds for most cars, what a normal reading looks like.

## Change what the Auto dashboard shows

Edit the three lists at the top of `core/data/AutoDash.kt`. Each is in priority order, and a page takes the first few its car supports. `DashboardsTest` checks the result for a typical car.

## Add a setting

1. Add the field with a default to `AppSettings` in `core/data/Models.kt`.
2. In `Store.update()`, write it with a new preference key; in `Store.loadSettings()`, read it with the `AppSettings` default as the fallback. Never reuse an old key for a different meaning.
3. Add a row to the right section of `SettingsContent` in `ui/screens/More.kt`, using `ToggleRow`, `ChoiceRow` or `Segmented` from `ui/components/Common.kt`.
4. Read it where it's needed through `app.store.settings.value` (or `settings()` inside `ObdManager`).
5. Add it to the wiki's [Settings reference](Settings-Reference.md).

## Add a vehicle profile field

As for a setting, but in `VehicleProfile` (`Models.kt`), `Store.setProfiles()`/`loadProfiles()` (use `optDouble` with the default), and `ProfileDialog` in `ui/screens/Vehicles.kt`.

## Teach the simulator a new request

`DemoTransport.obd()` routes requests by service. Add a case for the service, or extend `pidData()`, `mode09()`, `module()` and friends. Build replies with `format(ecu, payload)`, which applies the current header, space and ISO-TP framing settings, so the reply looks exactly like a real adapter's. Then write a test in `FeaturesTest` that drives it through `ObdSession`.

## Add an OBD feature that talks to the car

1. Add a `suspend fun` to `ObdSession`. Use `tryCmd()` for requests where no answer just means "unsupported", and `elm.batch {}` when you need to change the header or other adapter state and restore it afterwards, so polling can't interleave.
2. Restore anything you change in a `finally` block. The adapter's state is shared with the poll loop.
3. Expose it through `ObdManager` (see the "on-demand operations" section) so screens can call it.
4. Teach the simulator to answer it, and test it.

## Add a transport

1. Implement `core/transport/Transport`: `connect()` throws `TransportException` with a user-facing message; incoming bytes go into the `incoming` channel; close the channel when the link dies so the poll loop notices.
2. Add a `ConnectTarget` subclass with `encode()` and a case in `ConnectTarget.decode()` so auto-connect can remember it.
3. Build it in `RedlineApp.createTransport()`.
4. Add it to the connect sheet (`ui/screens/ConnectSheet.kt`).

## Add a screen under More

1. Add an entry to the `Sub` enum in `ui/screens/More.kt` and a `NavRow` in the menu.
2. Write the content as a `@Composable fun XxxContent(app: RedlineApp)` (in `More.kt` for a small settings-style screen, otherwise in a file of its own next to it, like `ui/screens/AlertsScreen.kt`).
3. If it shows live values, `subscribe` in a `DisposableEffect` and `unsubscribe` in `onDispose`. Forgetting to unsubscribe keeps those PIDs polled forever and slows everything down.
4. Reuse `Panel`, `SectionLabel`, `ToggleRow`, `NavRow` and `EmptyState` from `ui/components/Common.kt` so it matches the rest of the app.

## Add a trouble code description

Add it to `DESCRIPTIONS` in `core/obd/Dtc.kt`. Keep to generic codes (P0xxx, P2xxx, U0xxx) whose meaning is the same on every make, and write the description in plain language.

## Add a J1939 parameter

In `core/obd/J1939.kt`, decode it in `decode()` under its PGN, mapping it to an existing key where one fits so dashboards work unchanged. Add its PID to `PSEUDO_PIDS` if it maps to a standard PID. For a new fault code meaning, add the SPN to `SPN`.

## Before you open a pull request

- `./gradlew :app:testDebugUnitTest` passes.
- New behaviour that talks to the car has a simulator-backed test.
- User-facing text is plain, specific and short. Errors say what to check.
- The relevant wiki page is updated (it lives in `docs/wiki/`).
