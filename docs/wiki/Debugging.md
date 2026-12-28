# Debugging

How to get from "it doesn't work" to the line that causes it.

## Start with the symptom

| Symptom | Where to look first |
|---|---|
| Won't connect | The adapter log (below). The last step reached is the function to look at in `ObdSession.initialize()`. |
| Connects, but no sensors | "Supported PIDs" in the adapter log, then `readSensorList()` |
| One sensor missing | Is its PID in "Supported PIDs"? If not, the car doesn't have it. If so, `Pids.kt` and `PollPlan.of()` |
| A sensor shows a wrong number | Turn on traffic logging, find the raw bytes, and work the formula in `Pids.kt` by hand |
| A calculated value is wrong | `DriveComputer`. Reproduce it in `DriveComputerTest` with the readings from the drive log |
| Slow updates | The time per reading, on the `# Protocol:` line of an exported drive. Then `PollScheduler` |
| "Car is off" or "Lost the car" when it shouldn't be | The log line starting "The car has stopped answering" gives the adapter's reason. Then `heard()` in `ObdManager` |
| Drive cut in two, or filed under the wrong car | `DriveRecording`, `CarLink` |
| Wrong unit or number of decimals | `UnitFormatter` in `Models.kt` |
| The app crashes | The crash report (below) |

## The adapter log

**More › Adapter console** shows what the app did, and **Share log** sends it anywhere. Turn on **Log all adapter traffic** first if you need to see every command and reply.

A good connection to a modern car looks like this:

```
Adapter: ELM327 v1.5 / OBDII to RS232 Interpreter      resetAdapter()
Protocol: ISO 15765-4 CAN (11 bit, 500 kbaud)          findProtocol()
ECUs: 7E8, 7E9 (primary 7E8)                           readSensorList()
Supported PIDs: 01 03 04 05 06 07 0B 0C 0D 0E ...      readSensorList()
Addressing engine ECU directly (7E0)                   addressEngineDirectly()
Response-count shortcut: on                            tryResponseCount()
Multi-PID requests: on (max 6)                         measureBatchSize()
```

If it stops partway, the next function in the list is where it went wrong.

With traffic on, `TX` lines were sent and `RX` lines received. `010C` asks for engine speed. In the reply `7E8 04 41 0C 0B B8`:

| Part | Meaning |
|---|---|
| `7E8` | who is answering: the engine |
| `04` | four bytes follow |
| `41` | an answer to mode 01 (always the mode plus 40) |
| `0C` | the PID |
| `0B B8` | the value: 0x0BB8 = 3000, ÷ 4 = 750 rpm |

What the adapter says when there is no answer:

| Reply | Meaning |
|---|---|
| `NO DATA` | The car didn't answer in time, or doesn't have it |
| `UNABLE TO CONNECT` | No protocol worked. Usually the ignition is off |
| `BUS INIT: ...ERROR` | An old car's bus didn't wake up |
| `CAN ERROR` | Trouble on the bus: wrong protocol, a bad plug, or an adapter that needs a reset |
| `BUFFER FULL` | More data than the adapter could pass on |
| `STOPPED` | A new command interrupted the last one |
| `?` | The adapter doesn't know the command. Common with cheap copies |

## Drive logs

An exported drive opens in any spreadsheet. The lines starting with `#` give the car, adapter, protocol, sensor count, time per reading and app version, so you know what you're looking at.

- **A column stays empty for a while:** the sensor hadn't been read yet.
- **A column stops changing while others go on:** either the value is steady or the sensor stopped answering. Compare it with one that should move along with it.
- **Everything the car sends stops, but GPS goes on:** the car went silent.

You can play a drive back with **Replay on dashboard**. That's the quickest way to see a display problem again without driving.

## Reproduce it without a car

The simulator can misbehave on request. In a test, `DemoTransport` has switches for the faults seen on real cars:

| Switch | What it does |
|---|---|
| `ignitionOn = false` | The car stops answering |
| `parked = true` | Road speed is zero |
| `confused = true` | The adapter answers `CAN ERROR` until it's reset |
| `damagedReplies = 1` | The next reply with several sensors arrives with only the first |
| `shortSensorLists = 1` | The next sensor list arrives cut short |

`ObdManagerTest` uses them all. For a new kind of fault, add a switch, write a test that fails, then fix the code.

**If the problem is a reply the app misreads,** copy the raw text from the shared log into a new test in `ParserTest`. You then have the exact bytes from the real car, for good.

## Crashes

With the phone plugged in:

```
adb logcat -b crash -d          # the last crashes
adb logcat | grep -i redline    # everything, live
```

Read the report from the top for what happened, then look for the first line with `dev.redline.obd`: that's the file and line in this project. Released builds keep names and line numbers, so their reports are just as readable. Check out the version it came from first (`git checkout v0.5.9`), as line numbers move.

## Stepping through

In Android Studio, click next to a line number to set a breakpoint and press **Debug**. Timeouts keep running while you're stopped, so the adapter connection will usually drop. For anything about the connection, debugging a unit test against the simulator works better: click the green arrow next to the test and choose Debug.
