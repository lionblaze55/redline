# Performance

**More › Performance** has five tools: sprint timer, quarter mile, braking distance, road dyno and G-meter. The first four use the car's own speed sensor through the adapter. The G-meter uses the phone's accelerometer and works without an adapter.

> Only test on a closed road or track, where it's legal and safe. Keep your eyes on the road, not the phone: every timer arms and starts by itself.

## How accurate are the timers?

Cars report speed 5–20 times a second, depending on the car and adapter. At 100 km/h a car covers almost 3 metres between two samples 100 ms apart, so Redline interpolates: it works out the moment between two samples when the car actually started moving, crossed a split or hit the target speed. Distances are integrated from speed with the trapezoid rule.

That makes results repeatable to roughly a tenth of a second, which is good for before/after comparisons. Two things limit absolute accuracy:

- **Speedometer error**: most cars read 2–5% high, so distances and trap speeds are off by the same amount. The Live data value *Speedometer error (OBD vs GPS)* tells you how much yours is out.
- **Poll rate**: keep the Performance screen open during a run. It only asks the car for speed and RPM, which gives the fastest updates. A slow K-line car gives coarser results than a CAN car.

## Sprint (0–60)

Pick a target: 0–30, 0–60 or 0–100 mph (or 0–50, 0–100, 0–160 km/h with metric units).

1. Come to a complete stop. The screen says **Ready**.
2. Accelerate. The timer starts on the first movement.
3. It stops at the target speed. Stop again for another run.

Results from this session are listed below the timer.

## Quarter mile

Splits at 60 ft, 330 ft, ⅛ mile and ¼ mile, each with its time and trap speed, as on a drag strip.

1. Stop at the line. The screen says **Staged**.
2. Launch. The timer starts on the first movement.
3. It finishes at the quarter mile. Stopping before then cancels the run.

## Braking

Measures distance and time from 60 mph (or 100 km/h) to a stop.

1. Get above the start speed. The timer arms.
2. Brake hard. Measuring starts as you pass the start speed.
3. It finishes when the car stops. Speeding up again during the stop cancels the run.

## Road dyno

The road dyno draws power and torque curves from a single full-throttle pull. It works out the force needed to accelerate the car at each moment, plus the force lost to air resistance, tyre rolling resistance and, on a slope, lifting the car:

```
force = mass × acceleration + ½ × air density × Cd·A × speed² + rolling resistance × mass × g × cos θ + mass × g × sin θ
power = force × speed
torque = power ÷ engine angular speed (from RPM)
```

Points are grouped into 250 rpm bins and averaged. The result is power at the wheels, after drivetrain losses, so it reads lower than the manufacturer's crank figure.

### Doing a pull

1. Pick a gear: 3rd is typical. Higher gears give smoother curves but need more road.
2. Slow to about 2,000 rpm.
3. Press **Start**, floor it, and hold it until near the redline.
4. Press **Stop**.

You'll get peak power and peak torque, each with its RPM, and the two curves. If there isn't enough data, try a longer pull in a single gear.

### Why the dyno needs weight and drag area

The dyno uses three figures from your [vehicle profile](Vehicle-Profiles.md):

- **Weight**: the biggest factor. Include the driver and fuel. 10% too heavy gives 10% too much power.
- **Drag area (Cd·A)**: the drag coefficient multiplied by the car's frontal area, in m². Air resistance grows with the square of speed: at 100 mph a typical sedan needs 45–50 hp just to push the air aside, so ignoring it would make the top of every curve read far too low. The default of 0.65 m² suits most sedans; hatchbacks are often 0.6–0.7, SUVs and pickups 0.9–1.2.
- **Rolling resistance**: tyre losses. 0.015 suits most car tyres on tarmac; low-rolling-resistance tyres are nearer 0.010.

The ECU doesn't report any of these, which is why they're settings.

### Getting consistent results

A road dyno is best for comparing before and after a change. Use the same road, the same gear, similar temperatures and the same fuel level.

Slope is corrected using the live [road grade](Terrain-and-Fuel.md#live-values). Without it, a brisk pull up a 5% slope reads about 16% low. The result shows the slope it corrected for. The correction is best with a phone barometer. GPS grade is rougher, so on a GPS-only phone a flat road still gives the most repeatable results. Wind isn't corrected; run in both directions and average if it's windy.

## G-meter

Shows longitudinal (acceleration and braking) and lateral (cornering) force in g, with the peak since you opened it. Uses the phone's linear-acceleration sensor where available.

- Mount the phone firmly, screen facing you. A phone sliding around in a cup holder measures the phone, not the car.
- Set **Phone mount**: portrait, landscape with the top to the left, or landscape with the top to the right.
- With the car stopped on level ground, tap **Zero** to cancel out any tilt in the mount.

The G-meter values (`accel.long`, `accel.lat`) can also go on any dashboard and are recorded in drive logs when **G-meter from the accelerometer** is on in Settings.
