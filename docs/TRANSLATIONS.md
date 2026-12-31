# Translating OpenMemeBand

OpenMemeBand keeps its UI strings in standard Android XML files under `app/src/main/res/values/`, split by feature (`strings.xml`, `strings_today.xml`, `strings_trends.xml`, `strings_workouts.xml`, `strings_band.xml`, `strings_settings.xml`, etc.).

## How to add or update a language

1. **Create or edit the locale folder** under `app/src/main/res/values-<locale>/` (for example `values-es/`, `values-pt-rBR/`, `values-pl/`, `values-de/`, `values-fr/`, `values-it/`).
2. **Mirror the base file split** from `app/src/main/res/values/` 1-to-1 so diffs stay small and easy to review.
3. **Skip non-translatable strings**: do not copy any `<string ... translatable="false">` entry into locale folders.
4. **Register a new language**:
   - `localeFilters` in `app/build.gradle.kts` (using Android resource qualifier format, e.g. `"pt-rBR"`).
     Indonesian is the odd one out: Android's folder and filter use the old code (`values-in`, `"in"`), the tag is `id`.
   - `AppLocales.SUPPORTED` in `app/src/main/kotlin/club/touchtech/openmemeband/features/AppLocales.kt` (using BCP-47 format + native autonym, e.g. `AppLanguage("pt-BR", "Português (Brasil)")`).

   Then add its plural quantities to `REQUIRED_PLURALS` in `tools/l10n/check_strings.py`.
5. **Run the fast validator** (no Android SDK or Gradle needed):
   ```bash
   python3 tools/l10n/check_strings.py
   ```

## Formatting rules

- **Placeholders**: Keep every format specifier (`%1$s`, `%2$d`, etc.) intact. Positional indices let you reorder arguments naturally in your language. Literal percent signs inside formatted strings must be escaped as `%%` (for example `%1$d%%`).
- **Rich text**: A few strings in `strings_setup.xml` use escaped `&lt;b&gt;…&lt;/b&gt;` for bold spans. Keep the same tags balanced around the corresponding UI labels.
- **Apostrophes & quotes**: Use typographic apostrophes (`’`) or escape straight ones as `\'`. Android AAPT2 rejects unescaped straight `'`.
- **Plurals**: Include every CLDR plural quantity required by your language:
  - English, German, Dutch, Turkish, Greek, Hindi: `one`, `other`
  - Spanish, Portuguese, French, Italian: `one`, `other` (`many` optional)
  - Romanian: `one`, `few`, `other`
  - Polish, Ukrainian, Russian, Czech: `one`, `few`, `many`, `other`
  - Chinese, Japanese, Korean, Vietnamese, Thai, Indonesian: `other` only
- **`one` isn't always 1**: in French, Portuguese and Hindi it's also 0, and in Russian and Ukrainian also 21, 31 and so on. Keep the number in it (`%1$d`), even where English says just "Every minute".
- **Compact UI slots**: Keep bottom navigation tabs (`tab_today`, `tab_trends`, `tab_workouts`, `tab_band`), theme/unit pills (`settings_theme_*`, `settings_units_*`), and `band_off` short so they fit comfortably on small screens and at 1.3× font scale.

## Glossary & style

- **Keep untranslated**: `OpenMemeBand`, `OMB Dev`, `Mi Fitness`, `Health Connect`, `Facekit`, `GitHub`, `Open-Meteo`, `Google Maps`, `GPX`, `TCX`, `FIT`, `QR`, `SpO₂`, `VO₂ max`, `HRV`, `REM`, `HIIT`, `BLE`.
- **Names on the band**: the band shows our band apps as "Navigate" and "QR codes", in English whatever its language. Keep those names where a text sends people to the app on the band; the phone's own screen titles can be translated.
- **Tone**: Clear, calm, concise, plain language — match the short, direct voice of the English strings rather than stiff literal translations.
- **Consistent domain terms** across all files in a language:
  - *band* (fitness tracker / wearable)
  - *watch face* (clock face on the band)
  - *pairing* / *auth key* (Bluetooth pairing & authentication key)
  - *sync* (syncing data with the band)
  - *readiness* (daily readiness score)
  - *standing* (standing hours)
  - *nap* (daytime sleep)

### Simplified Chinese (zh-CN)

Terminology follows Xiaomi's Mi Fitness (小米运动健康) where it has an equivalent:
手环 (band), 表盘 (watch face), 运动 (workout), 睡眠 (sleep), 心率 (heart rate), 血氧 (blood oxygen),
压力 (stress), 站立 (standing), 活力指标 (vitality), 准备度 (readiness), 训练状态 (fitness state),
心率恢复 (heart-rate recovery), 不规则心律 (irregular heartbeat), 健康提醒 (health alerts).
Keep the band app names `Navigate` and `QR codes` in English, use full-width Chinese punctuation in sentences,
and keep a space between numbers and units as in the existing strings (e.g. `8 小时`, `5 公里`).

## Font coverage note

The bundled display font (`bricolage_grotesque.ttf`) and body font (`nunito.ttf`) cover the Latin-script languages, Vietnamese included. Nunito also covers Cyrillic, so Russian and Ukrainian body text uses it and only their display text falls back. Other scripts (Greek, Devanagari, Thai, Chinese, Japanese, Korean) fall back to Android's system fonts for both. When adding one, check line heights and balance on a device.

## PR checklist

- [ ] `python3 tools/l10n/check_strings.py` passes with 0 errors.
- [ ] All `<plurals>` include every required CLDR quantity for the language.
- [ ] Brand names and format placeholders are preserved.
- [ ] Tight UI labels (tabs, pills, hero figures) are kept concise.
