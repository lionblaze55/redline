# CAN bus and DBC files

Modern cars broadcast far more on their CAN bus than OBD-II exposes: individual wheel speeds, steering angle, brake pedal, gear, door status. These messages aren't requested; the car's modules send them continuously to each other. **More › CAN bus monitor** lets you watch that traffic and, with a DBC file, turn it into gauges.

This needs a CAN car (most cars from 2008 on) and a CAN-connected OBD port. Some cars put a gateway between the OBD port and the internal buses, in which case you'll see little or no broadcast traffic.

## The bus monitor

Tap **Monitor the bus**. Normal polling pauses and the adapter switches to monitor mode (`ATMA`), passing every frame it sees. The list shows one row per CAN identifier:

- the ID in hex,
- the latest data bytes, with bytes that just changed highlighted,
- how often the message arrives, in Hz,
- if a DBC is loaded, the message name and each signal's decoded value, with an **Add** button to put that signal on your first dashboard page.

Tap **Stop monitoring** to go back to normal polling.

A tip for finding signals: watch the highlighted bytes while you do one thing at a time (turn the wheel, press the brake, open a door).

### Adapter speed matters here

A busy CAN bus carries several thousand frames a second. Cheap ELM327 clones can't keep up: their buffer fills, they print `BUFFER FULL`, and frames are lost. Redline restarts monitoring when that happens, but you'll miss data. OBDLink and other STN-based adapters handle full bus traffic much better.

## DBC files

A DBC file describes which bits of which messages mean what on a particular car. The best free source is comma.ai's [opendbc](https://github.com/commaai/opendbc) project (MIT licence), with files for hundreds of models. Redline doesn't ship any; you load the one for your car.

1. Download the `.dbc` file for your car to your phone.
2. In the CAN bus monitor, tap **Signal definitions (DBC)** and pick the file.
3. The row then shows the file name and how many messages and signals were loaded.

Only one DBC is loaded at a time; tapping the row again replaces it. **Remove DBC** unloads it. The file is kept by the app, so it stays loaded after a restart.

### Using DBC signals on gauges

Once a DBC is loaded, its signals appear in the gauge picker under **CAN bus**, with keys like `can.1D0.WHEEL_SPEED_FL`. When a dashboard page shows any of them, Redline stops polling and instead listens to the bus, with a hardware filter (`ATCF`/`ATCM`) set to just the messages it needs, so even clone adapters can keep up. Standard OBD values on the same page won't update while it's listening; it's best to give CAN signals their own page.

Signals are shown in the DBC's own units, without conversion.

### What's supported

- Intel (little-endian) and Motorola (big-endian) signals
- signed and unsigned values, factor and offset, min and max, units
- standard (11-bit) and extended (29-bit) IDs

Not supported: multiplexed signals (skipped), value tables (the raw number is shown instead of a label), and signal groups.

## Try it with the simulator

Connect to **Simulator · CAN** and tap **Load the demo DBC**. The simulator broadcasts three messages that match it:

| ID | Message | Signals |
|---|---|---|
| 0B4 | WHEEL_SPEEDS | WHEEL_SPEED_FL, FR, RL, RR (km/h) |
| 025 | STEERING | STEER_ANGLE (degrees, Motorola, signed) |
| 3B7 | GEAR_BRAKE | GEAR, BRAKE_PRESSED |
