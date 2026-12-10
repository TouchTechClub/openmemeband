// Live values a face can show. `code` is the 2-byte source ID stored in widget records (docs/protocol/spec-face-rpk-formats.md §1.3).

export interface DataSource {
  /** Name used in `data-omb="…"`. */
  name: string
  code: string
  label: string
  min: number
  max: number
  /** Digits a number shows by default (the widest value). */
  digits: number
  /** Seen working on a real Band 10. Others build fine but haven't been checked on a band yet. */
  checked: boolean
  note?: string
}

const S = (name: string, code: string, label: string, min: number, max: number, digits: number, checked: boolean, note?: string): DataSource =>
  ({ name, code, label, min, max, digits, checked, note })

export const SOURCES: DataSource[] = [
  S('hour', '0811', 'Hour', 0, 23, 2, true, 'Follows the band\'s 12/24-hour setting: in 12-hour mode 19:00 gives 7 (and 00:00 gives 12). Combine with amPm for anything that needs the 24-hour position.'),
  S('minute', '1011', 'Minute', 0, 59, 2, true),
  S('hourTens', '0A11', 'Tens digit of the hour', 0, 2, 1, true, 'Lets a face draw the two hour digits separately (10 + 3 images instead of 24 frames).'),
  S('hourOnes', '0911', 'Ones digit of the hour', 0, 9, 1, true),
  S('minuteTens', '1211', 'Tens digit of the minute', 0, 5, 1, true),
  S('minuteOnes', '1111', 'Ones digit of the minute', 0, 9, 1, true),
  S('second', '1811', 'Second', 0, 59, 2, true, 'Redraws every second while the screen is on (seen with a second hand).'),
  S('amPm', '1013', 'AM (0) or PM (1)', 0, 1, 1, true),
  S('day', '1812', 'Day of the month', 1, 31, 2, true),
  S('weekday', '2012', 'Weekday, Sunday = 0', 0, 6, 1, true),
  S('month', '1012', 'Month, January = 1', 1, 12, 2, true),
  S('year', '0812', 'Year', 2000, 2099, 4, false),
  S('battery', '0841', 'Battery percent', 0, 100, 3, true),
  S('steps', '0821', 'Steps today', 0, 99999, 5, true),
  S('stepPercent', '1021', 'Step goal percent', 0, 100, 3, false),
  S('calories', '0823', 'Active calories today', 0, 9999, 4, true),
  S('caloriePercent', '1023', 'Calorie goal percent', 0, 100, 3, false),
  S('heartRate', '0822', 'Heart rate (bpm)', 0, 220, 3, true),
  S('heartRateZone', '1022', 'Heart-rate zone 1–5', 1, 5, 1, false),
  S('stress', '0826', 'Stress 0–100', 0, 100, 3, false),
  S('standCount', '0824', 'Stand count', 0, 24, 2, false),
  S('sleepHours', '0828', 'Hours slept last night', 0, 24, 2, true, 'Whole hours (7 after a 7 h 53 min night), not a 0–100 score.'),
  S('temperature', '2031', 'Temperature °C', -40, 60, 3, true, 'Can be negative; numbers draw a minus sign.'),
  S('weather', '3031', 'Weather condition code', 0, 301, 3, true, 'See WEATHER below; use frames with data-omb-when.'),
  S('bluetooth', '2041', 'Phone connected (1) or not (0)', 0, 1, 1, false),
  S('dnd', '1841', 'Do Not Disturb on (1) or off (0)', 0, 1, 1, false, 'On a Band 10 it stayed 0 with Do Not Disturb on (checked 2026-12-10), so don\'t rely on it.'),
  S('locked', '3041', 'Screen locked (1) or not (0)', 0, 1, 1, false),
  // Those marked true were seen working on a band (2026-12-07). Sleep score, feels-like and chance of
  // rain aren't listed: on a Band 10 they always read 0, since nothing sends them to the band.
  S('hour12', '2811', 'Hour on a 12-hour clock, whatever the band\'s setting', 1, 12, 2, true),
  S('is24h', '1813', 'The band shows 24-hour time (1) or 12-hour (0)', 0, 1, 1, true),
  S('secondTens', '1A11', 'Tens digit of the second', 0, 5, 1, false),
  S('secondOnes', '1911', 'Ones digit of the second', 0, 9, 1, false),
  S('dayTens', '1A12', 'Tens digit of the day', 0, 3, 1, false),
  S('dayOnes', '1912', 'Ones digit of the day', 0, 9, 1, false),
  S('stepGoal', '2021', 'Step goal', 0, 99999, 5, true),
  S('calorieGoal', '1823', 'Calorie goal', 0, 9999, 4, false),
  S('standPercent', '1024', 'Stand goal percent', 0, 100, 3, true),
  S('exerciseMinutes', '0829', 'Exercise minutes today', 0, 999, 3, false),
  S('exercisePercent', '1029', 'Exercise goal percent', 0, 100, 3, false),
  S('spo2', '0825', 'Blood oxygen percent', 0, 100, 3, false, 'With no reading yet the band draws the minus glyph in every digit ("--").'),
  S('heartRateMin', '1822', 'Lowest heart rate today', 0, 220, 3, true),
  S('heartRateMax', '2022', 'Highest heart rate today', 0, 220, 3, true),
  S('temperatureF', 'D031', 'Temperature °F', -40, 140, 3, false),
  S('humidity', '2831', 'Humidity percent', 0, 100, 3, true),
  S('uv', '7831', 'UV index', 0, 15, 2, true),
  S('aqi', '5031', 'Air quality index', 0, 500, 3, false),
  S('tempMax', '1832', 'Today\'s high °C', -40, 60, 3, false),
  S('tempMin', '2032', 'Today\'s low °C', -40, 60, 3, false),
  S('sunriseHour', 'B031', 'Sunrise hour', 0, 23, 2, false),
  S('sunriseMinute', 'B831', 'Sunrise minute', 0, 59, 2, false),
  S('sunsetHour', 'C031', 'Sunset hour', 0, 23, 2, true),
  S('sunsetMinute', 'C831', 'Sunset minute', 0, 59, 2, true),
  S('charging', '1041', 'Charging (1) or not (0)', 0, 1, 1, true),
  S('alarmHour', '0851', 'Next alarm hour', 0, 23, 2, true),
  S('alarmMinute', '1051', 'Next alarm minute', 0, 59, 2, true),
  S('worldHour', '0814', 'World clock hour', 0, 23, 2, true),
  S('worldMinute', '1014', 'World clock minute', 0, 59, 2, true),
]

export const SOURCE_BY_NAME = new Map(SOURCES.map((s) => [s.name, s]))
export const SOURCE_BY_CODE = new Map(SOURCES.map((s) => [s.code, s]))

/** Weather condition codes the band sends. */
export const WEATHER: Record<number, string> = {
  0: 'Clear', 1: 'Cloudy', 2: 'Overcast', 3: 'Shower', 4: 'Thundershower', 5: 'Thundershower with hail', 6: 'Sleet',
  7: 'Light rain', 8: 'Moderate rain', 9: 'Heavy rain', 10: 'Storm', 11: 'Heavy storm', 12: 'Severe storm', 13: 'Snow flurry',
  14: 'Light snow', 15: 'Moderate snow', 16: 'Heavy snow', 17: 'Snowstorm', 18: 'Foggy', 19: 'Ice rain', 20: 'Duststorm',
  21: 'Light to moderate rain', 22: 'Moderate to heavy rain', 23: 'Heavy rain to storm', 24: 'Storm to heavy storm',
  25: 'Heavy to severe storm', 26: 'Light to moderate snow', 27: 'Moderate to heavy snow', 28: 'Heavy snow to snowstorm',
  29: 'Dust', 30: 'Sand', 31: 'Sandstorm', 32: 'Dense fog', 33: 'Snow', 49: 'Severe fog', 53: 'Haze', 54: 'Moderate haze',
  55: 'Heavy haze', 56: 'Severe haze', 57: 'Heavy fog', 58: 'Super severe fog', 99: 'No data', 301: 'Rain',
}

/** Values a source can take, for frames (image lists). Weather uses its real code list. */
export function sourceValues(source: DataSource): number[] {
  if (source.name === 'weather') return Object.keys(WEATHER).map(Number)
  const out: number[] = []
  for (let v = source.min; v <= source.max; v++) out.push(v)
  return out
}

/** What a preview pretends the band reports. */
export interface Simulation {
  /** Local time, ISO without zone. */
  time: string
  /** The band's 12/24-hour setting. */
  hour12: boolean
  battery: number
  steps: number
  stepGoal: number
  calories: number
  calorieGoal: number
  heartRate: number
  heartRateZone: number
  stress: number
  standCount: number
  sleepHours: number
  temperature: number
  weather: number
  bluetooth: boolean
  dnd: boolean
  locked: boolean
  /** Values for the less common sources (spo2, uv, sunriseHour…); missing ones use EXTRA_DEFAULTS. */
  other?: Record<string, number>
  /** Which option every editable slot shows (0 = each slot's default; past a slot's last option, its last). */
  slotOption?: number
}

/** Preview values for sources the Simulation has no field for. */
export const EXTRA_DEFAULTS: Record<string, number> = {
  stepGoal: 10000, calorieGoal: 600, standPercent: 67, exerciseMinutes: 24, exercisePercent: 80, spo2: 97,
  heartRateMin: 52, heartRateMax: 131, temperatureF: 75, humidity: 58, uv: 6, aqi: 42,
  tempMax: 29, tempMin: 18, sunriseHour: 5, sunriseMinute: 47, sunsetHour: 19, sunsetMinute: 12, charging: 0,
  alarmHour: 7, alarmMinute: 30, worldHour: 15, worldMinute: 8,
}

export const DEFAULT_SIMULATION: Simulation = {
  time: '2026-07-14T10:08:00', hour12: false, battery: 82, steps: 7645, stepGoal: 10000, calories: 263, calorieGoal: 600,
  heartRate: 68, heartRateZone: 2, stress: 31, standCount: 8, sleepHours: 7, temperature: 24, weather: 0,
  bluetooth: true, dnd: false, locked: false,
}

export function sourceValue(name: string, s: Simulation): number {
  const d = new Date(s.time)
  const h = d.getHours()
  switch (name) {
    case 'hour': return s.hour12 ? (h % 12 === 0 ? 12 : h % 12) : h
    case 'minute': return d.getMinutes()
    case 'hourTens': return Math.floor(sourceValue('hour', s) / 10)
    case 'hourOnes': return sourceValue('hour', s) % 10
    case 'minuteTens': return Math.floor(d.getMinutes() / 10)
    case 'minuteOnes': return d.getMinutes() % 10
    case 'second': return d.getSeconds()
    case 'amPm': return h >= 12 ? 1 : 0
    case 'day': return d.getDate()
    case 'weekday': return d.getDay()
    case 'month': return d.getMonth() + 1
    case 'year': return d.getFullYear()
    case 'battery': return s.battery
    case 'steps': return s.steps
    case 'stepPercent': return Math.min(100, Math.round((s.steps / Math.max(1, s.stepGoal)) * 100))
    case 'calories': return s.calories
    case 'caloriePercent': return Math.min(100, Math.round((s.calories / Math.max(1, s.calorieGoal)) * 100))
    case 'heartRate': return s.heartRate
    case 'heartRateZone': return s.heartRateZone
    case 'stress': return s.stress
    case 'standCount': return s.standCount
    case 'sleepHours': return s.sleepHours
    case 'temperature': return s.temperature
    case 'weather': return s.weather
    case 'bluetooth': return Number(s.bluetooth)
    case 'dnd': return Number(s.dnd)
    case 'locked': return Number(s.locked)
    case 'hour12': return h % 12 === 0 ? 12 : h % 12
    case 'is24h': return s.hour12 ? 0 : 1
    case 'secondTens': return Math.floor(d.getSeconds() / 10)
    case 'secondOnes': return d.getSeconds() % 10
    case 'dayTens': return Math.floor(d.getDate() / 10)
    case 'dayOnes': return d.getDate() % 10
    case 'stepGoal': return s.other?.stepGoal ?? s.stepGoal
    case 'calorieGoal': return s.other?.calorieGoal ?? s.calorieGoal
  }
  return s.other?.[name] ?? EXTRA_DEFAULTS[name] ?? 0
}
