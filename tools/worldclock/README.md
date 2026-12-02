# World clock city table

`app/src/main/assets/worldclock_cities.tsv` gives each band city code (`C1`–`C325`) a time zone and an English name. The band itself only receives the code; the app uses the zone for the "+N hours" label and the name in the city list.

The table is built from public data:

- [GeoNames](https://www.geonames.org/) `cities500` for city names and time zones, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- The [IANA tz database](https://www.iana.org/time-zones) `zone.tab` (public domain) for regions and countries, and to check every zone ID.

`codes.tsv` lists each code with its source: `geonames:<id>` (a GeoNames place; the name column, when set, overrides its name) or `tz:<zone id>` (with the name in the name column).

To rebuild after editing `codes.tsv`:

```
curl -fLO https://download.geonames.org/export/dump/cities500.zip && unzip cities500.zip
curl -fLO https://raw.githubusercontent.com/eggert/tz/main/zone.tab
python3 tools/worldclock/build.py cities500.txt zone.tab > app/src/main/assets/worldclock_cities.tsv
```
