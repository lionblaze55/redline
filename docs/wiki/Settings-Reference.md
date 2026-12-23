# Settings reference

All settings are in **More › Settings** unless noted. Changes take effect immediately, except connection settings, which apply from the next connection.

## Units

| Setting | Options | Default |
|---|---|---|
| Units | Imperial (US) or Metric. Covers speed, distance, temperature, volume, torque, power and altitude | Imperial |
| Pressure | psi, kPa, bar | psi |
| Fuel economy | mpg, mpg (UK), L/100 km, km/L | mpg |

Units only change what's displayed. Logs, alerts, the Tasker broadcast and HTTP uploads always use metric units.

## Appearance

| Setting | Options | Default |
|---|---|---|
| Theme | System, Dark, Light | Dark |

Dashboard mode is always black, whatever the theme.

## Dashboard mode

| Setting | What it does | Default |
|---|---|---|
| Open dashboard mode on connect | Goes full screen as soon as the car answers | Off |
| Connect on launch | Reconnects to the last adapter when you open the app | Off |
| Keep screen on while connected | Stops the screen sleeping while connected or connecting | On |
| HUD mirror by default | Starts dashboard mode mirrored for windshield reflection | Off |

## Phone sensors

| Setting | What it does | Default |
|---|---|---|
| Log GPS with every drive | Records the route, GPS speed and altitude. Needs the location permission | On |
| G-meter from the accelerometer | Records acceleration and cornering forces | On |
| Phone mount | Portrait, Landscape (top left) or Landscape (top right), for the G-meter's direction | Portrait |

## Recording

| Setting | What it does | Default |
|---|---|---|
| Record every drive | Saves a log of every connection under Logs | On |

## Connection

| Setting | What it does | Default |
|---|---|---|
| Protocol | Automatic, or force one protocol. Forcing skips the search, which helps on cars where auto-detect picks the wrong one or takes long | Automatic |
| Adaptive timing | How quickly the adapter gives up waiting for a reply (`ATAT`). *Off* is most compatible; *Aggressive* is fastest but can miss replies from slow ECUs | Normal |
| Batch PID requests | Asks for up to six sensors per request on CAN cars. Only used if the car passes a test at connect | On |
| Talk to the engine ECU directly | Physical addressing (7E0) instead of broadcasting to every ECU. Faster on CAN; turn off if some data is missing | On |
| Fast responses | Tells the adapter how many replies to expect, so it doesn't wait out its timeout | On |
| Slow adapter mode | Doubles every timeout. Helps with cheap clones and some BLE adapters | Off |
| Reconnect automatically | If a working link drops, retries six times quickly (e.g. while cranking), then keeps trying every 15 s, later every minute, until the adapter is back | On |
| Extra init commands | AT commands sent after the standard setup, separated by semicolons, e.g. `ATSP6; ATCAF1` | Empty |

If you're having connection trouble, the usual order to try is: Slow adapter mode on, then Adaptive timing *Off*, then Batch PID requests off, then force the protocol.

## Updates

| Setting | What it does | Default |
|---|---|---|
| Check now | Asks GitHub for the latest release and shows the changelog of everything newer than your version, with a **Download** button | |
| Check for updates on launch | Asks GitHub once each time the app opens | On |
| Show a popup when an update is available | When the launch check finds a newer version, a popup shows what's new with **Download**, **Later** and **Never show updates again**. Choosing *Never show updates again* turns this off, and only this switch turns it back on | On |

The check is a single request to GitHub's public releases page. Nothing about you or your car is sent. **Download** opens the APK link in your browser; open the downloaded file to install it over the current version.

## Elsewhere

| Where | Setting | Default |
|---|---|---|
| More › Vehicles | Active vehicle profile and its figures | "My car" |
| More › Alerts | Sound, Voice, and the alert list | Sound and voice on |
| More › Automation & sharing | Auto-start device, stop on disconnect, widget values, broadcast, upload URL and interval | Off; widget shows RPM, speed, coolant |
| More › Adapter console | Log all adapter traffic | Off |

## Where settings are stored

Settings, dashboards, custom PIDs, vehicle profiles and alerts are stored in the app's private storage. They survive updates, and are removed if you uninstall the app. Android's own app backup may include them, depending on your phone.
