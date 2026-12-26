# Calculated values

Some of the most useful numbers aren't reported by the car directly. Redline works them out from the sensors it can read, using whichever source your car supports best. They appear in the **Calculated** group in [Live data](Live-Data.md) and can go on any dashboard.

All calculations happen in metric units and are converted for display.

## Boost / vacuum

`calc.boost` = intake manifold pressure (PID 0B) − barometric pressure (PID 33).

If the car doesn't report barometric pressure, Redline works it out from the phone's barometer, or failing that GPS altitude; with neither, 101.3 kPa (sea level) is used. Negative values are vacuum. On J1939 trucks, boost comes straight from the IC1 message.

### Estimated boost

`calc.boostest` is for turbo cars that measure airflow but have no manifold pressure sensor, which is common on 1990s cars. Redline works the pressure out backwards from airflow, RPM, intake temperature, and the engine size and VE in the vehicle profile. Treat it as a rough guide: within 10–20% on boost, and too low at idle, where the engine breathes less efficiently than the calculation assumes. The Auto dashboard uses it when the car is marked as turbocharged and doesn't report manifold pressure.

When the throttle snaps open, the airflow sensor briefly sees the air that fills the manifold, which would show as a burst of boost that isn't there. The figure shown is the middle of the last three readings, which drops those. On older cars that answer slowly (one reading of each sensor every second or two) that would make the gauge lag by several seconds, so there each reading is shown as it arrives, and airflow is read straight after engine speed so the two describe the same moment. On a car not marked as turbocharged it never goes above zero.

## Air/fuel ratio

`calc.afr` = lambda × the stoichiometric ratio for your fuel (14.7 petrol, 14.5 diesel, 9.8 E85, set in your [vehicle profile](Vehicle-Profiles.md)).

Lambda comes from the commanded lambda PID (44) if the car has it, otherwise the first wide-band O2 sensor (PID 24). This is the commanded or measured ratio the ECU reports; it's only as accurate as the car's own sensor.

## Airflow

If the car has a mass air flow sensor (PID 10), that's used. If not, Redline estimates it with the speed-density method many ECUs use themselves:

```
air (g/s) = RPM / 2 / 60 × displacement (L) × VE × MAP (kPa) / intake temp (K) × 28.97 / 8.314
```

This is `calc.maf`. VE (volumetric efficiency) comes from your vehicle profile, default 0.85. Turbocharged engines are handled naturally because manifold pressure rises under boost. Set your engine size correctly in the profile; the estimate is directly proportional to it.

## Fuel flow and economy

`calc.fuelrate` (L/h) uses the engine fuel rate PID (5E) if the car reports it, which is rare outside newer cars. Otherwise:

```
fuel (L/h) = airflow (g/s) × 3600 / stoich ratio / fuel density (g/L)
```

Fuel density is 745 g/L for petrol, 832 g/L for diesel and 785 g/L for E85. This assumes the engine runs at the stoichiometric ratio, which is true at cruise and idle on petrol engines. Under full throttle petrol engines run richer, and diesels always run lean, so treat the figure as an estimate there.

`calc.economy` = fuel flow ÷ speed. It's blank below 3 km/h (2 mph), where the number would be meaningless. Shown in mpg, mpg (UK), L/100 km or km/L, capped at 99.9 when coasting.

## Power and torque

`calc.power` is a rough estimate from airflow: about 1.32 hp per g/s of air at stoichiometric on petrol, adjusted for your fuel's stoich ratio. It's good for "is the engine making the power it used to" comparisons, not as an absolute figure. For a proper power curve, use the [road dyno](Performance.md#road-dyno).

`calc.torque` = actual engine torque percentage (PID 62) × engine reference torque (PID 63). Only cars that report both PIDs, mostly diesels and newer cars, support it.

## Range

`calc.range` = fuel level (PID 2F) × tank size ÷ consumption.

Consumption is this trip's average once you've driven 2 km; before that, a conservative 10 L/100 km (23.5 mpg) is assumed. Tank size comes from your vehicle profile. Fuel level sensors aren't linear in many cars, so treat the last quarter of the tank with suspicion.

## Trip computer

| Key | What it is |
|---|---|
| `trip.distance` | Speed integrated over time since the last reset |
| `trip.fuel` | Fuel flow integrated over time |
| `trip.time` | Time connected |
| `trip.economy` | Trip fuel ÷ trip distance, once you've gone 0.1 km |
| `trip.avgspeed` | Trip distance ÷ trip time |
| `trip.climb` | Total ascent, from the barometer or GPS altitude |
| `trip.descent` | Total descent |

The trip keeps counting across disconnects and reconnects. To start it again, tap the reset button (the circular arrow) at the top of any dashboard page that shows a trip figure; the default **Trip** page has one. It also starts from zero when the app itself starts (for example after you swipe it away or restart the phone). Distance is integrated from the car's speed sensor, so it's off by however much your speedometer is.

## Phone sensors

These come from the phone, not the car, so they work with any vehicle.

| Key | What it is |
|---|---|
| `gps.speed` | Speed from GPS |
| `gps.alt` | Altitude from GPS. On Android 14 and later this is height above sea level; older versions give GPS's own height, which can differ by tens of metres |
| `baro.alt` | Altitude from the phone's barometer, lined up with GPS altitude. Far steadier than GPS. With GPS logging on it appears once GPS has a fix (or after 20 seconds without one) |
| `calc.grade` | Road grade in %, positive uphill, over the last 80–400 m. Uses the barometer if the phone has one, otherwise GPS. |
| `calc.speederror` | (OBD speed − GPS speed) ÷ GPS speed, averaged over moments when you are holding a steady speed above 30 km/h. GPS speed arrives about a second late, so readings taken while speeding up or braking are left out. Most cars read 2–5% high, as regulations allow over-reading but not under-reading. |
| `accel.long` | Longitudinal acceleration in g (positive when speeding up) |
| `accel.lat` | Lateral acceleration in g |

GPS needs the location permission and **Log GPS with every drive** turned on. The barometer needs no permission. Grade and climb are explained in [Terrain and fuel use](Terrain-and-Fuel.md). The G-meter values need the phone firmly mounted; see [Performance](Performance.md#g-meter).

## Adapter

`adapter.voltage` is the battery voltage measured by the adapter at the OBD port, read every few seconds. It works even when the car doesn't answer, so it's a handy battery check. With the engine running and the alternator charging, expect 13.5–14.7 V; with the engine off, 12.4–12.7 V for a healthy battery.
