# Troubleshooting

## Can't connect to the adapter

**The adapter isn't in the list.**
- Bluetooth Classic adapters must be paired in Android's Bluetooth settings first. The PIN is usually `1234` or `0000`; some use `6789` or `1111`.
- BLE adapters aren't paired; they appear under **Bluetooth LE** after a few seconds of scanning. If nothing shows, check Redline has the *Nearby devices* permission (Android 12+) or location permission (older Android).
- Most adapters only advertise while they have power, so plug it into the car first.

**"Couldn't open a Bluetooth connection".**
- Unplug the adapter for 10 seconds and plug it back in. Clones often get stuck.
- Make sure no other app (or another phone) is connected to it. Only one connection is allowed at a time.
- Remove the pairing in Android settings and pair again.

**"The adapter isn't answering".** The adapter connected but didn't respond to commands. Unplug it for 10 seconds. If it keeps happening, turn on **Slow adapter mode**. If it's a brand scan tool such as an XTOOL, Launch or Autel dongle, it doesn't speak ELM327 at all; see [Scan tools that won't work](Choosing-an-Adapter.md#scan-tools-that-wont-work).

**Wi-Fi: "Couldn't reach ..."** Join the adapter's Wi-Fi network in Android settings first. Android may switch back to mobile data because the adapter's network has no internet; turn mobile data off while using the adapter, or tell Android to stay connected when it asks.

## Connects to the adapter, but not the car

**"The adapter works but the car didn't answer".**
- Turn the ignition on. Some cars only answer with the engine running.
- Push the adapter firmly into the port; a loose connector is common.
- On K-line cars (many European cars before the mid-2000s), give it the full 20 seconds; the wake-up is slow.
- Try setting the protocol manually in More › Settings › Connection. If you know your car's protocol, this skips the search.
- Some cars from 1996–2000 aren't fully OBD-II compliant, especially outside the US.

## Data problems

**Some sensors are missing.** Redline only lists what the car says it supports. If a sensor you expect is missing, the car doesn't report it as a standard PID; it may be available as a [custom PID](Custom-PIDs.md).

**Gauges show "—" after I switch the engine off.** That's intended. When the car stops answering, Redline clears the engine values so nothing looks like a live reading, and stops counting fuel. Battery voltage and the phone's sensors carry on. Values come back by themselves when the engine restarts.

**Battery voltage reads low.** The voltage comes from the adapter, and many cheap adapters read 0.5–1 V low. If Redline shows about 12.7 V with the engine running (a healthy alternator gives 13.5–14.5 V), compare it with a multimeter across the battery before suspecting the car.

**Values are stuck or update slowly.**
- Put the values you need on a dashboard page. The Live data list polls everything and is slower.
- K-line and J1850 cars answer one sensor at a time, roughly 3–5 per second in total. That's a limit of the car's bus, not the app.
- Turn off **Talk to the engine ECU directly** if some values never update. A few cars don't accept physical addressing.

**The status says "Lost the car, retrying".** The car stopped answering while it was moving. Redline resets the adapter, reconnects if that isn't enough, and keeps the drive going, so there's nothing you need to do. The reason the adapter gave ("NO DATA", "CAN ERROR"...) is in **More › Adapter console**, on the line that starts "The car has stopped answering". If it happens often, check that the adapter sits firmly in the port.

**Gauges go blank for a while and then come back.** Redline clears a reading rather than leave an old one on screen. That happens when nothing has come back from the car for 8 seconds: while trouble codes are being read or cleared, while the adapter console is open, or when the Bluetooth link stalls. The log says "Nothing from the car for 8 s". If it happens while you are only driving, the adapter is losing its connection; see Connection drops below.

**Fuel economy or range looks wrong.** Check your [vehicle profile](Vehicle-Profiles.md): fuel type, and engine size on cars without a MAF sensor. Economy is calculated from airflow, so a dirty MAF sensor affects it too.

**The speed reads differently from GPS.** That's your speedometer's error. Most cars read 2–5% high. The *Speedometer error* value shows yours.

## Connection drops

- Starting the engine reboots most adapters. With **Reconnect automatically** on, Redline reconnects by itself.
- If it drops while driving, check the adapter is firmly plugged in, and try **Slow adapter mode**.
- If it drops when the screen turns off, check the *Connected to ...* notification is showing. If it isn't, allow notifications for Redline, and set its battery usage to **Unrestricted** (Android Settings › Apps › Redline › Battery).

## The adapter console

**More › Adapter console** lets you send commands to the adapter yourself and see the replies. Live polling pauses while it's open.

Useful commands:

| Command | What it does |
|---|---|
| `ATI` | Adapter version |
| `ATRV` | Battery voltage at the port |
| `ATDP` | The protocol in use |
| `0100` | Ask the car which PIDs 01–20 it supports |
| `010C` | Engine RPM |
| `03` | Stored trouble codes |
| `ATSH7E1` then `221940` | Send a manufacturer request to the transmission |

Turn on **Log all adapter traffic** to record every command and reply, then reproduce the problem.

## Reporting a problem

[Open an issue](https://github.com/lionblaze55/redline/issues/new/choose) with:

1. Your phone and Android version.
2. The adapter (brand and model, and Classic, BLE or Wi-Fi).
3. The car (make, model, year, engine).
4. What happened, and what you expected.
5. The log: in the adapter console, turn on **Log all adapter traffic**, reproduce the problem, then tap **Share log** and attach it.

The log is the most useful part. It shows exactly what the adapter and car said. It includes your VIN if the car reported it; remove it before posting if you prefer.
