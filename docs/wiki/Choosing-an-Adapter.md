# Choosing an adapter

Redline works with adapters that speak the ELM327 command set. That covers nearly every consumer OBD adapter: genuine ELM327 chips, OBDLink and other STN-based adapters, and the many clones built on PIC18 microcontrollers.

## Connection types

| Type | Pairing | Notes |
|---|---|---|
| **Bluetooth Classic** (SPP) | Pair in Android settings first, PIN usually `1234` or `0000` | The most common type. Works on every Android phone. |
| **Bluetooth LE** | None; found by scanning in the app | Needed for iPhone-compatible adapters. Works on Android too. |
| **Wi-Fi** | Join the adapter's Wi-Fi network | Usually at `192.168.0.10`, port `35000`. Your phone loses mobile data while connected unless Android keeps both. |

## Adapters known to work

- **OBDLink** MX+, LX, CX and EX (STN chips). The best choice if you want the CAN bus monitor or fast logging: STN chips are much faster and have bigger buffers.
- **Vgate** iCar 2 (Classic), iCar Pro (Classic, BLE and Wi-Fi versions).
- **vLinker** MC+, FS, FD and BM+ (Classic and BLE).
- **Veepeak** Mini, OBDCheck BLE and BLE+.
- **Konnwei** KW902 and similar.
- Generic "ELM327 v1.5" and "v2.1" clones, blue or clear plastic. They usually work for live data and codes; some are slow or drop data on a busy CAN bus.
- DIY ESP32 or nRF52 bridges using the Nordic UART service.

If yours isn't listed, try it anyway. Redline recognises the common BLE layouts by their service IDs and otherwise looks for any service with a matching pair of characteristics, so most unknown BLE adapters work too.

## Scan tools that won't work

Some Bluetooth dongles are really the wireless half of a brand's own scan tool and only talk to that brand's app. **XTOOL** (Anyscan A30M, A30, D-series), **Launch** (ThinkDiag, Golo, X431 dongles), **Autel** (MaxiAP), **ThinkCar** and the **OBDeleven 3** all fall into this group, as do most "bidirectional" or "all-system" dongles sold with a subscription app. They use their own protocols and don't answer ELM327 commands, so Redline can't use them, and neither can Torque Pro, Car Scanner or OBD Fusion.

If you try one, Redline connects over Bluetooth and then reports that the adapter isn't answering. Nothing is sent to the car.

These tools are still worth keeping. Service resets, actuator tests and coding on body modules are things generic OBD-II can't do. Use the scan tool's own app for that work, and a cheap ELM327 adapter for Redline's logging, dashboards and drive analysis.

## About clones

Most cheap adapters are clones of the ELM327. They report a version (usually v1.5 or v2.1) that the real ELM327 never had, and they vary a lot in quality. Redline spots them and adjusts:

- If a clone refuses the normal Bluetooth connection, it tries an insecure connection, then a direct RFCOMM channel.
- It tests multi-PID requests and the response-count shortcut with real requests at connect time, and only uses them if the answers decode correctly.
- **Slow adapter mode** (More › Settings › Connection) doubles every timeout for clones that answer slowly.

The Diagnose tab shows "This looks like a clone ELM327" when it detects one. That's not an error; it's just a hint for troubleshooting.

## Which cars need what

Every adapter in the list above supports every OBD-II protocol. What matters is the car:

| Protocol | Typical cars |
|---|---|
| CAN 11-bit 500 kbaud | Almost every car sold in the US from 2008 and in Europe from the mid-2000s |
| CAN 29-bit 500 kbaud | Some GM, Mazda and other makes |
| ISO 9141-2 (K-line) | Many European and Asian cars from 1996 to the mid-2000s |
| ISO 14230 KWP2000 (K-line) | Same era as ISO 9141-2 |
| SAE J1850 PWM | Ford, 1996–2003 |
| SAE J1850 VPW | GM and Chrysler, 1996–2007 |
| SAE J1939 | Heavy-duty diesel trucks and buses (needs a 9-pin Deutsch cable) |

Some features only work on CAN cars: the all-module scan, Mode 06 test results, the CAN bus monitor and DBC signals.

## What to buy

If you're buying one now, an OBDLink (MX+ for Classic or CX for BLE) or a vLinker is worth the extra money over a no-name clone. They connect reliably, are noticeably faster, and work well with the CAN bus monitor. For codes and basic gauges, a decent clone like the Vgate iCar 2 is fine.

Avoid leaving any adapter plugged in for weeks without driving. Most draw a little power all the time, and some cheap ones never sleep.
