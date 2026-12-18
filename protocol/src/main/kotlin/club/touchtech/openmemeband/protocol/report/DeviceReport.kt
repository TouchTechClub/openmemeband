package club.touchtech.openmemeband.protocol.report

import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.devices.DeviceProfile
import club.touchtech.openmemeband.protocol.devices.DeviceRegistry
import club.touchtech.openmemeband.protocol.devices.FeatureKeys
import club.touchtech.openmemeband.protocol.devices.SupportTier
import club.touchtech.openmemeband.protocol.devices.Unsupported
import club.touchtech.openmemeband.protocol.features.SettingKind
import java.time.LocalDate

/** A value read from the band: from the current connection ([live]), or the last one, on [on] when known. */
public data class Seen<T>(val value: T, val live: Boolean, val on: LocalDate? = null)

/** How many of one kind of activity file the band has sent, and what became of them. Counts only. */
public data class ActivityFileStats(
    val type: Int,
    val subtype: Int,
    val detail: Int,
    val version: Int,
    val files: Int,
    val parsed: Int,
    /** Stored, but the app has no parser for this kind or version. */
    val noParser: Int,
    /** A parser ran and threw. */
    val failed: Int,
    /** Not parsed yet. */
    val waiting: Int,
)

/** How many items of one kind are on the band, and how many of them the user can remove. */
public data class ItemCount(val total: Int, val removable: Int)

/**
 * Everything a device report says. The app fills it; [DeviceReport.format] turns it into Markdown.
 * Nothing here may hold health values, contacts, messages, locations, keys, serial numbers or
 * Bluetooth addresses.
 */
public data class DeviceReportInput(
    /** "0.0.24 (25)". */
    val appVersion: String,
    /** "Google Pixel 8, Android 16 (API 36)". */
    val phone: String,
    /** "connected", "waiting (cant_reach)", "no band chosen". */
    val link: String,
    /** The name the saved band advertises with; its address tail is hidden by [DeviceReport.format]. */
    val bluetoothName: String?,
    val modelCode: Seen<String>?,
    val firmware: Seen<String>?,
    /** The capability word from login. */
    val capabilities: Seen<Long>?,
    /** The second capability word from login, when the band sends one. */
    val capabilitiesV2: Seen<Long>?,
    /** The third capability word from login (64 bits), when the band sends one. */
    val capabilitiesV3: Seen<Long>?,
    /** Feature key ([FeatureKeys]) → offered (true) or not (false), as remembered for this band. */
    val featureAnswers: Map<String, Boolean>,
    /** Kinds of activity file received, from every band this phone has synced. */
    val activityFiles: List<ActivityFileStats>?,
    /** Null when the list wasn't read in this connection. */
    val faces: ItemCount?,
    val bandApps: ItemCount?,
    /** OpenMemeBand's own band apps on the band, e.g. "nav v8". Null when the list wasn't read. */
    val ownBandApps: List<String>?,
)

/**
 * A short Markdown report about the saved band for a GitHub issue: what the app needs to add the
 * device to the registry and judge how well it works. Safe to post publicly by construction: it
 * takes only codes, counts and names, hides the tail of the Bluetooth name and scrubs anything
 * shaped like a Bluetooth address.
 */
public object DeviceReport {

    /** Every feature key the app remembers per band, settings first. */
    public val featureKeys: List<String> = SettingKind.entries.map(FeatureKeys::setting) + listOf(FeatureKeys.SOS, FeatureKeys.CAMERA_REMOTE)

    public fun format(input: DeviceReportInput): String {
        val profile = DeviceRegistry.identify(input.modelCode?.value, input.bluetoothName)
        val missing = mutableListOf<String>()
        var stale = false

        fun <T> seen(label: String, s: Seen<T>?, show: (T) -> String = { it.toString() }): String {
            if (s == null) {
                missing += label
                return NOT_KNOWN
            }
            if (s.live) return show(s.value)
            stale = true
            return show(s.value) + " _(last seen${s.on?.let { " $it" } ?: ""})_"
        }

        val rows = listOfNotNull(
            "App" to "OpenMemeBand ${input.appVersion}",
            "Phone" to input.phone,
            "Link" to input.link,
            "Model code" to seen("model code", input.modelCode),
            "Firmware" to seen("firmware", input.firmware),
            "Bluetooth name" to (input.bluetoothName?.let(::maskName) ?: NOT_KNOWN.also { missing += "Bluetooth name" }),
            "Profile" to profileLine(profile, input),
            "Support tier" to (profile?.tier?.let(::tierName) ?: "none"),
            profile?.unsupported?.let { "Not supported" to unsupportedReason(it) },
            "Capabilities" to seen("capabilities", input.capabilities, ::hex),
            // The second and third words are optional: a band that sent the first one but not these doesn't have them.
            "Capabilities v2" to (input.capabilitiesV2?.let { seen("capabilities v2", it, ::hex) } ?: if (input.capabilities != null) "not sent" else NOT_KNOWN),
            "Capabilities v3" to (input.capabilitiesV3?.let { seen("capabilities v3", it, ::hex) } ?: if (input.capabilities != null) "not sent" else NOT_KNOWN),
        )

        val text = buildString {
            appendLine("### OpenMemeBand device report")
            appendLine()
            appendLine("_Safe to post publicly: no auth key, serial number, Bluetooth address, health values, contacts, messages or locations._")
            appendLine()
            appendLine("| Field | Value |")
            appendLine("| --- | --- |")
            rows.forEach { (k, v) -> appendLine("| $k | ${cell(v)} |") }
            appendLine()

            appendLine("**Feature answers** (remembered for this band)")
            appendLine()
            appendLine("| Feature | Answer |")
            appendLine("| --- | --- |")
            val never = profile?.neverOffers.orEmpty()
            featureKeys.forEach { key ->
                val answer = when {
                    key in never -> "not offered (known for this model, not asked)"
                    input.featureAnswers[key] == true -> "offered"
                    input.featureAnswers[key] == false -> "not offered (refused or no answer)"
                    else -> "never answered"
                }
                appendLine("| `$key` | $answer |")
            }
            appendLine()

            appendLine("**Activity files received** (from every band synced on this phone)")
            appendLine()
            val files = input.activityFiles
            when {
                files == null -> appendLine("Not read.").also { missing += "activity files" }
                files.isEmpty() -> appendLine("None yet.")
                else -> {
                    appendLine("| Type/subtype/detail | Kind | Version | Files | Parsed | No parser | Failed | Waiting |")
                    appendLine("| --- | --- | --- | --- | --- | --- | --- | --- |")
                    files.sortedWith(compareBy({ it.type }, { it.subtype }, { it.detail }, { it.version })).forEach { f ->
                        val kind = ActivityFileId(0L, 0, f.version, f.type, f.subtype, f.detail).kind.label
                        appendLine("| ${f.type}/${f.subtype}/${f.detail} | $kind | ${f.version} | ${f.files} | ${f.parsed} | ${f.noParser} | ${f.failed} | ${f.waiting} |")
                    }
                }
            }
            appendLine()

            appendLine("**On the band** (read in this connection only)")
            appendLine()
            appendLine("- Watch faces: ${count(input.faces) ?: NOT_READ.also { missing += "watch faces" }}")
            appendLine("- Band apps: ${count(input.bandApps) ?: NOT_READ.also { missing += "band apps" }}")
            input.ownBandApps?.let { appendLine("- OpenMemeBand band apps: ${it.joinToString().ifEmpty { "none" }}") }
            appendLine()

            unknownFacts(profile)?.let {
                appendLine("**Not yet in the registry for this device:** $it.")
                appendLine()
            }
            if (missing.isNotEmpty() || stale) {
                if (missing.isNotEmpty()) append("**Not known:** ${missing.distinct().joinToString()}. ")
                if (stale) append("Values marked _last seen_ are from an earlier connection. ")
                appendLine("Connect the band, wait for it to sync, then export again for a complete report.")
            }
        }
        return scrub(text.trimEnd() + "\n")
    }

    /** Replaces the four-character tail a band adds to its name ("Xiaomi Smart Band 10 A1B2"), which comes from its address. */
    public fun maskName(name: String): String = name.trim().replace(NAME_TAIL, "XXXX")

    /** Replaces anything shaped like a Bluetooth address. */
    public fun scrub(text: String): String = text.replace(ADDRESS, "XX:XX:XX:XX:XX:XX")

    private fun profileLine(profile: DeviceProfile?, input: DeviceReportInput): String {
        if (profile == null) return "none (not recognised as a Xiaomi wearable)"
        val how = when {
            profile == DeviceRegistry.UNRECOGNISED -> "not in the registry"
            DeviceRegistry.byModelCode(input.modelCode?.value) == profile -> "matched by model code"
            else -> "matched by name"
        }
        return "`${profile.id}` (${profile.retailName}), $how"
    }

    /**
     * Facts the registry still lacks for [profile], which a report from a connected band can fill.
     * None for a device the registry knows can't work with the app.
     */
    private fun unknownFacts(profile: DeviceProfile?): String? {
        if (profile == null || profile == DeviceRegistry.UNRECOGNISED || profile.unsupported != null) return null
        return listOfNotNull(
            "model code".takeIf { profile.modelCodePrefixes.isEmpty() },
            "Bluetooth name".takeIf { profile.bluetoothNamePrefixes.isEmpty() },
            "screen size".takeIf { profile.screen == null },
            "screen shape".takeIf { profile.screenShape == null },
            "band or watch".takeIf { profile.kind == null },
            "GPS".takeIf { profile.hasGps == null },
        ).joinToString().ifEmpty { null }
    }

    private fun tierName(tier: SupportTier) = when (tier) {
        SupportTier.TESTED -> "Tested"
        SupportTier.COMMUNITY_TESTED -> "Community-tested"
        SupportTier.UNKNOWN -> "Untested"
    }

    private fun unsupportedReason(reason: Unsupported) = when (reason) {
        Unsupported.BLUETOOTH_LE_ONLY -> "Bluetooth LE only"
        Unsupported.WEAR_OS -> "Wear OS"
        Unsupported.LOCAL_PAIRING -> "Pairs without a Xiaomi account"
    }

    private fun count(c: ItemCount?) = c?.let { "${it.total} (${it.removable} removable)" }

    // Unsigned: the third word is a full 64-bit value.
    private fun hex(v: Long) = "0x" + java.lang.Long.toUnsignedString(v, 16)

    private fun cell(v: String) = v.replace("|", "\\|").replace('\n', ' ')

    private const val NOT_KNOWN = "_not known_"
    private const val NOT_READ = "_not read_"

    private val NAME_TAIL = Regex("(?<=[\\s_(-])[0-9A-Fa-f]{4}(?=\\)?$)")
    private val ADDRESS = Regex("(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f])")
}
