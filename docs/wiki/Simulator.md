# Simulator

Redline has a built-in simulated adapter, so you can try every screen without hardware, and so the code can be tested without a car. Open the connect sheet and pick one of the three options under **No adapter?**

It isn't a mock that returns canned values to the app. It's a software ELM327 that the app talks to exactly as it talks to a real adapter: it answers AT commands, honours the echo, spaces and headers settings, and produces byte-accurate CAN (ISO-TP) or K-line frames. Everything above it (initialisation, protocol detection, parsing, multi-PID batching, trouble codes) runs for real.

## Simulator · CAN

A modern turbo petrol car on 11-bit CAN at 500 kbaud.

- Drives a 45-second loop: 5 s at idle, 12 s of full-throttle acceleration to 115 km/h through five gears, 15 s cruising, 13 s coasting to a stop. RPM, throttle, boost, load and fuel flow follow along.
- Coolant warms up from 38 °C to 91 °C over the first minute or so.
- Two ECUs answer: the engine (7E8) and the transmission (7E9).
- Stored codes **P0420** and **P0171**, and a pending **P0300**. Clearing codes works, and resets the distance since codes were cleared.
- VIN `1RDLN00SIM0000001`.
- Modules for the [all-module scan](Advanced-Diagnostics.md#all-module-scan): ABS (C0035-11), body control (U0140), instrument cluster (B1502, KWP2000 only), plus engine and transmission.
- [Mode 06](Advanced-Diagnostics.md#self-test-results-mode-06) results with per-cylinder misfire counts, where cylinder 4 is clearly the bad one.
- A manufacturer PID for [custom PID](Custom-PIDs.md) practice: request `221940` on header `7E1` returns transmission fluid temperature, equation `A-40`.
- Broadcast CAN traffic for the [bus monitor](CAN-Bus-and-DBC.md): wheel speeds, steering angle, gear and brake, matching the demo DBC.

## Simulator · K-line

The same car on ISO 9141-2, like most late-1990s European cars. You'll see the slow `BUS INIT` (about 2.5 seconds) and slower updates, as on a real K-line car. Instead of Mode 06 it supports [Mode 05](Advanced-Diagnostics.md#o2-sensor-tests-mode-05) O2 sensor tests, and it has no permanent codes, as K-line cars don't.

## Simulator · J1939

A heavy-duty diesel truck broadcasting J1939 parameter groups: engine speed and torque, vehicle speed, temperatures, oil and boost pressure, fuel rate and level, battery voltage, and an active DM1 fault (SPN 3251, DPF differential pressure). See [Heavy-duty trucks](Heavy-Duty-J1939.md).

## For developers

The simulator is `core/transport/DemoTransport.kt`. The unit tests drive it with realistic timing turned off, so a full connect, poll and scan runs in milliseconds. If you add a feature that talks to the car, teach the simulator to answer it too; then it has a test, and everyone can try it. See [Code recipes](Code-Recipes.md).
