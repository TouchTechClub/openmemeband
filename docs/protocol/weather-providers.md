# Weather providers

The band only shows the weather the phone sends it ([spec-weather-music-schedule.md](spec-weather-music-schedule.md) §1). Any provider works, as long as the phone converts its data into the band's units and condition codes.

## The band never sees a provider name

- No weather message has a source or provider field. The metadata message has exactly four strings and one bool: publication time, city name, location name, location key and `isCurrentLocation`.
- None of the current, forecast, alert, location or sunrise messages has a source field either.
- So the band can't show "Weather by X", whichever provider the phone uses. Attribution belongs in the phone app.

## What the band needs from a provider

| Band field | What to convert |
|---|---|
| Condition code | The band's own 0–33 code table (§1.7 of the weather spec). Map the provider's codes onto it. |
| Temperature | Integer °C. The band converts to °F itself when the weather pref says so. |
| Wind | Beaufort force 0–12, plus the direction in degrees as a string. |
| UV | Integer UV index. |
| AQI | An AQI number plus a category label string. |
| Pressure | Pascals (hPa × 100). |
| Daily forecast | Up to 7 days: day and night condition, max and min temperature, sunrise and sunset. |
| Hourly forecast | Up to 23 hours: condition and temperature. |

## What OpenMemeBand uses

- **Forecast, current conditions and AQI:** Open-Meteo (no key, no account), with its CAMS-based AQI. The app sends only the place's coordinates.
- **City search:** Open-Meteo's geocoder. The app sends only the typed text.
- **"Use my location" and "Current location" (follow mode):** Android's own coarse location and `android.location.Geocoder`. Coordinates are rounded to 2 decimals (about 1 km) before they are saved, geocoded or sent. Follow mode marks the band entry with `isCurrentLocation`.
- **Location list:** the current location plus up to 4 saved cities (see §1.6 of the weather spec for why 5 is the planning limit).
