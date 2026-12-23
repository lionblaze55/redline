#!/usr/bin/env python3
"""Builds app/src/main/assets/vehicles.bin, the list behind the year/make/model picker.

The file is gzipped tab-separated text. It isn't called .gz because some Android build tools
unpack or rename .gz assets.

Input is the EPA's vehicles.csv (public domain), from
https://www.fueleconomy.gov/feg/epadata/vehicles.csv.zip:

    python3 tools/build_vehicle_db.py path/to/vehicles.csv

Run it again with a newer download to add newer model years. One line per distinct
year / make / model / engine / transmission, tab-separated:

    year  make  model  litres  cylinders  fuel  forced  class  mpg  transmission

fuel:   G petrol, P petrol (premium recommended), D diesel, E E85 (cars that only run on it)
forced: N naturally aspirated, T turbo, S supercharged
class:  0-14, see CLASSES below; core/data/VehicleDb.kt turns it into weight and drag estimates
mpg:    EPA combined rating, US mpg

Electric, hydrogen and natural-gas vehicles are left out: Redline has nothing to calculate for them.
"""
import csv, gzip, io, sys
from pathlib import Path

CLASSES = [
    ("Two Seaters", 0), ("Minicompact", 1), ("Subcompact", 2), ("Compact", 3), ("Midsize Cars", 4), ("Large Cars", 5),
    ("Small Station", 6), ("Midsize Station", 7), ("Midsize-Large Station", 7), ("Small Pickup", 8), ("Standard Pickup", 9),
    ("Small Sport Utility", 10), ("Standard Sport Utility", 11), ("Minivan", 12), ("Vans", 13), ("Special Purpose", 14),
]
FUEL = {"Regular Gasoline": "G", "Premium Gasoline": "P", "Midgrade Gasoline": "G", "Diesel": "D", "E85": "E"}


def vclass(name: str, litres: float) -> int:
    for prefix, code in CLASSES:
        if name.startswith(prefix):
            return code
    if name.startswith("Sport Utility"):  # the pre-2013 name, before small/standard were split
        return 11 if litres >= 4.0 else 10
    return 4


def main() -> None:
    src = Path(sys.argv[1])
    out = Path(__file__).resolve().parent.parent / "app/src/main/assets/vehicles.bin"
    rows = {}
    with open(src, newline="", encoding="utf-8", errors="replace") as f:
        for r in csv.DictReader(f):
            fuel = FUEL.get(r["fuelType1"])
            try:
                litres, cyl, mpg, year = float(r["displ"]), int(float(r["cylinders"])), int(float(r["comb08"])), int(r["year"])
            except ValueError:
                continue
            if fuel is None or litres <= 0 or mpg <= 0:
                continue
            forced = "T" if r["tCharger"] in ("T", "TRUE") else "S" if r["sCharger"] in ("S", "TRUE") else "N"
            clean = lambda s: " ".join(s.replace("\t", " ").split())
            key = (year, clean(r["make"]), clean(r["model"]), f"{litres:g}", cyl, fuel, forced, clean(r["trany"]))
            rows.setdefault(key, []).append((mpg, vclass(r["VClass"], litres)))
    lines = []
    for (year, make, model, litres, cyl, fuel, forced, trans), v in sorted(rows.items(), key=lambda kv: (-kv[0][0],) + kv[0][1:]):
        mpg = sorted(m for m, _ in v)[len(v) // 2]
        lines.append(f"{year}\t{make}\t{model}\t{litres}\t{cyl}\t{fuel}\t{forced}\t{v[0][1]}\t{mpg}\t{trans}")
    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf, mode="wb", mtime=0, compresslevel=9) as g:  # mtime=0: same input, same bytes
        g.write(("\n".join(lines) + "\n").encode("utf-8"))
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(buf.getvalue())
    years = sorted({k[0] for k in rows})
    print(f"{len(lines)} vehicles, model years {years[0]}-{years[-1]}, {len(buf.getvalue()) / 1024:.0f} KB -> {out}")


if __name__ == "__main__":
    main()
