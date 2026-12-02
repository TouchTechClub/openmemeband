#!/usr/bin/env python3
"""Builds app/src/main/assets/worldclock_cities.tsv from public data.

Each band city code (C1-C325) is listed in codes.tsv with its source:
  geonames:<id>  a GeoNames place: its name and time zone are used (name column overrides the name)
  tz:<zone id>   a zone from the IANA tz database, for regions and countries: the name column is used

Inputs (download first, see README.md):
  cities500.txt  https://download.geonames.org/export/dump/cities500.zip (CC BY 4.0)
  zone.tab       https://github.com/eggert/tz/blob/main/zone.tab (public domain)

Usage: python3 build.py <cities500.txt> <zone.tab> > ../../app/src/main/assets/worldclock_cities.tsv
"""
import csv
import os
import sys


def main(cities_path: str, zone_tab_path: str) -> None:
    here = os.path.dirname(os.path.abspath(__file__))
    with open(os.path.join(here, "codes.tsv"), encoding="utf-8") as f:
        codes = list(csv.DictReader(f, delimiter="\t"))

    wanted = {c["source"].split(":", 1)[1] for c in codes if c["source"].startswith("geonames:")}
    places = {}
    with open(cities_path, encoding="utf-8") as f:
        for row in csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            if row[0] in wanted:
                places[row[0]] = (row[1], row[17])  # name, IANA time zone

    zones = set()
    with open(zone_tab_path, encoding="utf-8") as f:
        for line in f:
            if not line.startswith("#"):
                zones.add(line.split("\t")[2].strip())

    out = []
    for c in codes:
        kind, ref = c["source"].split(":", 1)
        if kind == "geonames":
            if ref not in places:
                sys.exit(f"{c['code']}: GeoNames place {ref} not found")
            name, zone = places[ref]
            name = c["name"] or name
        elif kind == "tz":
            zone, name = ref, c["name"]
            if not name:
                sys.exit(f"{c['code']}: tz rows need a name")
        else:
            sys.exit(f"{c['code']}: unknown source {c['source']}")
        if zone not in zones:
            sys.exit(f"{c['code']}: zone {zone} is not in zone.tab")
        out.append((c["code"], zone, name))

    out.sort(key=lambda r: (r[2].casefold(), int(r[0][1:])))
    sys.stdout.write("code\tiana_zone\tenglish_name\n")
    for row in out:
        sys.stdout.write("\t".join(row) + "\n")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
