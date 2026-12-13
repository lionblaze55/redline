# Alerts

An alert plays a tone and/or speaks a warning when a value goes above or below a limit you set, for example *"Coolant temperature high, 232 degrees"*. A small banner also slides in at the top of the screen for five seconds. It never covers your gauges.

Find them under **More › Alerts**.

## Default alerts

A new install starts with:

| Alert | Threshold | On? |
|---|---|---|
| Coolant temperature above | 110 °C (230 °F) | Yes |
| Battery voltage (adapter) below | 11.8 V | Yes |
| Engine speed above | 6,500 rpm | No |

## Adding and editing

Tap **Add alert**, or tap an existing one:

1. Pick the sensor. Any value that can go on a gauge can have an alert, including calculated values, custom PIDs and DBC signals.
2. Choose **Above** or **Below**.
3. Enter the threshold in your display units.

The switch next to each alert turns it on and off without deleting it.

## Sound and voice

Two switches at the top of the screen:

- **Sound**: a short tone.
- **Voice**: speaks the alert using Android's text-to-speech, in your phone's language. If nothing is spoken, check a text-to-speech engine is installed (Android Settings › Accessibility › Text-to-speech).

Alerts play through the notification audio stream, so your notification volume controls them.

## When alerts fire

An alert fires once when the value crosses its threshold. It won't fire again until the value has moved back past the threshold by 2%, so a coolant temperature hovering at 110 °C doesn't beep continuously.

Alerts work anywhere in the app, but only for values that are being read. Redline reads a value while it's on screen, and while a drive is being recorded it also keeps a core set flowing (RPM, speed, coolant, load and throttle). Battery voltage is read every few seconds regardless. For an alert on anything else, put that value on the dashboard page you drive with.

Alerts also fire during [replay](Drive-Logs.md#the-drive-viewer), which is a handy way to test a threshold against a real drive.

Thresholds are stored in metric units, so switching between imperial and metric doesn't change when an alert fires.
