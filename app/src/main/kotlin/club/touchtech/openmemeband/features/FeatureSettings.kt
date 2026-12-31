package club.touchtech.openmemeband.features

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.rules.AppOverride
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.GlobalRules
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.protocol.rules.QuietHours
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Where the weather comes from. */
data class WeatherPlace(val name: String, val latitude: Double, val longitude: Double)

data class FeatureState(
    val notificationsOn: Boolean = false,
    /** Packages whose notifications go to the band. Empty means none. */
    val allowedApps: Set<String> = emptySet(),
    val skipWhenScreenOn: Boolean = false,
    /** Clearing a notification on the band also clears it on the phone. */
    val dismissOnPhone: Boolean = true,
    /** An "Answer call" entry in the band's call quick replies; picking it answers the call. */
    val answerFromBand: Boolean = true,
    val callsOn: Boolean = false,
    /** Don't buzz the band for incoming calls while the phone screen is on and unlocked. */
    val skipCallsWhenScreenOn: Boolean = false,
    val findPhoneOn: Boolean = true,
    val silentSyncOn: Boolean = false,
    val musicOn: Boolean = true,
    val weatherOn: Boolean = false,
    /** Null until a place is chosen. In follow mode, the last place the phone was found in. */
    val weatherPlace: WeatherPlace? = null,
    /** The weather place follows the phone's rough location instead of staying put. */
    val weatherFollow: Boolean = false,
    val fahrenheit: Boolean = false,
    /** Metric (km, cm, kg) or imperial (mi, ft/in, lb) across the app. */
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    /** Google Maps directions go to the Navigate band app. */
    val navOn: Boolean = true,
    /** Navigate opens on the band by itself when directions start. */
    val navAutoOpen: Boolean = true,
    /** Distinct wrist vibration patterns for left/right/U-turn/arrival during navigation. */
    val navVibration: Boolean = true,
    /** Null until the user saves a profile; we never send defaults over what another app set. */
    val profile: UserProfile? = null,
    /** The language code last sent to a band, so it's re-sent only when the phone's changes or another band connects. */
    val bandLanguage: String? = null,
    /** The address of the band [bandLanguage] was sent to. */
    val bandLanguageFor: String? = null,
    /** When true, the band follows the app's per-app language override instead of the phone's system language. */
    val matchAppLanguageOnBand: Boolean = false,
    /** Upcoming calendar events go to the band. */
    val calendarOn: Boolean = false,
    /** The phone's starred contacts become the band's favourites. */
    val favouritesOn: Boolean = false,
    /** No notifications reach the band in this window (priority apps excepted). */
    val quietHours: QuietHours = QuietHours(),
    /** Hold notifications while the phone is in Do Not Disturb. */
    val followPhoneDnd: Boolean = false,
    /** Hold notifications Android marks as silent (low/min importance or ambient). Changed with [withSkipSilent]. */
    val skipSilentNotifications: Boolean = false,
    /** The rule all apps share. */
    val sharedRule: AppRule = AppRule(),
    /** What single apps have set for themselves, by package; everything else follows [sharedRule]. */
    val appRules: Map<String, AppOverride> = emptyMap(),
    /** App theme: follow the system, or always light / dark. */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Up to three daily goals shown on Today (the goal card and the dots under each day). */
    val dailyGoals: List<DailyGoal> = DailyGoal.DEFAULTS,
    /** The unit system the saved [GoalKind.DISTANCE] goal target was authored in (km or mi). */
    val distanceGoalUnit: UnitSystem = UnitSystem.METRIC,
    /** Steps, calories, standing and moving goals also go to the band (inside the saved profile). */
    val sendGoalsToBand: Boolean = true,
) {
    fun ruleFor(packageName: String): AppRule = (appRules[packageName] ?: AppOverride()).over(sharedRule)

    val globalRules: GlobalRules get() = GlobalRules(quietHours, followPhoneDnd, skipWhenScreenOn, skipSilentNotifications)

    /**
     * Turning this on switches silent channels off in every app, also ones a user had turned on the
     * last time it was on; turning it off brings back the state they had before.
     */
    fun withSkipSilent(on: Boolean): FeatureState {
        if (on == skipSilentNotifications) return this
        val rules = appRules.mapValues { (_, own) -> own.copy(channels = own.channels.copy(silentOn = emptySet())) }
        return copy(skipSilentNotifications = on, appRules = rules.filterValues { !it.isEmpty })
    }

    val unitPrefs: UnitPrefs get() = UnitPrefs(unitSystem, fahrenheit)

    /**
     * Switches the app's unit system and aligns temperature (°F/°C) when the system actually
     * changes. Reselecting the current system is a no-op so an independent °F/°C override stays
     * intact; saved daily goals are never rewritten.
     */
    fun withUnitSystem(next: UnitSystem): FeatureState {
        if (next == unitSystem) return this
        return copy(unitSystem = next, fahrenheit = next == UnitSystem.IMPERIAL)
    }
}

private val Context.featureStore: DataStore<Preferences> by preferencesDataStore(name = "features")

class FeatureSettings(private val context: Context) {

    val state: Flow<FeatureState> = context.featureStore.data.map(::read)

    suspend fun update(change: (FeatureState) -> FeatureState) {
        context.featureStore.edit { p ->
            val old = read(p)
            val new = change(old)
            p[NOTIFICATIONS] = new.notificationsOn
            p[ALLOWED] = new.allowedApps
            p[SKIP_SCREEN_ON] = new.skipWhenScreenOn
            p[DISMISS_ON_PHONE] = new.dismissOnPhone
            p[ANSWER_FROM_BAND] = new.answerFromBand
            p[CALLS] = new.callsOn
            p[SKIP_CALLS_SCREEN_ON] = new.skipCallsWhenScreenOn
            p[FIND_PHONE] = new.findPhoneOn
            p[SILENT] = new.silentSyncOn
            p[MUSIC] = new.musicOn
            p[WEATHER] = new.weatherOn
            if (new.weatherPlace != null) p[PLACE] = encodePlace(new.weatherPlace) else p.remove(PLACE)
            p[WEATHER_FOLLOW] = new.weatherFollow
            p[FAHRENHEIT] = new.fahrenheit
            p[UNIT_SYSTEM] = new.unitSystem.name
            p[NAV_ON] = new.navOn
            p[NAV_AUTO_OPEN] = new.navAutoOpen
            p[NAV_VIBRATION] = new.navVibration
            if (new.profile != null) p[PROFILE] = encodeProfile(new.profile) else p.remove(PROFILE)
            if (new.bandLanguage != null) p[BAND_LANGUAGE] = new.bandLanguage else p.remove(BAND_LANGUAGE)
            if (new.bandLanguageFor != null) p[BAND_LANGUAGE_FOR] = new.bandLanguageFor else p.remove(BAND_LANGUAGE_FOR)
            p[MATCH_APP_LANGUAGE_ON_BAND] = new.matchAppLanguageOnBand
            p[CALENDAR] = new.calendarOn
            p[FAVOURITES] = new.favouritesOn
            p[QUIET_ON] = new.quietHours.enabled
            p[QUIET_START] = new.quietHours.startMinute
            p[QUIET_END] = new.quietHours.endMinute
            p[FOLLOW_DND] = new.followPhoneDnd
            p[SKIP_SILENT] = new.skipSilentNotifications
            val shared = NotificationRules.encodeShared(new.sharedRule)
            if (shared.isNotEmpty()) p[SHARED_RULE] = shared else p.remove(SHARED_RULE)
            p[APP_RULES] = NotificationRules.encode(new.appRules)
            p[THEME_MODE] = new.themeMode.name
            p[DAILY_GOALS] = DailyGoal.encode(new.dailyGoals)
            p[DISTANCE_GOAL_UNIT] = new.distanceGoalUnit.name
            p[SEND_GOALS] = new.sendGoalsToBand
        }
    }

    private fun read(p: Preferences) = FeatureState(
        notificationsOn = p[NOTIFICATIONS] == true,
        allowedApps = p[ALLOWED].orEmpty(),
        skipWhenScreenOn = p[SKIP_SCREEN_ON] == true,
        dismissOnPhone = p[DISMISS_ON_PHONE] != false,
        answerFromBand = p[ANSWER_FROM_BAND] != false,
        callsOn = p[CALLS] == true,
        skipCallsWhenScreenOn = p[SKIP_CALLS_SCREEN_ON] == true,
        findPhoneOn = p[FIND_PHONE] != false,
        silentSyncOn = p[SILENT] == true,
        musicOn = p[MUSIC] != false,
        weatherOn = p[WEATHER] == true,
        weatherPlace = p[PLACE]?.let(::decodePlace),
        weatherFollow = p[WEATHER_FOLLOW] == true,
        fahrenheit = p[FAHRENHEIT] == true,
        unitSystem = UnitSystem.parse(p[UNIT_SYSTEM]),
        navOn = p[NAV_ON] != false,
        navAutoOpen = p[NAV_AUTO_OPEN] != false,
        navVibration = p[NAV_VIBRATION] != false,
        profile = p[PROFILE]?.let(::decodeProfile),
        bandLanguage = p[BAND_LANGUAGE],
        bandLanguageFor = p[BAND_LANGUAGE_FOR],
        matchAppLanguageOnBand = p[MATCH_APP_LANGUAGE_ON_BAND] == true,
        calendarOn = p[CALENDAR] == true,
        favouritesOn = p[FAVOURITES] == true,
        quietHours = QuietHours(p[QUIET_ON] == true, p[QUIET_START] ?: 22 * 60, p[QUIET_END] ?: 7 * 60),
        followPhoneDnd = p[FOLLOW_DND] == true,
        skipSilentNotifications = p[SKIP_SILENT] == true,
        sharedRule = NotificationRules.decodeShared(p[SHARED_RULE]),
        appRules = NotificationRules.decode(p[APP_RULES]),
        themeMode = p[THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        dailyGoals = p[DAILY_GOALS]?.let(DailyGoal::decode) ?: DailyGoal.DEFAULTS,
        distanceGoalUnit = UnitSystem.parse(p[DISTANCE_GOAL_UNIT]),
        sendGoalsToBand = p[SEND_GOALS] != false,
    )

    private fun encodeProfile(u: UserProfile) = listOf(
        u.heightCm, u.weightKg, u.birthday.toEpochDay(), u.sex, u.goalSteps, u.goalCalories, u.goalStandingHours, u.goalMovingMinutes,
        u.maxHeartRateOverride ?: 0,
    ).joinToString(";")

    private fun decodeProfile(raw: String): UserProfile? = runCatching {
        val f = raw.split(';')
        UserProfile(
            heightCm = f[0].toInt(),
            weightKg = f[1].toFloat(),
            birthday = LocalDate.ofEpochDay(f[2].toLong()),
            sex = f[3].toInt(),
            goalSteps = f[4].toInt(),
            goalCalories = f[5].toInt(),
            goalStandingHours = f[6].toInt(),
            goalMovingMinutes = f[7].toInt(),
            maxHeartRateOverride = f[8].toInt().takeIf { it > 0 },
        )
    }.getOrNull()

    private fun encodePlace(place: WeatherPlace) = "${place.latitude};${place.longitude};${place.name}"

    private fun decodePlace(raw: String): WeatherPlace? {
        val parts = raw.split(';', limit = 3)
        if (parts.size != 3) return null
        return WeatherPlace(parts[2], parts[0].toDoubleOrNull() ?: return null, parts[1].toDoubleOrNull() ?: return null)
    }

    private companion object {
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val CALENDAR = booleanPreferencesKey("calendar")
        val FAVOURITES = booleanPreferencesKey("favourite_contacts")
        val ALLOWED = stringSetPreferencesKey("allowed_apps")
        val SKIP_SCREEN_ON = booleanPreferencesKey("skip_screen_on")
        val DISMISS_ON_PHONE = booleanPreferencesKey("dismiss_on_phone")
        val ANSWER_FROM_BAND = booleanPreferencesKey("answer_from_band")
        val CALLS = booleanPreferencesKey("calls")
        val SKIP_CALLS_SCREEN_ON = booleanPreferencesKey("skip_calls_screen_on")
        val FIND_PHONE = booleanPreferencesKey("find_phone")
        val SILENT = booleanPreferencesKey("silent_sync")
        val MUSIC = booleanPreferencesKey("music")
        val WEATHER = booleanPreferencesKey("weather")
        val PLACE = stringPreferencesKey("weather_place")
        val WEATHER_FOLLOW = booleanPreferencesKey("weather_follow")
        val FAHRENHEIT = booleanPreferencesKey("fahrenheit")
        val UNIT_SYSTEM = stringPreferencesKey("unit_system")
        val NAV_ON = booleanPreferencesKey("nav_on")
        val NAV_AUTO_OPEN = booleanPreferencesKey("nav_auto_open")
        val NAV_VIBRATION = booleanPreferencesKey("nav_vibration")
        val PROFILE = stringPreferencesKey("profile")
        val BAND_LANGUAGE = stringPreferencesKey("band_language")
        val BAND_LANGUAGE_FOR = stringPreferencesKey("band_language_for")
        val MATCH_APP_LANGUAGE_ON_BAND = booleanPreferencesKey("match_app_language_on_band")
        val QUIET_ON = booleanPreferencesKey("quiet_on")
        val QUIET_START = intPreferencesKey("quiet_start")
        val QUIET_END = intPreferencesKey("quiet_end")
        val FOLLOW_DND = booleanPreferencesKey("follow_dnd")
        val SKIP_SILENT = booleanPreferencesKey("skip_silent")
        val SHARED_RULE = stringPreferencesKey("default_app_rule")
        val APP_RULES = stringPreferencesKey("app_rules")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DAILY_GOALS = stringPreferencesKey("daily_goals")
        val DISTANCE_GOAL_UNIT = stringPreferencesKey("distance_goal_unit")
        val SEND_GOALS = booleanPreferencesKey("send_goals_to_band")
    }
}
