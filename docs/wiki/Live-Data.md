# Live data

The Live data tab lists every value your car can provide right now, grouped by category (Engine, Fuel, Temperatures, Oxygen sensors, Turbo & diesel, Status, Calculated, Phone sensors, Custom, CAN bus).

Only values your car actually supports are listed. When it connects, each ECU reports a bitmap of the PIDs it supports, and Redline uses that list. That's why one car shows 20 sensors and another shows 60.

## Using the list

- Type in **Filter** to search by name or short name ("coolant", "O2", "trim").
- Each row shows the current value and a sparkline of recent history.
- **Tap a row** to expand it: a larger graph of the last 60 seconds, with the minimum and maximum over that window.
- **Add to dashboard** (in the expanded row) puts the sensor on your first dashboard page.

## Why it's slower than a dashboard

While this tab is open, every listed sensor is requested from the car in turn. Even with up to six PIDs per request on CAN cars, fifty sensors take longer than six. K-line and J1850 cars answer one PID at a time and much more slowly, so the list can take a few seconds to refresh completely. For fast updates of the values you care about, put them on a [dashboard](Dashboards.md) page.

## What the values mean

[Sensor reference](Sensor-Reference.md) lists every standard PID with its formula and unit. A few that often confuse people:

- **Short and long term fuel trim**: how much the ECU is adding (+) or removing (−) fuel compared to its base map. Long-term trims beyond about ±10% usually point to a vacuum leak, a dirty MAF sensor or a fuel delivery problem.
- **Calculated engine load**: airflow as a percentage of peak airflow at that RPM, not throttle position.
- **O2 sensor voltage**: narrow-band sensors switch between about 0.1 V (lean) and 0.9 V (rich) when the engine is warm and in closed loop. A sensor stuck at one end is worth investigating.
- **Timing advance**: degrees before top dead centre. It drops when the ECU detects knock.
- **Intake manifold pressure**: absolute pressure. At idle it's well below atmospheric (vacuum); on a turbo car under boost, above it. [Boost](Calculated-Values.md#boost--vacuum) subtracts atmospheric pressure for you.
