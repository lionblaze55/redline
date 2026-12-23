# Terrain and expected fuel use

Redline works out how hilly each drive was and how much fuel it should have taken, then compares that with what the car actually burned. Comparing the two tells you why a tank went badly. If the drive was hilly, fast or stop-start, the expected figure rises too and the comparison stays even. If the car used more than expected for the same kind of driving, look at the car: tyre pressures, a dragging brake, a lazy O2 sensor, a thermostat stuck open.

## Where altitude comes from

- **Barometer.** Most mid-range and flagship phones have one. Air pressure falls by about 0.12 hPa per metre of height, so the barometer tracks climbs to about a metre. Weather moves its absolute level, so when GPS has a fix Redline slowly pulls the barometer's reading towards GPS altitude over a few minutes. It needs no permission and runs whenever Redline is connected.
- **GPS.** Used when the phone has no barometer. GPS altitude wanders by several metres from fix to fix, so changes under about 4 m are ignored. It needs **Log GPS with every drive** turned on in [Settings](Settings-Reference.md).

Air flowing over a moving car changes the pressure inside it, so a phone's barometer reads higher the faster you go: 13–16 m (40–50 ft) at 55 mph in the cars this was measured in. Left alone, every stop from speed would look like a short steep descent and every pull-away like a climb. Redline measures the effect on each drive by comparing the barometer with GPS altitude at different speeds, and takes it out before working out climb and grade. That needs GPS on and a minute or more of driving at a mix of speeds; until then, and on drives without GPS, the barometer is used as it is.

Opening a door or the HVAC fan changing speed can nudge the barometer for a moment. Real climbs are far slower, so readings are smoothed. Climb and grade use the barometer's own reading, before it's lined up with GPS, so that correction never counts as a hill.

GPS itself measures height above a smooth mathematical shape of the Earth, not above sea level; the two differ by about 30 m across the eastern US, for example. Android 14 and later convert it, and Redline uses the converted figure. On older Android versions, altitude can be off by that amount everywhere. Climb and grade aren't affected, because they only use changes in height.

## Live values

| Key | What it is |
|---|---|
| `calc.grade` | Road grade in %, positive uphill. Height change over the last 80–400 m of travel, so it settles within a few seconds at road speed. Held while stopped. |
| `trip.climb` | Total ascent since the trip was reset |
| `trip.descent` | Total descent since the trip was reset |
| `baro.alt` | Altitude from the barometer |

Put any of them on a gauge like other values. The [road dyno](Performance.md#road-dyno) uses `calc.grade` to correct pulls made on a slope.

## In the drive viewer

Open a drive in **Logs**. The **Terrain and fuel** section shows:

- An **elevation profile**, plus total climb and descent and the steepest climb and descent grades.
- **Expected fuel** from the model, **actual fuel** as the car reported it, and the expected average economy.
- A verdict. Within 8% counts as normal for the route; more than that is shown as a percentage over or under.
- **Where the energy went**: speeding up, air resistance, tyres, climbing, and idling plus accessories. A fast motorway run is mostly air resistance. Town driving is mostly speeding up and idling, and a mountain pass is mostly climbing.

## The model

Each second of the drive, the force needed at the wheels is:

```
force = mass × acceleration                  speeding up
      + ½ × air density × Cd·A × speed²      air resistance
      + rolling resistance × mass × g × cos θ  tyres
      + mass × g × sin θ                     climbing (negative downhill)
```

where θ is the road angle from the grade. When force × speed is positive, the engine supplies it through the drivetrain (85% efficient). When it's negative the car is coasting or braking, and modern engines cut fuel completely on the overrun, so that costs nothing. Running the engine itself, plus the alternator, power steering and A/C, is modelled as a steady 1.5 kW whenever the engine is turning.

Engine energy becomes fuel through an average real-world efficiency: 25% for petrol and E85, 32% for diesel. That's well below an engine's best (35–40%), because ordinary driving spends most of its time at part throttle. Energy content is 43.4 MJ/kg for petrol, 42.8 for diesel and 29.2 for E85.

The weight, drag area, rolling resistance and fuel type come from the [vehicle profile](Vehicle-Profiles.md). If the drive's VIN matches a profile, that profile is used; otherwise the active one.

As a sanity check, a 1500 kg saloon at a steady 100 km/h on the flat with the default drag area comes out at about 8 L/100 km (29 mpg US). Climbing 100 m costs it about 0.2 L.

## Calibrating to your car

Real engines differ from the average, so the model's overall level can be off by 10–20% for any particular car, even though it gets the differences between drives right. To fix that:

1. Make an ordinary drive of at least a few kilometres: your usual mix, tyres at the right pressure, nothing unusual.
2. Open it in **Logs** and tap **Use as baseline**.

Redline stores the ratio of actual to expected fuel in the vehicle profile and scales later estimates by it. After that, "16% more than expected" means 16% more than *your car* normally needs for that route. To undo it, tap **Reset** in the drive viewer or in the profile editor.

Changing the profile's weight, drag area or fuel type after calibrating shifts the estimates. Calibrate again after a big change.

## Limits

- **Drives recorded before 0.4.3** may only have fuel readings for the time a fuel value was on screen. If they cover less than 80% of the drive, the comparison is left out. If you set a baseline from a drive recorded before 0.4.3, tap **Reset** and set it again from a new one.
- **Actual fuel** comes from the car's fuel-rate PID, or from airflow if it has none. On cars without a MAF sensor it relies on engine size and VE in the profile, so set those carefully. See [Calculated values](Calculated-Values.md#fuel-flow-and-economy).
- Wind, wet roads, a roof box or a trailer aren't in the model. Each one shows up as "more than expected", which is right, but they aren't faults.
- Distance comes from the speed sensor, so a speedometer that reads 3% high makes distance read 3% high too. Grade and economy come out the same either way.
