# Heavy-duty trucks (J1939)

Heavy-duty diesel trucks, buses and a lot of equipment use SAE J1939 instead of OBD-II. It runs on 29-bit CAN at 250 kbaud, usually through a round 9-pin Deutsch connector (you'll need a 9-pin to OBD-II adapter cable) or, on newer trucks, an OBD-style connector.

J1939 works differently: there's nothing to request. The engine and other ECUs broadcast their data continuously as *parameter groups* (PGNs), and Redline listens.

## Connecting

Redline finds J1939 automatically: if no OBD-II protocol answers, it listens for J1939 traffic and switches over if it hears at least a few valid frames. To skip the OBD-II search, set **Protocol** to *SAE J1939* in More › Settings › Connection.

The status then shows *Heavy-duty J1939 vehicle*.

## Live data

J1939 values are mapped onto the same keys as OBD-II PIDs, so your existing dashboards work on a truck without changes.

| PGN | Name | Values |
|---|---|---|
| F004 | EEC1 | Engine speed, actual and demanded torque % |
| F003 | EEC2 | Accelerator pedal position, engine load |
| FEF1 | CCVS | Wheel-based vehicle speed |
| FEEE | ET1 | Coolant temperature, oil temperature |
| FEEF | EFL/P1 | Oil pressure (`j1939.oilpress`) |
| FEF6 | IC1 | Boost pressure, intake manifold temperature |
| FEF2 | LFE | Fuel rate |
| FEF5 | AMB | Barometric pressure, ambient temperature |
| FEF7 | VEP1 | Battery voltage |
| FEFC | DD | Fuel level |
| FEE5 | HOURS | Engine hours |

Calculated values that depend on these (fuel economy, trip fuel, range) work too.

## Fault codes

The Diagnose tab shows **Active faults (J1939 DM1)**. Each fault has an SPN (*suspect parameter number*, what's affected) and an FMI (*failure mode identifier*, what kind of fault), for example *SPN 110 FMI 0*: Engine coolant temperature, above normal (most severe). Redline describes common SPNs (engine, fuel, injectors, DPF, SCR and DEF) and the standard FMIs; other SPNs are shown by number. When several faults are active, the truck sends them as a multi-packet (BAM) transfer, which is reassembled automatically.

## What doesn't work on J1939

- Clearing codes (that needs DM3/DM11 requests, which aren't implemented yet)
- Readiness, freeze frame, Mode 06 and the all-module scan (OBD-II features)
- VIN (J1939 has its own VIN message, not read yet)

## Try it with the simulator

**Simulator · J1939** is a diesel truck broadcasting engine, speed, temperature, pressure, fuel and voltage messages, plus an active DM1 fault.
