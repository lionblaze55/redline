# Connecting

Tap the status pill in the top right of any screen to open the connect sheet.

## The connect sheet

From top to bottom:

- **Status**: what's happening now. While connecting it shows the current step; when connected, the adapter chip, the protocol and whether batched requests are in use; after a failure, what went wrong and a **Try again** button.
- **Paired adapters**: Bluetooth Classic devices paired with your phone. Devices whose names look like OBD adapters (OBD, ELM, Vgate, vLinker, Veepeak, OBDLink...) are listed first.
- **Bluetooth LE**: adapters found by a live scan. No pairing needed.
- **Wi-Fi**: host and port for Wi-Fi adapters, filled in with the usual `192.168.0.10` and `35000`.
- **No adapter?**: three simulators. See [Simulator](Simulator.md).

Tap an adapter to connect. The choice is remembered for auto-connect and auto-start.

## What happens during a connection

The status shows each step as it goes:

1. **Opening link**: the Bluetooth or Wi-Fi connection itself.
2. **Resetting adapter**: `ATZ`, then echo, line feeds and spaces off, headers on, adaptive timing set, then any [extra init commands](Settings-Reference.md#connection) you've added. Battery voltage is read here, so it shows even if the car doesn't answer.
3. **Connecting to the car**: the adapter looks for the car's protocol. On K-line cars this includes the slow 5-baud wake-up, which takes a few seconds.
4. **Trying ...**: if automatic detection fails, each protocol is tried in turn: CAN 11/500, CAN 29/500, ISO 9141-2, KWP fast, KWP slow, J1850 VPW, J1850 PWM, CAN 11/250, CAN 29/250.
5. **Listening for J1939**: if nothing answered, Redline listens for heavy-duty truck traffic.
6. **Reading supported sensors**: the car reports which PIDs it supports.

On CAN cars, a few speed-ups are then tested with real requests: talking to the engine ECU directly, asking for several PIDs per request, and the response-count shortcut. Older K-line and J1850 cars get the response-count shortcut too, when only one computer answers. Each is only switched on if the car's answer decodes correctly, so a clone that accepts a command but returns garbage doesn't break anything.

Typical connection times are 2–5 seconds on CAN cars and 10–20 seconds on K-line cars.

## While connected

- The status pill is green and shows the adapter name and battery voltage.
- A **Connected to ...** notification appears. It keeps the connection and logging going with the screen off or when you switch to another app. Tap it to come back to Redline.
- If **Keep screen on while connected** is on (it is by default), the screen stays awake.
- Only the values on screen are requested from the car, so a dashboard page with six gauges updates much faster than the Live data list with fifty.

## Losing the connection

Starting the engine briefly drops the voltage, which reboots most adapters. If a connection that was working drops and **Reconnect automatically** is on, Redline tries again six times, waiting a little longer each time (1.5 s, 3 s, 4.5 s...). The status shows *Connection lost · retrying*. Trip figures survive a reconnect.

If the adapter still isn't there, it has probably gone to sleep or lost power because the car is parked. Redline then stops GPS and its notification and keeps trying quietly: every 15 seconds for the first five minutes, then once a minute. The status shows *Waiting for the adapter*, and it connects by itself when the adapter wakes up. Opening the app makes it try straight away. **Cancel** on the connect sheet stops it. Android may stop a background app after a while, so for a car you get into hours later, **Connect on launch** or [starting with the car's Bluetooth](Automation-and-Integrations.md) are the dependable ways.

A connection that never worked isn't retried, because that usually means the wrong adapter or the ignition is off.

## Disconnecting

Open the connect sheet and tap **Disconnect**. The current drive log is saved. Drives shorter than 15 seconds aren't kept.

## Connecting automatically

- **Connect on launch** (More › Settings): connects to the last adapter when you open the app.
- **Auto-start** (More › Automation & sharing): connects when your car's Bluetooth stereo or hands-free connects to your phone, even if the app is closed, and disconnects when it goes away. See [Automation and integrations](Automation-and-Integrations.md#auto-start).

## If it won't connect

The failure message usually says what to check. The common ones:

| Message | What to do |
|---|---|
| Couldn't open a Bluetooth connection to ... | Check the adapter is plugged in and paired, and the ignition is on. Unplug the adapter for 10 seconds to reset it. |
| The adapter isn't answering | The adapter is asleep or stuck: unplug it for 10 seconds. Or it's a brand scan tool that doesn't speak ELM327 (see [Choosing an adapter](Choosing-an-Adapter.md#scan-tools-that-wont-work)). |
| The adapter works but the car didn't answer | Turn the ignition on, or start the engine. Check the adapter is pushed fully into the port. |
| Couldn't reach 192.168.0.10:35000 | Join the adapter's Wi-Fi network first. Turn off mobile data if Android keeps leaving the network. |
| Bluetooth is off | Turn Bluetooth on. |

More in [Troubleshooting](Troubleshooting.md).
