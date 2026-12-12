# Getting started

## What you need

- An Android phone or tablet running Android 7.0 or newer.
- An OBD-II adapter that speaks the ELM327 command set. Almost every Bluetooth or Wi-Fi OBD adapter does. See [Choosing an adapter](Choosing-an-Adapter.md) if you don't have one yet.
- A car with an OBD-II port. In the US that's every car and light truck from 1996 on; in the EU, petrol cars from 2001 and diesels from 2004 (many earlier European cars have one too). Heavy-duty trucks with a J1939 port also work; see [Heavy-duty trucks](Heavy-Duty-J1939.md).

You don't need an adapter to try the app. The built-in [simulator](Simulator.md) behaves like a real car, so every screen works without hardware.

## Install

Tinkerdash isn't on the Play Store yet, so you install the APK directly:

1. On your phone, download [tinkerdash.apk](https://github.com/lionblaze55/tinkerdash/releases/latest/download/tinkerdash.apk) from the latest GitHub release.
2. Open the downloaded file. Android will ask you to allow installs from your browser or file manager the first time; allow it for that app.
3. Tap **Install**.

To update, install a newer APK the same way. Your settings, dashboards and logs are kept.

## Find the OBD port

The port is a 16-pin trapezoid connector, almost always within reach of the driver's seat: under the dash above the pedals, behind a small cover near the steering column, or in the centre console. Search for your model and "OBD port location" if you can't find it.

## Connect for the first time

1. Plug the adapter into the port. Most adapters light up when they have power.
2. Turn the ignition on. The engine doesn't need to be running, but some cars only answer with the engine on.
3. **Bluetooth Classic adapters** (most of them): pair the adapter in Android's Bluetooth settings first. The PIN is usually `1234` or `0000`. **Bluetooth LE adapters** don't need pairing. **Wi-Fi adapters**: join the adapter's Wi-Fi network first.
4. Open Tinkerdash and tap **Connect** in the top right. The connect sheet opens.
5. Allow the permissions Tinkerdash asks for: Bluetooth (on Android 12 and later it's called *Nearby devices*) to find your adapter; notifications (Android 13 and later) for the *Connected* notification that keeps the link alive in the background; and location, for the route map in your drive logs. Only Bluetooth is required; you can turn GPS logging off in Settings.
6. Pick your adapter. Tinkerdash resets it, finds your car's protocol, and reads which sensors the car supports. On older K-line cars this takes up to 20 seconds; on modern cars, a few seconds.

When the status dot turns green, you're connected. The [Dashboard](Dashboards.md) starts showing values, and the drive is recorded under **Logs**.

If it doesn't connect, the message on the connect sheet says what went wrong. [Troubleshooting](Troubleshooting.md) has more help.

## A quick tour

The five tabs at the bottom:

- **Dashboard**: your gauge pages. Tap the pencil to change them, or the play button for full-screen [dashboard mode](Dashboards.md#dashboard-mode).
- **Live data**: every sensor your car reports, with a graph of the last minute.
- **Diagnose**: check engine light status, trouble codes, readiness and vehicle info.
- **Logs**: every recorded drive, with graphs, a route map and CSV export.
- **More**: settings, vehicle profiles, alerts, performance timers, custom PIDs, the CAN bus monitor, automation and the adapter console.

## Next steps

- Set your units in **More › Settings** (imperial is the default).
- Enter your engine size and tank size in **More › Vehicles** so airflow, fuel economy and range are accurate. See [Vehicle profiles](Vehicle-Profiles.md).
- Set up [auto-start](Automation-and-Integrations.md#auto-start) so the app connects by itself when you get in the car.
