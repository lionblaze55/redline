# Advanced diagnostics

These sections sit below the basic diagnostics on the Diagnose tab. Each one reads on demand, because the requests pause live data for a few seconds to a minute.

## All-module scan

Standard OBD-II only covers emissions-related ECUs. The rest of the car (ABS, airbags, body control, instrument cluster, climate, transmission on some makes) has its own codes that a basic scanner never sees. **Scan all modules** looks for them.

How it works: for every diagnostic address from 700 to 7F7 (11-bit CAN), Redline sends a UDS *ReadDTCInformation* request (`19 02 FF`) and listens for an answer on the address + 8, which is the layout most makes use. If a module rejects UDS, it falls back to KWP2000 *ReadDTCByStatus* (`18 00 FF 00`). Modules that support it also report a name (UDS identifier F197). A full scan takes about a minute.

Each module found shows its request and response address, the protocol it spoke, and its codes. UDS codes look like **C0035-11**: the base code plus a *failure type* byte that says what kind of fault it is (here, 11 = circuit short to ground). Redline describes the common failure types.

Codes are labelled **Stored** (confirmed), **Pending** or **History** (was present at some point but isn't now).

**Clear** next to a module clears just that module (UDS `14 FF FF FF` or KWP `14 FF 00`). Some modules, airbag and ABS in particular, won't clear until the fault is repaired, or only clear with the manufacturer's own tool.

Limits:

- Needs an 11-bit CAN car (most cars from 2008 on).
- Makes that use a different address layout (not request + 8) won't show those modules.
- Descriptions of manufacturer codes are generic. The code and failure type are what to search for with your make.

## Self-test results (Mode 06)

Readiness tells you whether a self-test has run. Mode 06 tells you the actual numbers: each test's measured value with its minimum and maximum limits, and whether it passed.

The most useful results are usually:

- **Misfire counts per cylinder** (monitors A2–AD): misfires in the current or last drive, and the average over the last 10 drives. A cylinder with a high count, even with no code set yet, tells you where to look.
- **Catalyst efficiency** (monitor 21): how close the catalyst is to failing.
- **Oxygen sensor** response times and voltages.
- **EVAP** leak test results.

A result close to its limit is a fault in the making. Mode 06 is on CAN cars only; manufacturer-specific tests are listed by number.

## O2 sensor tests (Mode 05)

Older non-CAN cars report oxygen sensor tests through Mode 05 instead: rich/lean switching thresholds, switch times, and minimum and maximum voltages, each with limits. Redline shows this section instead of Mode 06 on K-line and J1850 cars.

## Emissions details (Mode 09)

- **Calibration checksums (CVN)**: a checksum of each ECU's software. Inspection programmes use it to detect modified (tuned) ECU software.
- **Monitor ratios** (in-use performance tracking): how often each emissions monitor actually completed compared to how often the driving conditions allowed it. Regulations expect roughly 0.1 or more for most monitors. A very low ratio means your driving rarely lets that test run, which is why some cars struggle to get a monitor ready.
