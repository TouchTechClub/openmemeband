package club.touchtech.openmemeband.features

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale

/** A language shipped by the app, named in its own script (autonym) for the language picker. */
data class AppLanguage(val tag: String, val nativeName: String)

/**
 * Per-app language helpers using Android 13+'s native [LocaleManager] (zero AppCompat dependency).
 * On Android 10–12 the app follows the phone's system language automatically.
 */
object AppLocales {
    /** Languages shipped in this build. Extended by each language PR alongside `localeFilters`. */
    val SUPPORTED: List<AppLanguage> = listOf(
        AppLanguage("en", "English"),
        AppLanguage("cs", "Čeština"),
        AppLanguage("de", "Deutsch"),
        AppLanguage("el", "Ελληνικά"),
        AppLanguage("es", "Español"),
        AppLanguage("fr", "Français"),
        AppLanguage("hi", "हिन्दी"),
        AppLanguage("id", "Bahasa Indonesia"),
        AppLanguage("it", "Italiano"),
        AppLanguage("ja", "日本語"),
        AppLanguage("ko", "한국어"),
        AppLanguage("nl", "Nederlands"),
        AppLanguage("pl", "Polski"),
        AppLanguage("pt-BR", "Português (Brasil)"),
        AppLanguage("ro", "Română"),
        AppLanguage("ru", "Русский"),
        AppLanguage("th", "ไทย"),
        AppLanguage("tr", "Türkçe"),
        AppLanguage("uk", "Українська"),
        AppLanguage("vi", "Tiếng Việt"),
        AppLanguage("zh-CN", "简体中文"),
        AppLanguage("zh-TW", "繁體中文"),
    )

    /** Android 13 (API 33) introduced system per-app language preferences via [LocaleManager]. */
    val canPickInApp: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Currently selected per-app language tag (e.g. `"pt-BR"`), or null when following the system. */
    fun selectedTag(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales ?: return null
        if (locales.isEmpty) return null
        val active = locales[0]
        return matchSupportedTag(active) ?: active.toLanguageTag()
    }

    /** Sets the per-app language on Android 13+, or clears it to follow the system when [tag] is null. */
    fun setTag(context: Context, tag: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val locales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        context.getSystemService(LocaleManager::class.java)?.applicationLocales = locales
    }

    /**
     * The phone's own language, whatever the app's is. On Android 13+ [Resources.getSystem] follows
     * the per-app language too, so the system is asked instead.
     */
    fun systemLocale(context: Context): Locale {
        val system = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.systemLocales?.takeUnless { it.isEmpty }
        } else {
            null
        }
        return (system ?: Resources.getSystem().configuration.locales)[0]
    }

    /** The active UI locale for this app (per-app override if set, otherwise the phone's locale). */
    fun appLocale(context: Context): Locale = context.resources.configuration.locales[0]

    /** The language the band should be in: the phone's, or the app's with [matchAppLanguage]; always with a region. */
    fun bandLocale(context: Context, matchAppLanguage: Boolean): Locale {
        val phone = systemLocale(context)
        return withRegion(if (matchAppLanguage) appLocale(context) else phone, phone)
    }

    /**
     * [locale] with a region: the band takes codes like `pl_pl`, but a language picked in the app is
     * just `pl`. The [phone]'s region is used when it's in the same language, else the [likely] one.
     */
    internal fun withRegion(locale: Locale, phone: Locale, likely: (Locale) -> String = ::likelyRegion): Locale {
        if (locale.country.isNotEmpty()) return locale
        val region = if (phone.language == locale.language && phone.country.isNotEmpty()) phone.country else likely(locale)
        return Locale.Builder().setLocale(locale).setRegion(region).build()
    }

    private fun likelyRegion(locale: Locale): String = ULocale.addLikelySubtags(ULocale.forLocale(locale)).country

    /** Returns a [Context] whose resources resolve strings in [locale]. */
    fun forLocale(context: Context, locale: Locale): Context {
        val config = Configuration(context.resources.configuration).apply { setLocales(LocaleList(locale)) }
        return context.createConfigurationContext(config)
    }

    /** [id] in every language the app ships. */
    fun inEveryLanguage(context: Context, @StringRes id: Int): Set<String> =
        SUPPORTED.mapTo(mutableSetOf()) { forLocale(context, Locale.forLanguageTag(it.tag)).getString(id) }

    /** Matches [locale] to one of [supported]'s tags: the exact tag, then language and region or script, then the language. */
    internal fun matchSupportedTag(locale: Locale, supported: List<AppLanguage> = SUPPORTED): String? {
        fun find(tag: String) = supported.firstOrNull { it.tag.equals(tag, ignoreCase = true) }?.tag

        // A tag always has the current code: "id" even for a locale made with the old "in".
        val full = locale.toLanguageTag()
        val lang = full.substringBefore('-')
        find(full)?.let { return it }
        find("$lang-${locale.country}")?.let { return it }
        if (lang == "zh") {
            val traditional = locale.script == "Hant" || (locale.script.isEmpty() && locale.country in TRADITIONAL_REGIONS)
            find(if (traditional) "zh-TW" else "zh-CN")?.let { return it }
        }
        return supported.firstOrNull { it.tag.substringBefore('-') == lang }?.tag
    }

    private val TRADITIONAL_REGIONS = setOf("TW", "HK", "MO")
}
