# Diagnostics

The Diagnose tab reads the car's trouble codes and readiness as soon as you open it while connected. **Rescan** reads them again.

## Check engine light

The top card says whether the check engine light (MIL) is on and how many codes are stored, as reported by the engine ECU (PID 0101).

## Trouble codes

Codes from every emissions-related ECU (engine, transmission, and any others that answer) are listed with a plain-English description and these labels:

| Label | Meaning |
|---|---|
| **Stored** | The fault was confirmed. It turned the check engine light on, or would have. (Mode 03) |
| **Pending** | Seen once. It becomes stored if the same fault happens again on the next drive. (Mode 07) |
| **Permanent** | Can't be cleared with a scan tool. The ECU removes it itself once the related self-test passes again. This stops people clearing codes just before an inspection. (Mode 0A, CAN cars from about 2010) |
| **Powertrain / Chassis / Body / Network** | The system the code belongs to (the P, C, B or U in the code) |
| **ECU 7E8** | Which control unit reported it (7E8 is normally the engine, 7E9 the transmission) |

### Reading a code

A code like **P0301** reads as: **P** powertrain, **0** generic (the same meaning on every car), **3** ignition system or misfire, **01** cylinder 1. A second digit of **1** (P1xxx) means a manufacturer-specific code; the description Redline gives for those is only the general area, so look the code up for your make.

Redline has specific descriptions for the most common generic codes. For the rest, it describes the area the code belongs to.

### Clearing codes

**Clear codes** sends Mode 04 to every emissions ECU. This:

- turns off the check engine light,
- erases stored and pending codes and the freeze frame,
- resets all readiness monitors to *Not ready*.

Have the ignition on and the engine off; many ECUs refuse to clear while the engine runs. If the fault is still there, the code comes back, sometimes immediately, sometimes after a drive or two.

Don't clear codes just before an emissions inspection. The monitors need several drives to become ready again, and most inspections fail a car with too many monitors not ready.

## Emissions readiness

Readiness monitors are self-tests the engine ECU runs during normal driving: catalyst, oxygen sensors, EVAP system, EGR and so on (diesels have a different set). Each shows **Ready** (the test has run since codes were last cleared) or **Not ready**. Only monitors your car supports are listed.

Monitors show *Not ready* after codes are cleared or the battery is disconnected, until the car has completed its self-tests. That usually takes a few days of mixed driving; some monitors (EVAP especially) need specific conditions such as a cold start or a certain fuel level.

## Freeze frame

When a stored code turns on the check engine light, the ECU saves a snapshot of sensor values at that moment: RPM, speed, coolant temperature, load, fuel trims and so on. **Read freeze frame** fetches it, along with the code that triggered it. It's useful for working out the conditions a fault happens in: cold engine, high load, idle.

## Vehicle and adapter

- **VIN**: the vehicle identification number, if the car reports it (Mode 09). Most cars from about 2005 do.
- **Calibration**: calibration IDs, the software part numbers of the ECU's programming. Useful when checking for software updates at a dealer.
- **ECU names**: on cars that report them.
- **Protocol** and **Control units**: what the connection settled on, and which ECUs answered.
- **Adapter**: the chip and version. A clone adapter is pointed out here.

## More

The [Advanced diagnostics](Advanced-Diagnostics.md) sections lower down the same tab read codes from every module in the car, the raw self-test results behind readiness, and calibration checksums.
