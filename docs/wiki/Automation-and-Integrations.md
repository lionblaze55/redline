# Automation and integrations

**More › Automation & sharing** covers starting automatically with your car, the home-screen widget, and sending live data to other apps or your own server.

## Auto-start

OBD adapters never connect to your phone by themselves, but your car's stereo or hands-free kit does. Redline uses that as the "I'm in the car" signal.

1. Connect to your OBD adapter once the normal way, so Redline knows which adapter to use.
2. Under **Auto-start**, pick your car's stereo or hands-free from the list of paired devices.
3. Leave **Stop and save the log when it disconnects** on if you want the drive saved when you leave the car.

From then on, when your phone connects to the car's Bluetooth, Redline connects to the OBD adapter, even if the app isn't open. When the car's Bluetooth disconnects, it disconnects and saves the drive log. Turn on **Open dashboard mode on connect** as well for a fully hands-off start.

On Android 12 and later, an app that's started in the background (as auto-start is) may only keep its connection running if battery optimisation is off for it. If it's on, the auto-start settings show **Let Redline run in the background**: tap it, pick Redline and choose *Unrestricted* or *Don't optimise*. Samsung, Xiaomi and Huawei phones have extra battery savers of their own; allow Redline there too if auto-start still stops.

When auto-start connects with the app in the background, Android doesn't let it use GPS until you open the app, so the route for that drive may be missing. Everything else is logged as normal.

## Home-screen widget

A widget showing three live values, the connection status and the adapter name. Tap it to open the app.

1. Long-press your home screen, choose **Widgets**, find **Redline** and place it.
2. Choose its three values under **Home screen widget** (RPM, speed and coolant by default).

It refreshes every few seconds while connected, and its three sensors are read even when they aren't on screen. Android may slow widget updates down to save battery, so it isn't a substitute for the dashboard while driving.

## Broadcast to other apps

Turn on **Broadcast live values**. Once a second while connected, Redline sends an Android broadcast intent:

- **Action**: `dev.redline.obd.LIVE_DATA`
- **Extras**:
  - `state`: `"connected"`
  - `vehicle`: the active vehicle profile's name
  - one `double` extra per live value, named by its [value key](Sensor-Reference.md): `01.0C` (RPM), `01.0D` (speed), `01.05` (coolant), `calc.boost`, `adapter.voltage` and so on
  - the same values again under variable-friendly names: dots become underscores, and keys starting with a digit get a `pid_` prefix. So `01.0C` is also `pid_01_0C`, `calc.boost` is also `calc_boost` and `adapter.voltage` is also `adapter_voltage`. Use these in Tasker and other apps whose variable names can't contain dots.

Values are in metric units (km/h, °C, kPa, L/100 km) whatever your display settings, so automations don't break if you change units. Only values currently being read are included; see [Alerts](Alerts.md#when-alerts-fire) for what's read when.

### Example: warn when the battery is low

In **Tasker**:

1. New profile › **Event** › **System** › **Intent Received**. Action: `dev.redline.obd.LIVE_DATA`.
2. New task. Add **Task › If** with the condition `%adapter_voltage < 12.0`. Tasker makes each extra a local variable in lower case, so RPM is `%pid_01_0c` and boost is `%calc_boost`.
3. Inside the If, add **Alert › Say** with text like "Battery low".

Redline sends a broadcast every second, so add a **Task › Wait** of a minute or so after Say if you don't want to hear it repeatedly.

In **Automate**, the *Broadcast receive* block gives you the extras as a dictionary, so either name works: `extras["adapter.voltage"] < 12.0`.

## Live upload

Enter a **Server URL** to have Redline POST live data to your own server while connected, every 1, 5, 15 or 60 seconds:

```http
POST /redline HTTP/1.1
Content-Type: application/json

{
  "time": 1765465200000,
  "vehicle": "My car",
  "vin": "1HGCM82633A004352",
  "values": {
    "01.0C": 2450,
    "01.0D": 87,
    "01.05": 91,
    "calc.boost": 42.5,
    "adapter.voltage": 14.1
  }
}
```

- `time` is milliseconds since 1970 (UTC).
- `vin` is only included if the car reported one.
- `values` holds every current value by [key](Sensor-Reference.md), in metric units.

Any 2xx response counts as success. If uploads fail, Redline backs off (waiting up to six times the interval) so an unreachable server doesn't drain the battery.

Plain `http://` addresses are allowed, for a server on your home network or in the car. Use `https://` for anything on the internet: the data includes your VIN and, if you log GPS, your driving. Uploads only happen when you've entered a URL; Redline has no server of its own and sends nothing anywhere by default.

Some ideas for the receiving end: a Node-RED flow into InfluxDB and Grafana, Home Assistant's webhook trigger, or a twenty-line Flask script that appends to a CSV.
