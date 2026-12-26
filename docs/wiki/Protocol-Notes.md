# Protocol notes

Notes on the protocols Redline speaks and the real-world quirks the code works around. Useful when reading `core/elm`, `core/obd` and `core/transport`.

## ELM327 commands used

| Command | Purpose | Where |
|---|---|---|
| `ATZ` | Reset. Sent twice if the first is missed (some BLE adapters drop the first command) | init |
| `ATE0` | Echo off. Sent twice; clones sometimes ignore the first after a reset | init |
| `ATL0` | No line feeds | init |
| `ATS0` | No spaces between bytes (fewer bytes to transfer). The parser copes if a clone ignores it | init |
| `ATH1` | Headers on, so replies show which ECU sent them | init |
| `ATAT0/1/2` | Adaptive timing level | init |
| `ATI`, `AT@1`, `STI` | Version, description, STN chip id (clone detection) | init |
| `ATRV` | Battery voltage | init, poll |
| `ATSPx`, `ATDPN` | Set protocol, read the detected protocol | init |
| `ATSHxxx` | Set the request header (7E0 physical, 7DF functional, module ids) | poll, scan |
| `ATCRAxxx` | Accept replies from one CAN id only | module scan |
| `ATFCSH`, `ATFCSD`, `ATFCSM1` | Custom ISO-TP flow control for multi-frame replies from modules | module scan |
| `ATST19` | Short reply timeout (about 100 ms) for scanning | module scan |
| `ATCAF0/1` | CAN auto-formatting off (raw frames) / on | monitoring, J1939 |
| `ATCF`, `ATCM` | Hardware CAN filter and mask | DBC listening |
| `ATMA` | Monitor all: stream bus traffic until interrupted | monitoring, J1939 |
| `ATAR` | Automatic receive filtering back on | after monitoring |

## Framing and timing

- A reply ends with the `>` prompt. Everything before it, minus echo and status lines, is the reply.
- Any byte sent while the adapter is busy (searching or monitoring) interrupts it; it prints `STOPPED` and a prompt. Redline uses a bare CR for that, then waits for the prompt before the next command.
- BLE notifications carry at most MTU − 3 bytes. Redline requests an MTU of 185 so long replies (VIN, code lists) arrive in fewer pieces, and writes in chunks of the negotiated size.
- K-line and J1850 cars get longer timeouts; **Slow adapter mode** doubles everything.

## The response-count shortcut

Appending a digit to a request (`010C1`) tells the adapter how many replies to expect, so it returns as soon as they arrive instead of waiting for its timeout. That can double the poll rate on CAN. It's only used for single-PID requests with replies that fit in one CAN frame, and only after a test request at connect time decodes correctly.

On K-line and J1850 cars it matters more: every request is a single PID, and the adapter's wait after each reply is most of the time a reading takes. Redline uses the shortcut there when exactly one computer answered at connect (with two, stopping after the first reply would lose the other). It times a request with and without the digit and writes both figures to the adapter log, so you can see what it gained. If the adapter doesn't support the digit and **Adaptive timing** is at its default, Redline tries `ATAT2` instead, keeps it only if three test requests in a row are answered, and logs the result.

Even so, such a car gives three or four readings a second in total, so Redline doesn't read every gauge in every cycle. Engine speed and airflow are read each time; two more on-screen sensors and one off-screen sensor take turns, and a sensor whose value is moving gets its turn sooner than one that's sitting still. The time per reading measured at connect is also written into the drive log, on the `# Protocol:` line of an exported CSV.

If the car's reply to "which sensors do you have" arrives cut short, Redline asks again up to three times. If it never gets a list, it asks for the common sensors one at a time and uses the ones that answer.

## Multi-PID requests

CAN ECUs accept up to six PIDs per Mode 01 request (`010C0D050B0F11`). The reply is one message with PID/data pairs, so splitting it needs each PID's data length (`Pids.LENGTHS`). PIDs with an unknown length are always requested alone. Some ECUs answer fewer PIDs than asked; Redline then lowers the batch size for the rest of the session.

## ISO-TP (multi-frame CAN replies)

Replies longer than 7 bytes are split: a first frame (`10 LL ...` with a 12-bit length), then consecutive frames (`21 ...`, `22 ...`), with the receiver sending a flow-control frame (`30 00 00`) after the first. The ELM327 sends flow control automatically for OBD requests; for the module scan Redline sets it up explicitly with `ATFCSH`/`ATFCSD`/`ATFCSM1`, because the reply comes from an id the adapter doesn't expect.

With headers off, the adapter prints multi-frame replies as a 3-digit length line followed by `0:`, `1:` ... indexed lines; `ResponseParser.parseNoHeaders` handles that too.

## Legacy protocols

ISO 9141-2, KWP2000 and J1850 replies look like `48 6B 10 41 0C 1A F8 2C`: three header bytes (priority, target, source), the data, then a checksum. KWP2000 can use a 4-byte header with a separate length byte. Long replies (VIN) arrive as several numbered messages, reassembled by sequence number.

## UDS and KWP2000 (module scan)

- UDS `19 02 FF`: report DTCs with any status. Reply `59 02 <mask> [DTC_HI DTC_MID DTC_LO STATUS] ...`. Status bit 3 = confirmed, bit 2 = pending.
- KWP2000 `18 00 FF 00`: read DTCs by status. Reply `58 <count> [DTC_HI DTC_LO STATUS] ...`.
- Negative response `7F <service> <code>`: 11 = service not supported (fall back to KWP), 31 = out of range, 33 = security access denied, 78 = response pending (wait; the real reply follows).
- UDS `22 F1 97`: read the system name.
- Clearing: UDS `14 FF FF FF`, KWP `14 FF 00`.

## Clone quirks seen in the wild

- Reporting version v1.5 or v2.1 (no genuine ELM327 used those).
- Ignoring `ATS0`, `ATE0` or `ATH1`, or needing them twice.
- Accepting `ATSH` or the response-count suffix and then returning nothing.
- Prefixing data with junk such as `<DATA ERROR`.
- Refusing secure Bluetooth sockets, or having a broken SDP record (needs the raw RFCOMM channel 1 fallback).
- Small buffers that overflow (`BUFFER FULL`) on a busy CAN bus in monitor mode.

When you find a new one, add the raw output to `ParserTest` before changing the parser.

## References

- ELM327 datasheet (Elm Electronics): the AT command set and output formats.
- SAE J1979 / ISO 15031-5: OBD-II services and PID definitions.
- ISO 15765-2: ISO-TP. ISO 15765-4: OBD on CAN.
- ISO 14229: UDS. ISO 14230: KWP2000.
- SAE J1939-71 (parameters) and J1939-73 (diagnostics).
- SAE J2012: trouble code definitions.
