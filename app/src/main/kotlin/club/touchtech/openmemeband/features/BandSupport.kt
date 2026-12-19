package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.devices.FeatureKeys
import club.touchtech.openmemeband.protocol.features.BandCapabilities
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
 * it ([BandCapabilities.rulesOut]). A set bit proves nothing (the words over-report), so the band
 * still has to answer. A word the band left out says nothing, so it rules nothing out, and every
 * login replaces what the last one ruled out.
 */
class BandSupport(
    context: Context,
    scope: CoroutineScope,
    address: Flow<String?>,
    model: Flow<String?>,
    name: Flow<String?>,
    capabilities: Flow<BandCapabilities?>,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _known = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Guards [band], [saved] and [profileNever], so [_known] is always rebuilt from one consistent set. */
    private val lock = Any()

    @Volatile private var band: String? = null

    /** What the saved band answered before, as stored. */
    private var saved: Map<String, Boolean> = emptyMap()

    /** What the saved band's device profile never offers (empty when it isn't known). */
    @Volatile private var profileNever: Set<String> = emptySet()

    /** What the saved band's last capability words rule out (empty until it sends them). */
    @Volatile private var ruledOut: Set<String> = emptySet()

    /** The capability words from the saved band's last login in this process, for the feature status. */
    @Volatile private var words: BandCapabilities? = null

    /**
     * Features this band's model never offers, or its capability word rules out: hidden, and
     * never asked for.
     */
    fun never(key: String): Boolean = key in profileNever || key in ruledOut

    /** Feature key → true (offered) or false (refused) for the saved band; missing means never answered. */
    val known: StateFlow<Map<String, Boolean>> = _known.asStateFlow()

    /**
     * The saved band's device profile: by the model code it reported, else by its Bluetooth name.
     * Null for a device that doesn't look like a Xiaomi wearable at all.
     */
    val profile: StateFlow<DeviceProfile?> = combine(model, name) { m, n -> DeviceRegistry.identify(m, n) }
        .stateIn(scope, SharingStarted.Eagerly, null)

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
                    ruledOut = emptySet()
                    words = null
                    saved = if (a == null) emptyMap() else load(a)
                    publish()
                }
            }
        }
        scope.launch {
            // Each login sets the words afresh (missing ones as unknown); null only means not logged in yet.
            capabilities.distinctUntilChanged().filterNotNull().collect { caps ->
                val out = caps.rulesOut()
                ruledOut = out
                words = caps
                out.forEach { key ->
                    if (_known.value[key] != false) LogBook.i("Capability words $caps have no bit for $key; hidden without asking")
                    store(key, offered = false)
                }
            }
        }
    }

    /** Stores what the band just said about [key]. Logs the feature and the answer only. */
    fun record(key: String, offered: Boolean) {
        if (never(key)) return
        store(key, offered)
    }

    private fun store(key: String, offered: Boolean) {
        synchronized(lock) {
            val a = band ?: return
            if (_known.value[key] == offered) return
            saved = saved + (key to offered)
            publish()
            prefs.edit { putBoolean(prefix(a) + key, offered) }
        }
        LogBook.i("Remembered for this band: $key ${if (offered) "offered" else "refused"}")
    }

    /** Rebuilds what's known from this band's answers and its current profile only (call holding [lock]). */
    private fun publish() {
        _known.value = saved + profileNever.associateWith { false }
    }

    private fun load(a: String): Map<String, Boolean> {
        val p = prefix(a)
        return prefs.all.entries.mapNotNull { (k, v) -> if (k.startsWith(p) && v is Boolean) k.removePrefix(p) to v else null }.toMap()
    }

    private fun prefix(a: String) = "${a.uppercase()}|"

    fun report(): List<String> = listOf(
        "Device profile: " + (profile.value?.let { "${it.id} (${it.tier.name.lowercase()})" } ?: "not a known Xiaomi wearable") +
            "; band apps ${if (bandAppsUnavailable.value) "unavailable" else "offered"}" +
            "; capability words: ${words ?: "not sent yet"}" +
            "; they rule out: ${ruledOut.sorted().joinToString().ifEmpty { "nothing" }}",
        "Remembered for this band: " + _known.value.entries.sortedBy { it.key }
            .joinToString { "${it.key} ${if (it.value) "yes" else "no"}" }.ifEmpty { "nothing yet" },
    )

    companion object {
        private const val PREFS = "band_support"
        const val SOS = FeatureKeys.SOS
        const val CAMERA_REMOTE = FeatureKeys.CAMERA_REMOTE
        const val ALARMS = FeatureKeys.ALARMS
        const val WORLD_CLOCKS = FeatureKeys.WORLD_CLOCKS
        const val TASKS = FeatureKeys.TASKS
        const val BAND_APPS = FeatureKeys.BAND_APPS

        fun setting(kind: SettingKind): String = FeatureKeys.setting(kind)
    }
}
