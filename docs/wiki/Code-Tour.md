# Code tour

This page follows the app through a drive, naming the function at every step. Keep the code open next to it. Paths are under `app/src/main/java/dev/redline/obd/`.

## Starting up

1. Android creates `RedlineApp`. Its `onCreate()` builds the few long-lived objects and connects them: `Store` (everything saved), `ObdManager` (the connection), `CarLink` (which car is this?), `PhoneSensors`, `AlertPlayer` and `UpdateChecker`.
2. `MainActivity` opens and shows `RedlineRoot()` in `ui/RedlineRoot.kt`: the status bar at the top and the five tabs.
3. Every screen is given `app`, and reads what it needs from it: `app.obd.values`, `app.store.settings` and so on. Each is a `StateFlow`; a screen calls Compose's `collectAsState` on it and is redrawn when it changes.

There is nothing else holding the app together. If you wonder where an object comes from, the answer is `RedlineApp`.

## Connecting

1. The user picks an adapter in `ConnectSheet()`, which calls `ObdManager.connect()` with a `ConnectTarget`.
2. `connect()` starts a loop that calls `runConnection()`. If that fails after having worked once, the loop waits a moment and tries again. If it never worked, the error is shown instead.
3. `runConnection()` asks `RedlineApp` for a `Transport` (Bluetooth, BLE, Wi-Fi or the simulator), opens it, and puts an `ElmConnection` on top, which knows how to send a command and wait for the reply.
4. `ObdSession.initialize()` does the talking. Its steps are functions of their own, in order: `resetAdapter()`, `applySettings()`, `findProtocol()`, `readSensorList()`, `addressEngineDirectly()`, `tryResponseCount()` or `speedUpOldCar()`, and `measureBatchSize()`. The last few are speed-ups, and each is tried on the real car before it's trusted.
5. Back in `runConnection()`, `DriveRecording.connected()` starts a drive, the VIN is read, and `CarLink.onCarIdentified()` selects the right car or asks which one it is.
6. `pollLoop()` starts, and runs until the connection ends.

## One reading, from the car to a gauge

Say the dashboard shows engine speed.

1. `DashboardScreen()` calls `ObdManager.subscribe()` with the keys of the gauges on the page: `"dash"` wants `01.0C`. When the page changes or closes, it unsubscribes.
2. Each turn of `pollLoop()` calls `askCar()`. It collects all the subscribed keys and hands them to `PollPlan.of()`, which turns them into sensors the car has. `calc.boost`, for example, becomes manifold pressure and outside pressure. While a drive is recorded, everything else the car has is added.
3. `PollScheduler.next()` picks what to ask for now. Every sensor has an interval, and the one that has waited longest compared with its interval goes first. A modern car gets six at once, an old one gets one.
4. `ObdSession.queryPids()` sends `010C` and gets text back, such as `7E8 04 41 0C 0B B8`.
5. `ResponseParser.parse()` strips the addresses and joins split messages, and `decodePidReplies()` finds the bytes that belong to each sensor: `0B B8` for 0C.
6. `Pids` holds the formula: (0x0B × 256 + 0xB8) ÷ 4 = 750 rpm.
7. `publish()` puts `01.0C = 750` in `values`, adds it to the history the graphs draw from, writes it to the drive log, and lets `AlertWatch.check()` see it.
8. `calculate()` has `DriveComputer.calculate()` work out boost, fuel, the trip and the rest from all current values, and publishes those too.
9. `values` has changed, so `DashboardScreen()` is redrawn. `GaugeModel.build()` converts the number to the user's units with `UnitFormatter`, decides whether it's in the warning range, and `GaugeTile()` draws it.

Then the loop goes straight on to the next request.

## When the car stops answering

Three requests in a row without an answer, and `heard()` in `ObdManager` decides what it means:

- **The car was standing still.** It was switched off. The gauges are cleared and recording pauses. After 30 seconds `DriveRecording.endIfOver()` saves the drive.
- **The car was moving.** The signal was lost. The drive stays open, and `tryToRecover()` resets the adapter. If that doesn't help it throws an error, which ends `pollLoop()`, so that `connect()` makes the whole connection again.

One sensor is still asked for every so often, so the app notices when the car is back.

`staleWatch()` runs next to the loop and clears the gauges if nothing at all has come in for 8 seconds, whatever the reason. A frozen number that looks live is worse than none.

## Recording and looking back

1. `DriveRecording.write()` passes each reading to a `Recorder` in `core/data/Sessions.kt`, which adds a line to the drive's file.
2. The Logs tab, `SessionsScreen()`, lists what `SessionStore.list()` finds. Opening a drive shows `SessionViewer()` in `ui/screens/DriveViewer.kt`, which reads the whole file with `SessionStore.load()`.
3. **Replay** gives the drive to `ObdManager.startReplay()`. `DriveReplay` feeds the readings into the same `publish()` that live ones go through, so every gauge works without knowing the difference.
4. **Climb and fuel use** come from `DriveAnalysis` in `core/perf/Terrain.kt`, worked out from the recorded file each time it's opened.

## Trouble codes and other one-off questions

`DiagnoseScreen()` calls functions such as `ObdManager.readDtcs()`, which pass straight on to `ObdSession`. The poll loop doesn't have to stop for them: `ElmConnection` lets one command through at a time, and a group that has to stay together (change the address, ask, change it back) goes in `batch {}`, where nothing else can get in between.

## Following it yourself

Run the app on the simulator, open **More › Adapter console** and turn on **Log all adapter traffic**. Go back to the dashboard for a few seconds, then return to the console. You'll see every step above from 4 on, as it was sent and received. To stop at any step, set a breakpoint there in Android Studio and press **Debug** instead of Run.
