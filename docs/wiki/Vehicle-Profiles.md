# Vehicle profiles

Each car you use Redline with has a profile under **More › Vehicles**. It holds that car's [dashboard](Dashboards.md) and the figures the ECU doesn't report but some calculations need. Tap a car to make it the active one (green dot), or switch from the top of the Dashboard tab. Calculations always use the active car.

## Adding a car

Tap **Add vehicle** and pick the year, make, model, and engine and gearbox. Redline fills in the rest:

| | Where it comes from |
|---|---|
| Name, engine size, fuel, turbo or not | The EPA's fuel economy data. Exact |
| Tank size | Estimated: enough for about 400 miles at the car's EPA combined mpg |
| Weight and drag area | Estimated: typical for the car's size class (compact, midsize, pickup…), adjusted a little for engine size |
| Fuel model calibration | Set so [expected fuel use](Terrain-and-Fuel.md) matches the EPA rating, until you set a baseline from a real drive |

The estimates only affect the road dyno, expected fuel use and range. If you know the real numbers, tap **Edit**, then **Edit details**.

The list covers cars and light trucks sold in the US from 1984 to 2020. For anything else, tap **My car isn't listed** and fill in the fields yourself. When you're connected, a new car picks up the VIN if the car reports one, so Redline can recognise it next time.

**Choose a different car** in the editor re-runs the picker for an existing profile. It keeps the car's dashboard and VIN.

## How Redline knows which car is connected

Each saved car has its own dashboard and its own drive logs, so Redline needs to know which one you've plugged into.

- **Cars that report a VIN** (most cars from about 2005 on). The first time Redline sees a VIN it doesn't know, it asks **Which car is this?** Pick the car, or add it. After that the car is selected automatically every time, whatever was selected before.
- **Cars that don't report a VIN** (most older cars). Redline remembers which sensors each car has, and that list is different for almost every engine. If the car you connect matches a different saved car than the one selected, Redline switches to it. If it matches none, or more than one, it asks.
- **A car you've never connected** is taken to be whichever car is selected.
- **Not now** on the question carries on with the selected car and asks again next time.

Choosing a different car at the top of the dashboard while connected tells Redline "this is the car I'm plugged into": the drive being recorded moves to that car. To look at another car's dashboard without changing anything, disconnect first.

If a car gets linked to the wrong VIN, open it under More › Vehicles and tap **Forget** next to the VIN. Redline will ask again the next time that car is connected.

## Fields

| Field | Default | Used for |
|---|---|---|
| **Name** | My car | Shown in the profile list, the Tasker broadcast and HTTP uploads |
| **Fuel** | Gasoline | Air/fuel ratio and fuel flow. Gasoline (stoich 14.7), Diesel (14.5) or E85 (9.8) |
| **Turbo or supercharged** | Off | Whether boost goes on the [Auto dashboard](Dashboards.md#the-auto-dashboard), and whether [boost is estimated](Calculated-Values.md#estimated-boost) when the car has no pressure sensor |
| **Battery voltage correction** | 0 V | Added to the voltage the adapter reports. Adapters measure at the diagnostic port and read low, by a few tenths of a volt to a full volt depending on the car. Measure across the battery with a multimeter while Redline is showing a reading, and enter the multimeter figure minus Redline's. |
| **Engine (L)** | 2.0 | Estimating airflow on cars without a MAF sensor, and through it fuel flow, economy, range and power |
| **VE %** (volumetric efficiency) | 85 | The same airflow estimate. Only used when the car has no MAF sensor |
| **Tank (L)** | 60 | [Range](Calculated-Values.md#range) on the remaining fuel |
| **Weight (kg)** | 1500 | The [road dyno](Performance.md#road-dyno) and [expected fuel use](Terrain-and-Fuel.md). Include the driver and fuel |
| **Drag Cd·A (m²)** | 0.65 | Air resistance, for the road dyno and expected fuel use |
| **Rolling resist.** | 0.015 | Tyre losses, for the road dyno and expected fuel use. 0.012–0.015 suits car tyres on tarmac |
| Fuel model calibration | ×1.00 | Set by **Use as baseline** in the drive viewer. Shown in the editor once set, with a **Reset** button. See [Calibrating to your car](Terrain-and-Fuel.md#calibrating-to-your-car) |

Figures are always entered in litres, kilograms and square metres, whatever your display units.

## Do I need to fill it in?

Not if you picked your car from the list. This section is for cars entered by hand.

If your car has a MAF sensor (look for *Mass air flow* in Live data), you only need **Tank** for range and **Fuel** if it isn't petrol. Engine size and VE aren't used.

If your car has no MAF sensor (many turbo cars, and most cars from some makers), set **Engine** correctly. Fuel flow, economy and power are directly proportional to it.

Weight, drag area and rolling resistance only matter for the road dyno and expected fuel use.

## Finding the numbers

- **Engine size**: in the owner's manual or on the registration document, often in cc (1998 cc = 2.0 L).
- **Tank size**: in the owner's manual.
- **Weight**: the kerb weight from the manual or registration, plus about 75 kg for the driver and 30–50 kg for fuel.
- **Drag area**: search for your model's drag coefficient (Cd) and frontal area, and multiply them. If you can't find them, 0.6–0.7 suits most sedans and hatchbacks, 0.75–0.9 small SUVs, and 0.9–1.2 large SUVs, vans and pickups.
- **VE**: 80–85 % suits most naturally aspirated engines. To fine-tune it, compare the trip fuel used with a brim-to-brim fill-up: if Redline says 9 L and the pump took 10 L, raise VE by about 10%.
