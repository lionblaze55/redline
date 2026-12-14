# Vehicle profiles

A profile holds the figures about your car that the ECU doesn't report but some calculations need. Find them under **More › Vehicles**. Tap a profile to make it the active one (marked with a green dot), tap **Edit** to change it, or **Add vehicle** to create another. When you're connected, a new profile picks up the car's VIN. Calculations always use the active profile.

## Fields

| Field | Default | Used for |
|---|---|---|
| **Name** | My car | Shown in the profile list, the Tasker broadcast and HTTP uploads |
| **Fuel** | Gasoline | Air/fuel ratio and fuel flow. Gasoline (stoich 14.7), Diesel (14.5) or E85 (9.8) |
| **Engine (L)** | 2.0 | Estimating airflow on cars without a MAF sensor, and through it fuel flow, economy, range and power |
| **VE %** (volumetric efficiency) | 85 | The same airflow estimate. Only used when the car has no MAF sensor |
| **Tank (L)** | 60 | [Range](Calculated-Values.md#range) on the remaining fuel |
| **Weight (kg)** | 1500 | The [road dyno](Performance.md#road-dyno) and [expected fuel use](Terrain-and-Fuel.md). Include the driver and fuel |
| **Drag Cd·A (m²)** | 0.65 | Air resistance, for the road dyno and expected fuel use |
| **Rolling resist.** | 0.015 | Tyre losses, for the road dyno and expected fuel use. 0.012–0.015 suits car tyres on tarmac |
| Fuel model calibration | ×1.00 | Set by **Use as baseline** in the drive viewer. Shown in the editor once set, with a **Reset** button. See [Calibrating to your car](Terrain-and-Fuel.md#calibrating-to-your-car) |

Figures are always entered in litres, kilograms and square metres, whatever your display units.

## Do I need to fill it in?

If your car has a MAF sensor (look for *Mass air flow* in Live data), you only need **Tank** for range and **Fuel** if it isn't petrol. Engine size and VE aren't used.

If your car has no MAF sensor (many turbo cars, and most cars from some makers), set **Engine** correctly. Fuel flow, economy and power are directly proportional to it.

Weight, drag area and rolling resistance only matter for the road dyno and expected fuel use.

## Finding the numbers

- **Engine size**: in the owner's manual or on the registration document, often in cc (1998 cc = 2.0 L).
- **Tank size**: in the owner's manual.
- **Weight**: the kerb weight from the manual or registration, plus about 75 kg for the driver and 30–50 kg for fuel.
- **Drag area**: search for your model's drag coefficient (Cd) and frontal area, and multiply them. If you can't find them, 0.6–0.7 suits most sedans and hatchbacks, 0.75–0.9 small SUVs, and 0.9–1.2 large SUVs, vans and pickups.
- **VE**: 80–85 % suits most naturally aspirated engines. To fine-tune it, compare the trip fuel used with a brim-to-brim fill-up: if Redline says 9 L and the pump took 10 L, raise VE by about 10%.
