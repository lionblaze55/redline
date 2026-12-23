# Dashboards

The Dashboard tab holds pages of gauges. Swipe or tap the page chips to switch pages.

## One dashboard per car

Every car under [Vehicles](Vehicle-Profiles.md) has its own dashboard. The car's name is at the top of the Dashboard tab: tap it to switch cars, and the dashboard switches with it. **Add a car…** in the same menu opens the car picker.

If a car reports its VIN and Redline knows which of your cars it belongs to, it switches to that car by itself when you connect. To teach it, connect to the car, select it in the menu, and tap **The connected car is …**. Many cars from before about 2005 don't report a VIN; pick those by hand.

## The Auto dashboard

A new car starts on **Auto** (the badge next to its name). Auto lays out the pages from the sensors that car actually reported the last time you connected, so every gauge has something to show:

- **Drive**: RPM, speed, boost if the car is turbocharged, coolant temperature, instant economy, battery voltage, and oil temperature or engine load if there's room.
- **Engine**: load, throttle, timing advance, intake temperature, a short-term fuel trim graph, airflow, fuel trims and whatever else the engine reports.
- **Trip**: trip distance, time, average economy, average speed, fuel used, fuel flow, fuel level, range and a speed graph. Pages with trip figures have a reset button (the circular arrow) at the end of the row of page chips.

A turbo car whose ECU doesn't report manifold pressure gets [estimated boost](Calculated-Values.md#estimated-boost) instead. Before a car has ever been connected, Auto shows the gauges nearly every car supports.

Auto is rebuilt on each connection, so it can't be edited. To change it, tap the pencil and choose **Customize**: the current layout becomes that car's own and stays the way you leave it. Adding a gauge from Live data or the CAN bus monitor customizes it too. **⋮ › Reset to Auto** goes back.

## Copying and sharing

The pencil and **⋮** sit together at the top right. The pencil changes the layout; the **⋮** menu works on the whole dashboard of the car you're looking at:

- **Reset to Auto** drops your layout and goes back to the Auto dashboard.
- **Copy from another car…** replaces it with a copy of another car's dashboard.
- **Share** sends it as a small file through any app (messages, email, Drive).
- **Save to a file** writes the same file wherever you choose.
- **Import from a file** replaces this car's dashboard with one from a file, after showing what's in it.

The file ends in `.redline-dash.json`. It holds pages, gauges and their warning levels, nothing about you or your car except the name you gave it. Gauges that use a custom PID or a CAN signal only work on a phone that has that PID or DBC file too; otherwise they stay empty.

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

Every gauge can have a **warning** and an **alarm** threshold, entered in your display units. Above the warning value the gauge turns amber; above the alarm value it turns red. Auto sets coolant to warn at 104 °C (219 °F) and alarm at 112 °C (234 °F).

These colours are only visual. For a sound or spoken warning, add an [alert](Alerts.md).

## Editing

Tap the pencil icon to enter edit mode (on an Auto dashboard it asks to customize first):

- **Tap a gauge** to edit it: change the sensor (searchable; sensors your car doesn't report are marked), the style, square or wide, and the thresholds. **Move earlier** and **Later** reorder it; **Remove** deletes it.
- **The bar along the bottom of each gauge** has arrows to move it earlier or later and an **✕** to remove it. **Undo remove** at the bottom of the page puts the last one back.
- **Add gauge** appears at the end of the page.
- **+ Page** adds a page. Tap the current page's chip to rename it.
- **Rename page** and **Delete page** are at the bottom. Delete asks first, because it can't be undone.

Tap the check mark to finish. Outside edit mode, long-pressing a gauge also opens its editor.

## What a gauge means

Gauge labels are short. Tap any gauge (outside edit mode) to see its full name and a sentence or two on what it measures and what a normal reading looks like.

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
