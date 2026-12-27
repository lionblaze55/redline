# Drive logs

Drives are recorded automatically while **Record every drive** is on (More › Settings, on by default), and you'll find them in the **Logs** tab.

A drive starts when Redline connects to a running car and ends when the car is switched off or you disconnect. If the adapter stays powered with the ignition off, Redline stays connected. When the car stops answering, its last speed decides what that means:

- **Standing still:** the car was switched off. Recording pauses at once, the status at the top reads **Car is off** and the red recording dot goes out. After 30 seconds the drive is saved, ending at switch-off. Start the car again and a new drive begins. A shorter silence, such as a stall and restart, carries on in the same drive.
- **Moving:** the signal was lost. Redline resets the adapter, and if that doesn't help it disconnects and connects again by itself. The drive goes on through all of it, with GPS keeping track of the distance. If nothing comes back for 5 minutes, the drive is saved.

If the car seemed switched off but GPS then shows it driving, Redline treats it as a lost signal after all. While a car is off, the adapter is set up again every 10 seconds, so the next start is noticed.

Drives shorter than 15 seconds aren't kept, so a quick connect and disconnect doesn't clutter the list.

## What gets recorded

- Every sensor the car has, whatever is on screen. Engine speed, road speed and airflow are read most often, then the sensors on screen, then the rest. A sensor whose value is changing is read more often than one that isn't. On a modern car that means most sensors several times a second or close to it; a 1998 Volvo, which gives about four readings a second in total, gets engine speed a little faster than every second and a half and the other moving sensors every three to five seconds.
- Calculated values (boost, economy, power...) and the trip figures.
- GPS position, speed and altitude, if **Log GPS with every drive** is on and the location permission is granted.
- G-meter values, if **G-meter from the accelerometer** is on.
- The VIN, adapter and protocol, for reference.

The log list shows each drive's car, date, distance, duration and top speed.

## Which car a drive belongs to

A drive belongs to the car named at the top of the dashboard. Redline tries to make that the right car without being asked; [Vehicle profiles](Vehicle-Profiles.md#how-redline-knows-which-car-is-connected) explains how. Drives on the built-in simulator are filed under **Simulator**.

If the wrong car was selected, choose the right one at the top of the dashboard while you're still connected. The drive being recorded moves to it, from its start: one connection is always one physical car, so nothing needs to be thrown away.

- The car's name is the first line of each drive in the list.
- When you have drives from more than one car, chips at the top of the list narrow it to one car. **All cars** shows everything again.
- To move a drive, open it and tap **Change** next to **Car** under Summary. To move several, tap **Select**, tick them, then **Car**.

Drives recorded before version 0.5.1 are matched by VIN where the car reported one. The rest show **No car** until you move them.

## The drive viewer

Tap a drive to open it.

- **Graphs**: pick up to five sensors with the chips; RPM, speed and boost are picked to start with. They share a time axis. Tap or drag on the chart to read every selected value at that moment.
- **Route map**: the GPS route on an OpenStreetMap map, coloured by the first selected sensor from low (blue) through amber to high (red). Colouring by speed, RPM or boost shows where you pushed hard.
- **Summary**: duration, distance, fuel used, top speed, adapter, protocol and the list of sensors logged.
- **Terrain and fuel**: elevation profile, total climb and descent, steepest grades, and the fuel the drive should have taken compared with what it used. See [Terrain and fuel use](Terrain-and-Fuel.md).
- **Replay on dashboard** plays the drive back through the live dashboards in real time; **4× speed** plays it faster. Alerts fire during replay just as they did live, which makes replay handy for checking alert thresholds. The status pill shows replay progress; open the connect sheet and tap **Stop** to end it.
- **Export CSV** opens the share sheet with a spreadsheet-friendly file.
- **Delete** removes the drive from the phone.

## Deleting several drives

In the list, tap **Select** or long-press a drive. Tap drives to tick them, or **All** (every drive shown, so pick a car's chip first to select just that car's), then **Delete**. The drive being recorded can't be selected.

## CSV export format

The exported file starts with a few lines about the drive, each beginning with `#`: the car, its VIN if it reports one, when the drive started, the adapter and the protocol. Then comes the table, with one column per sensor, in your display units, and the unit in the column header. There is a new row whenever something new was read, up to 20 a second, so the file holds every reading. Between readings a sensor's last value is repeated:

```
# Car: 2008 Toyota Matrix
# Started: 2026-12-23 12:46:30 -0500
# Adapter: ELM327 v2.2 · Android-Vlink
# Protocol: ISO 15765-4 CAN (11 bit, 500 kbaud)
time_s,"Engine speed (rpm)","Vehicle speed (mph)","Boost / vacuum (psi)"
0.00,812.000,0.000,-10.200
0.15,815.000,0.000,-10.150
...
```

Spreadsheet apps show the `#` lines as rows above the table. Scripts need to skip them, for example `pandas.read_csv(path, comment="#")`.

Each sensor's last value is carried forward until its next sample, but only for a few seconds (about four times that sensor's usual gap, at least 5 s). A sensor that stopped being read, because you moved to another page or switched the engine off, shows as empty cells from then on, not as a value that looks stuck. Columns are blank before a sensor's first sample. This format opens directly in Excel, Google Sheets, LibreOffice and most data-logging tools.

## How logs are stored

Logs live in the app's private storage, so other apps can't read them and they're removed if you uninstall. Each drive is two files named after its start time (for example `20261211-153000`):

- `<id>.csv`: one line per sample, `t_ms,key,value`: milliseconds since the start, the [value key](Sensor-Reference.md), and the value in metric units. This "long" format means the set of logged sensors can change during a drive (when you switch dashboard pages) without breaking anything.
- `<id>.properties`: the summary (start time, duration, distance, fuel, top speed, VIN, adapter, protocol, keys). It's rewritten every few seconds while recording, so a crash or a phone restart still leaves a usable log.

A one-hour drive is usually a few megabytes, depending on how many sensors were on screen. To keep a copy outside the app, export it.
