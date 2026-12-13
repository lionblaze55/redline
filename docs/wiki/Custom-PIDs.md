# Custom PIDs

The standard OBD-II PIDs cover engine basics. Car makers expose much more through their own requests: transmission temperature, boost targets, oil temperature on cars that don't report it as a standard PID, DPF soot load and so on. Custom PIDs let you read these.

Find them under **More › Custom PIDs**. Once added, a custom PID works like any other sensor: on dashboards, in Live data, in alerts and in drive logs.

## Adding one

Tap **Add** and fill in:

| Field | Example | Notes |
|---|---|---|
| **Name** | Transmission fluid temp | Shown in lists and spoken by alerts |
| **Short name** | ATF temp | Shown on gauges. Defaults to the first 10 characters of the name |
| **Request** | `221940` | The hex request: service then PID, no spaces needed. Here service 22 (manufacturer data), PID 1940 |
| **Header** | `7E1` | Optional. The CAN address to send to. Leave blank to use the engine ECU (7E0). 7E1 is usually the transmission |
| **Equation** | `A-40` | How to turn the reply bytes into a value. See below |
| **Min / Max** | 0 / 150 | The gauge range |
| **Unit** | °C | Shown as-is. Custom PIDs are never unit-converted, so enter the unit the equation produces |

**Test now** sends the request to the car straight away and shows the raw bytes and the result, so you can check the equation before saving.

Where do requests and equations come from? Owner forums, community PID lists for your make, and the Torque PID files people share. Redline doesn't ship any manufacturer PID lists.

## The equation language

Equations use the same syntax as Torque, so equations from shared lists work as they are.

### Reply bytes

The reply's data bytes, after the echoed service and PID, are **A**, **B**, **C** ... **Z**, then **AA**, **AB** and so on. For the request `221940`, a reply of `62 19 40 7A 03` gives A = 0x7A (122) and B = 0x03.

Use upper-case letters.

### Operators

From lowest to highest precedence:

| Operator | Meaning |
|---|---|
| `\|` | bitwise OR |
| `^` | bitwise XOR (not a power; use `pow`) |
| `&` | bitwise AND |
| `<<` `>>` | shift left, shift right |
| `+` `-` | add, subtract |
| `*` `/` `%` | multiply, divide, remainder |
| `-x` | negate |

Parentheses work as you'd expect. Division by zero gives no value rather than an error.

### Bit tests

`{A:7}` is bit 7 of A: 1 if it's set, 0 if not. Any expression works before the colon, for example `{A*256+B:12}`.

### Numbers

Decimal (`0.25`) or hex (`0x1F`).

### Functions

| Function | Result |
|---|---|
| `signed(x)` | x as an 8-bit signed number (200 becomes −56) |
| `signed16(x)`, `int16(x)` | x as a 16-bit signed number |
| `int32(x)` | x as a 32-bit signed number |
| `abs(x)` | absolute value |
| `min(x, y)`, `max(x, y)` | smaller, larger |
| `sqrt(x)` | square root |
| `pow(x, y)` | x to the power y |
| `round(x)`, `floor(x)`, `ceil(x)` | rounding |

### Examples

| What | Equation |
|---|---|
| One byte with a −40 offset (most temperatures) | `A-40` |
| Two bytes, big-endian | `A*256+B` |
| Two bytes, little-endian | `B*256+A` |
| Two bytes, signed, scaled by 0.1 | `signed16(A*256+B)/10` |
| Pressure in kPa to psi | `(A*256+B)*0.145` |
| A status flag in bit 3 of B | `{B:3}` |
| The upper four bits of A | `A>>4` |

## Importing and exporting

**Import CSV** reads a Torque-format CSV file (the format most shared PID lists use):

```
Name,ShortName,ModeAndPID,Equation,Min Value,Max Value,Units,Header
Transmission fluid temp,ATF temp,221940,A-40,0,150,°C,7E1
```

Extra columns, such as diagnostic start and stop commands, are ignored. Rows are skipped, with the reason shown, if:

- the request isn't valid hex,
- the equation refers to other sensors (`Val{...}`) or lookup tables, which Redline doesn't support yet,
- the equation doesn't parse.

**Export** saves all your custom PIDs to `redline-pids.csv` in the same format, so you can back them up or share them.

## Tips

- Try the request in the [adapter console](Troubleshooting.md#the-adapter-console) first: type `ATSH7E1` then `221940` and look at the reply.
- `NO DATA` usually means the ECU doesn't support that request, or it's on a different header.
- `7F 22 31` means "request out of range": the ECU understood the service but not that PID.
- `7F 22 33` means "security access denied". Some data needs a dealer tool to unlock.
- Custom PIDs are polled every second cycle, so put only the ones you need on screen.
