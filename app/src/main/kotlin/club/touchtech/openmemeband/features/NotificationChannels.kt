package club.touchtech.openmemeband.features

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One Android notification channel for a package, used by the channel filter picker. */
data class ChannelInfo(
    val id: String,
    val name: String,
    val importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
) {
    /** The name, or something readable made from the id for a channel Android never told us the name of. */
    val label: String
        get() = if (name != id) {
            name
        } else {
            id.replace('_', ' ').replace('-', ' ').trimEnd { it.isDigit() || it == ' ' }.ifBlank { id }.replaceFirstChar { it.uppercase() }
        }

    val isMutedOnPhone: Boolean get() = importance == NotificationManager.IMPORTANCE_NONE
    val isSilentOnPhone: Boolean get() = importance in NotificationManager.IMPORTANCE_MIN..NotificationManager.IMPORTANCE_LOW
}

/** Result of loading channels for one app (live system query merged with passively observed channels). */
data class ChannelCatalog(
    val channels: List<ChannelInfo>,
    val liveLoaded: Boolean,
    val needsCompanion: Boolean,
)

/**
 * Tracks Android notification channels (id, category name and importance only — never message text
 * or chat names). Queries live channels via [BandNotificationListener] when companion-paired, and
 * falls back to passively observed channels saved in [Context.getNoBackupFilesDir].
 */
class NotificationChannels(private val context: Context) {
    private val file = File(context.noBackupFilesDir, "notification_channels.json")
    private val observed = HashMap<String, LinkedHashMap<String, ChannelInfo>>()
    private var loaded = false

    /** Which apps have posted chat messages (true) or only other notifications so far (false). */
    private val kinds = context.getSharedPreferences("notification_kinds", Context.MODE_PRIVATE)

    fun observeKind(packageName: String, isChat: Boolean) {
        val known = postsChats(packageName)
        if (known == null || (isChat && !known)) kinds.edit { putBoolean(packageName, isChat) }
    }

    /** Null until the app has posted something. */
    fun postsChats(packageName: String): Boolean? = if (packageName in kinds) kinds.getBoolean(packageName, false) else null

    @Synchronized
    fun observe(packageName: String, channel: NotificationChannel?, fallbackId: String?) {
        ensureLoaded()
        val info = when {
            channel != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || channel.parentChannelId == null) -> ChannelInfo(
                id = channel.id,
                name = channel.name?.toString()?.takeIf { it.isNotBlank() } ?: channel.id,
                importance = channel.importance,
            )
            channel != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val parentId = channel.parentChannelId ?: return
                val existing = observed[packageName]?.get(parentId)
                if (existing != null) return
                ChannelInfo(id = parentId, name = parentId, importance = channel.importance)
            }
            !fallbackId.isNullOrBlank() -> {
                val existing = observed[packageName]?.get(fallbackId)
                if (existing != null) return
                ChannelInfo(id = fallbackId, name = fallbackId)
            }
            else -> return
        }

        val map = observed.getOrPut(packageName) { LinkedHashMap() }
        if (map[info.id] == info) return
        map.remove(info.id)
        map[info.id] = info
        while (map.size > MAX_CHANNELS_PER_APP) {
            map.remove(map.entries.first().key)
        }
        save()
    }

    /** Loads channels for [packageName]: live system list when permitted, merged with active & observed channels. */
    fun load(packageName: String): ChannelCatalog {
        val listener = BandNotificationListener.active
        val query = listener?.channelsFor(packageName) ?: ChannelQueryResult.Unavailable
        val live = (query as? ChannelQueryResult.Live)?.channels.orEmpty()
        val fromShade = listener?.activeChannelsFor(packageName).orEmpty()

        val merged = LinkedHashMap<String, ChannelInfo>()
        synchronized(this) {
            ensureLoaded()
            observed[packageName]?.values?.forEach { merged[it.id] = it }
        }
        fromShade.forEach { ch ->
            merged[ch.id] = ch
            observeInfo(packageName, ch)
        }
        live.forEach { ch ->
            merged[ch.id] = ch
            observeInfo(packageName, ch)
        }

        val sorted = merged.values.sortedWith(compareBy({ it.label.lowercase() }, { it.id }))
        return ChannelCatalog(
            channels = sorted,
            liveLoaded = query is ChannelQueryResult.Live,
            needsCompanion = query is ChannelQueryResult.NeedsCompanion,
        )
    }

    @Synchronized
    private fun observeInfo(packageName: String, info: ChannelInfo) {
        ensureLoaded()
        val map = observed.getOrPut(packageName) { LinkedHashMap() }
        if (map[info.id] == info) return
        map.remove(info.id)
        map[info.id] = info
        while (map.size > MAX_CHANNELS_PER_APP) {
            map.remove(map.entries.first().key)
        }
        save()
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText())
            root.keys().forEach { pkg ->
                val arr = root.optJSONArray(pkg) ?: return@forEach
                val map = LinkedHashMap<String, ChannelInfo>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: id
                    val imp = obj.optInt("imp", NotificationManager.IMPORTANCE_DEFAULT)
                    map[id] = ChannelInfo(id, name, imp)
                }
                if (map.isNotEmpty()) observed[pkg] = map
            }
        }
    }

    private fun save() {
        runCatching {
            val root = JSONObject()
            observed.forEach { (pkg, channels) ->
                val arr = JSONArray()
                channels.values.forEach { ch ->
                    arr.put(JSONObject().put("id", ch.id).put("name", ch.name).put("imp", ch.importance))
                }
                root.put(pkg, arr)
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) tmp.copyTo(file, overwrite = true).also { tmp.delete() }
        }
    }

    companion object {
        private const val MAX_CHANNELS_PER_APP = 60
    }
}

sealed interface ChannelQueryResult {
    data class Live(val channels: List<ChannelInfo>) : ChannelQueryResult
    data object NeedsCompanion : ChannelQueryResult
    data object Unavailable : ChannelQueryResult
}
