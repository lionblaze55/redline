# Developer guide

This part of the wiki is for changing Redline: fixing it, adding to it, or taking it over. It assumes you can program a little, in any language. It doesn't assume you know Android, Compose or OBD.

## Where to start

Read these in order. It takes about an hour, and after that you know how the whole app works.

1. This page: set up, and make a first change.
2. [Architecture](Architecture.md): the parts, what each file is for, and the few rules that hold everywhere.
3. [Code tour](Code-Tour.md): follow one reading from the car to a gauge, function by function.

Then use the rest when you need it:

| I want to... | Page |
|---|---|
| Add a sensor, setting, screen, alert, adapter type... | [Code recipes](Code-Recipes.md) |
| Find out why something doesn't work | [Debugging](Debugging.md) |
| Change what's stored on the phone, or a file format | [Saved data](Saved-Data.md) |
| Understand the adapter's commands and replies | [Protocol notes](Protocol-Notes.md) |
| Run the tests, or see every screen without a phone | [Building and testing](Building-and-Testing.md) |
| Publish a new version | [Releasing](Releasing.md) |
| Update libraries, support a new Android version, take over the project | [Maintenance](Maintenance.md) |

## Set up

1. Install [Android Studio](https://developer.android.com/studio). It brings the Android SDK and Java with it.
2. Get the code: `git clone https://github.com/lionblaze55/redline`
3. In Android Studio choose **Open** and pick the `redline` folder. The first sync downloads the libraries and takes a few minutes.
4. Turn on USB debugging on your phone, plug it in, and press **Run**. Without a phone, create an emulator under **Device Manager**.
5. In Redline tap **Connect** and pick **Simulator · CAN**. You now have a car that drives itself in a 45-second loop.

You don't need an adapter or a car for most work. The [simulator](Simulator.md) behaves like a real ELM327 adapter, and the tests use it too.

Everything also works from the command line; see [Building and testing](Building-and-Testing.md).

## Where do I change...

Paths are under `app/src/main/java/dev/redline/obd/`.

| To change | Look in |
|---|---|
| The name, unit, range or formula of a sensor | `core/obd/Pids.kt` |
| The text shown when a gauge is tapped | `core/obd/Glossary.kt` |
| How boost, fuel, power, range or the trip are worked out | `core/DriveComputer.kt` |
| Which gauges the Auto dashboard picks | `core/data/AutoDash.kt` |
| How a gauge looks | `ui/components/Gauges.kt` |
| Colours and fonts | `ui/theme/Theme.kt` |
| Which sensor is read next, and how often | `PollScheduler` in `core/PollPlan.kt` |
| When a drive starts and ends | `core/DriveRecording.kt` |
| What happens when the car or adapter stops answering | "a silent car" in `core/ObdManager.kt` |
| What is sent to the adapter when connecting | `initialize()` in `core/obd/ObdSession.kt` |
| How adapter replies are read | `core/obd/ResponseParser.kt` |
| How the app tells your cars apart | `CarLink.kt` |
| The meaning of a trouble code | `core/obd/Dtc.kt` |
| The CSV export | `exportCsv()` in `ui/screens/DriveViewer.kt` and `exportWide()` in `core/data/Sessions.kt` |
| Units | `UnitFormatter` in `core/data/Models.kt` |
| A default setting | `AppSettings` in `core/data/Models.kt` |
| The website | `site/index.html` and `tools/build_site.py` |

## Your first change

This adds a new value to the app: engine speed divided by road speed, which tells you which gear you're in. It touches every layer once, so it's a good way to see how they fit together. Undo it afterwards with `git checkout .` if you don't want to keep it.

**1. Say that the value exists.** In `core/obd/Pids.kt`, add it to `Calculated`, below `TORQUE_EST`:

```kotlin
    /** Engine speed divided by road speed. Constant within a gear, so it shows which gear is engaged. */
    val GEARING = Metric("calc.gearing", "Engine speed per road speed", "Gearing", Quantity.NONE, 0.0, 200.0, 0, setOf(0x0C, 0x0D), unitLabel = "rpm per km/h", category = "Calculated")
```

Then add `GEARING` to the `ALL` list further down. `setOf(0x0C, 0x0D)` lists the sensors it needs: engine speed and road speed. That's how the app knows to hide it on a car without them.

**2. Say which sensors to read for it.** In `core/PollPlan.kt`, add a line to the `when` in `PollPlan.of()`:

```kotlin
                    k == Calculated.GEARING.key -> { wanted += 0x0C; wanted += 0x0D }
```

**3. Work it out.** In `core/DriveComputer.kt`, add this to `calculate()`, just before `return out`:

```kotlin
        val rpm = v["01.0C"]; val speed = v["01.0D"]
        if (rpm != null && speed != null && speed > 5) out[Calculated.GEARING.key] = rpm / speed
```

Add `Calculated.GEARING.key` to `FROM_ENGINE` at the bottom of the same file, so the gauge goes blank when the engine stops answering.

**4. Explain it.** In `core/obd/Glossary.kt`, add a line to `TEXT`:

```kotlin
        "calc.gearing" to "How fast the engine turns for each km/h of road speed. It stays the same while you're in one gear and drops with every shift up.",
```

**5. Test it.** In `DriveComputerTest.kt`, which is under `app/src/test/`:

```kotlin
    @Test fun `gearing is engine speed over road speed`() {
        assertEquals(30.0, drive(1, "01.0C" to 3000.0, "01.0D" to 100.0)["calc.gearing"]!!, 1e-6)
        assertFalse("means nothing when stopped", "calc.gearing" in drive(1, "01.0C" to 800.0, "01.0D" to 0.0))
    }
```

**6. Run it.** `./gradlew :app:testDebugUnitTest`, then press **Run**, connect to the simulator, tap the pencil on the dashboard, **Add gauge**, and search for "gearing". Watch it step down as the simulated car shifts up.

**7. Update the generated list of sensors:** `python3 tools/gen_sensor_reference.py`.

That's all. Recording, graphs, alerts, export, units and the Live data list picked it up by themselves, because they all work from the list you added to in step 1.

## Words you'll meet

| Word | Meaning |
|---|---|
| PID | A numbered sensor every car understands. PID 0C is engine speed. Written as two hex digits. |
| ECU | One of the car's computers. The engine has one, the transmission often another. |
| Mode, service | What kind of question is asked. 01 is live data, 03 is trouble codes, 09 is the VIN. |
| CAN | The fast bus in cars from about 2008 on. Answers up to six PIDs per request. |
| K-line, J1850 | The slower buses in older cars. One PID per request, a few requests a second. |
| ELM327 | The chip in the adapter, or a copy of it. It takes text commands: `ATZ` resets it, `010C` asks for engine speed. |
| Header | The address a message is sent to. 7DF is every ECU, 7E0 the engine. |
| Value key | The app's name for a value, such as `01.0C` or `calc.boost`. Used everywhere, never changed. |
| Canonical units | The metric units everything is kept in inside the app. Converted only for display. |
| StateFlow | A value you can watch. When it changes, every screen using it redraws. |
| Composable | A function marked `@Composable` that draws part of the screen. |
| Coroutine, `suspend` | A function that can wait (for the adapter, say) without freezing the app. |

New to Kotlin or Compose? The official [Kotlin tour](https://kotlinlang.org/docs/kotlin-tour-welcome.html) and [Compose tutorial](https://developer.android.com/develop/ui/compose/tutorial) cover everything this app uses.
