# Dashboards

The Dashboard tab holds pages of gauges. Swipe or tap the page chips at the top to switch pages. A new install has three pages:

- **Drive**: RPM, speed, boost, coolant temperature, instant economy and battery voltage.
- **Engine**: load, throttle, timing advance, intake temperature, short-term fuel trim graph, airflow and long-term fuel trim.
- **Trip**: trip distance, time, average economy, average speed, fuel used, fuel flow and a speed graph. Pages with trip figures have a reset button (the circular arrow) next to the pencil.

Only the page you're looking at is requested from the car. A page with a handful of gauges updates many times a second on a CAN car; that's why dashboards feel faster than the [Live data](Live-Data.md) list.

## Gauge styles

| Style | Best for |
|---|---|
| **Dial** | RPM, speed, boost: values you read at a glance by needle position |
| **Bar** | Temperatures, load, throttle: values you compare against a range |
| **Digital** | Voltage, economy, trip figures: values you read as numbers |
| **Graph** | Fuel trims, O2 sensors: values where the trend over the last minute matters |

Each gauge can be **square** (one cell) or **wide** (two cells). Gauge ranges come from the sensor and your units, rounded to tidy numbers.

## Warning and alarm colours

Every gauge can have a **warning** and an **alarm** threshold, entered in your display units. Above the warning value the gauge turns amber; above the alarm value it turns red. The defaults on the Drive page are RPM alarm at 6,000 and coolant warning at 104 °C (219 °F), alarm at 112 °C (234 °F).

These colours are only visual. For a sound or spoken warning, add an [alert](Alerts.md).

## Editing

Tap the pencil icon to enter edit mode:

- **Tap a gauge** to edit it: change the sensor (searchable; sensors your car doesn't report are marked), the style, square or wide, and the thresholds. **Move earlier** and **Later** reorder it; **Remove** deletes it.
- **The bar along the bottom of each gauge** has arrows to move it earlier or later and an **✕** to remove it. **Undo remove** at the bottom of the page puts the last one back.
- **Add gauge** appears at the end of the page.
- **+ Page** adds a page. Tap the current page's chip to rename it.
- **Rename page**, **Delete page** and **Reset layout** are at the bottom. Reset puts back the three default pages. Both ask first, because they can't be undone.

Tap the check mark to finish. Outside edit mode, long-pressing a gauge also opens its editor.

You can also add sensors from other screens: **Add to dashboard** in [Live data](Live-Data.md), and the add button on DBC signals in the [CAN bus monitor](CAN-Bus-and-DBC.md). Both add to your first page.

## Dashboard mode

Tap **Dashboard mode** (the play button) to show your pages full screen on a pure black background. On OLED screens black pixels are switched off, which keeps the phone cooler and is easier on the eyes at night.

- Swipe left and right to change pages.
- Tap anywhere to show the overlay: page name, page dots, **HUD** and **Exit**. It hides again after four seconds.
- The status and navigation bars are hidden. Swipe in from an edge to show them briefly.
- The screen stays on.
- Turn the phone sideways and up to four gauges share a row, with rows balanced so six gauges become two rows of three.

To open dashboard mode automatically as soon as the car answers, turn on **Open dashboard mode on connect** in More › Settings.

### HUD mirror

**HUD** flips the display horizontally. Lay the phone flat on the dashboard and its reflection in the windshield reads the right way round. This works best at night with large dial or digital gauges. To start in HUD mode every time, turn on **HUD mirror by default** in More › Settings.

## Home-screen widget

A small widget can show three live values on your home screen. See [Automation and integrations](Automation-and-Integrations.md#home-screen-widget).
