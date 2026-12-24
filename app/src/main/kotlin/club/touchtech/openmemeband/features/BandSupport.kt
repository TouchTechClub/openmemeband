package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.CapabilityReport
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.devices.FeatureKeys
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What's remembered about the saved band, as the settings need it; [BandSupport] is the real one. */
interface BandMemory {
    /** Feature key → true (offered) or false (refused) for the saved band; missing means never answered. */
    val known: StateFlow<Map<String, Boolean>>

    /** The saved band's model never offers [key], or its capability words rule it out. */
    fun never(key: String): Boolean

    /** Stores what the band on login [from] said about [key]. */
    fun record(key: String, offered: Boolean, from: LinkOwner)

    /** The saved band takes the old language codes. */
    val legacyLanguageCodes: Boolean
}

/**
 * What the saved band has answered before, kept per band (by Bluetooth address) so a feature it
 * doesn't offer stays hidden from the first frame, even before it's connected. A feature counts as
 * offered once the band has answered its read, and as not offered once it said no, or stayed
 * silent without ever having answered. Silence never undoes an earlier answer: a busy band can stay
 * quiet for a while after login. Every connection still asks once, so a band that answers later
 * shows the feature from then on.
 *
 * Alarms, world clocks, tasks and band apps work the other way round: they show unless the band
 * answered their list read with "not supported" (see `Incoming.listAnswer`); silence leaves them shown.
 *
 * The login capability word can rule a feature out too: a clear bit means the band doesn't have
 * it ([club.touchtech.openmemeband.protocol.features.BandCapabilities.rulesOut]). A set bit proves
 * nothing (the words over-report), so the band still has to answer. A word the band left out says
 * nothing, so it rules nothing out, and every login replaces what the last one ruled out. What the
 * words rule out is kept in memory only, for the band that sent them: it's never stored as an
 * answer, so a later login (after a firmware update, say) starts from what the band itself said.
 *
 * Builds from earlier versions stored what the words ruled out as if the band had refused. Those
 * entries look exactly like real refusals, so they're left alone; they don't stick, because every
 * connection still asks once and an answer replaces them.
 */
class BandSupport(
    context: Context,
    scope: CoroutineScope,
    address: Flow<String?>,
    model: Flow<String?>,
    name: Flow<String?>,
    capabilities: Flow<CapabilityReport?>,
    private val currentLogin: () -> LinkOwner?,
) : BandMemory {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _known = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /**
     * Guards [band], [saved], [profileNever], [lastWords] and [ruledOut], so [_known] is always
     * rebuilt from one consistent set.
     */
    private val lock = Any()

    @Volatile private var band: String? = null

    /** What the saved band answered before, as stored. */
    private var saved: Map<String, Boolean> = emptyMap()

    /** What the saved band's device profile never offers (empty when it isn't known). */
    @Volatile private var profileNever: Set<String> = emptySet()

    /** The capability words from the last login in this process, from whichever band sent them. */
    private var lastWords: CapabilityReport? = null

    /**
     * What the last capability words rule out, when they came from the saved band (else empty).
     * Derived from [lastWords] and [band]; never stored.
     */
    @Volatile private var ruledOut: Set<String> = emptySet()

    /**
     * Features this band's model never offers, or its capability word rules out: hidden, and
     * never asked for.
     */
    override fun never(key: String): Boolean = key in profileNever || key in ruledOut

    /** Feature key → true (offered) or false (refused) for the saved band; missing means never answered. */
    override val known: StateFlow<Map<String, Boolean>> = _known.asStateFlow()

    /**
     * The saved band's device profile: by the model code it reported, else by its Bluetooth name.
     * Null for a device that doesn't look like a Xiaomi wearable at all.
     */
    val profile: StateFlow<DeviceProfile?> = combine(model, name) { m, n -> DeviceRegistry.identify(m, n) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val legacyLanguageCodes: Boolean get() = profile.value?.legacyLanguageCodes == true

    /**
     * Band apps (.rpk) can't be used on the saved band: its model is known to fail installs, or the
     * band said it has no quick apps. Unknown stays false, so the install offers show as before.
     */
    val bandAppsUnavailable: StateFlow<Boolean> = combine(profile, _known) { p, k -> p?.bandAppsFail == true || k[BAND_APPS] == false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    init {
        scope.launch {
            profile.collect { p ->
                synchronized(lock) {
                    profileNever = p?.neverOffers.orEmpty()
                    publish()
                }
            }
        }
        scope.launch {
            address.distinctUntilChanged().collect { a ->
                synchronized(lock) {
                    band = a
                    saved = if (a == null) emptyMap() else load(a)
                    deriveRuledOut()
                    publish()
                }
            }
        }
        scope.launch {
            // Each login sets the words afresh (missing ones as unknown); null only means not logged in yet.
            capabilities.distinctUntilChanged().filterNotNull().collect { r ->
                synchronized(lock) {
                    lastWords = r
                    deriveRuledOut()
                    publish()
                }
            }
        }
    }

    /**
     * What the last words rule out, for the saved band only: words from another band (a late
     * login from the band just switched away from) rule out nothing here. Call holding [lock].
     */
    private fun deriveRuledOut() {
        val r = lastWords
        val out = if (r != null && sameBand(r.address, band)) r.words.rulesOut() else emptySet()
        (out - ruledOut).forEach { LogBook.i("Capability words ${r?.words} have no bit for $it; hidden without asking") }
        ruledOut = out
    }

    /**
     * Stores what the band on login [from] just said about [key], under that band's own address.
     * Dropped once [from] is no longer the login that's up (a reply still queued from an older
     * connection says nothing about the one up now), or when it isn't the saved band. Logs the
     * feature and the answer only.
     */
    override fun record(key: String, offered: Boolean, from: LinkOwner) {
        synchronized(lock) {
            if (currentLogin() != from) return LogBook.i("Not remembered: a $key answer from a connection that has ended")
            // Still connected to the band just switched away from: its answer isn't about the saved band.
            if (!sameBand(from.address, band)) return LogBook.i("Not remembered: a $key answer from a band that isn't the saved one")
            if (key in profileNever || key in ruledOut || saved[key] == offered) return
            saved = saved + (key to offered)
            publish()
            prefs.edit { putBoolean(prefix(from.address) + key, offered) }
        }
        LogBook.i("Remembered for this band: $key ${if (offered) "offered" else "refused"}")
    }

    /**
     * Rebuilds what's known from this band's answers, what its words rule out this login and its
     * current profile only (call holding [lock]).
     */
    private fun publish() {
        _known.value = saved + ruledOut.associateWith { false } + profileNever.associateWith { false }
    }

    private fun load(a: String): Map<String, Boolean> {
        val p = prefix(a)
        return prefs.all.entries.mapNotNull { (k, v) -> if (k.startsWith(p) && v is Boolean) k.removePrefix(p) to v else null }.toMap()
    }

    private fun prefix(a: String) = "${a.uppercase()}|"

    private fun sameBand(a: String, b: String?) = b != null && a.equals(b, ignoreCase = true)

    fun report(): List<String> {
        val (words, out) = synchronized(lock) { lastWords?.takeIf { sameBand(it.address, band) }?.words to ruledOut }
        return listOf(
            "Device profile: " + (profile.value?.let { "${it.id} (${it.tier.name.lowercase()})" } ?: "not a known Xiaomi wearable") +
                "; band apps ${if (bandAppsUnavailable.value) "unavailable" else "offered"}" +
                "; capability words: ${words ?: "not sent yet"}" +
                "; they rule out: ${out.sorted().joinToString().ifEmpty { "nothing" }}",
            "Remembered for this band: " + _known.value.entries.sortedBy { it.key }
                .joinToString { "${it.key} ${if (it.value) "yes" else "no"}" }.ifEmpty { "nothing yet" },
        )
    }

    companion object {
        private const val PREFS = "band_support"
        const val SOS = FeatureKeys.SOS
        const val CAMERA_REMOTE = FeatureKeys.CAMERA_REMOTE
        const val ALARMS = FeatureKeys.ALARMS
        const val WORLD_CLOCKS = FeatureKeys.WORLD_CLOCKS
        const val TASKS = FeatureKeys.TASKS
        const val BAND_APPS = FeatureKeys.BAND_APPS
        const val SLEEP_RESULTS = FeatureKeys.SLEEP_RESULTS
        const val SLEEP_HRV = FeatureKeys.SLEEP_HRV

        fun setting(kind: SettingKind): String = FeatureKeys.setting(kind)
    }
}
