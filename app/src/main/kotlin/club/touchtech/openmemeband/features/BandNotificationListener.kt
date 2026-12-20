package club.touchtech.openmemeband.features

import android.os.Build
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features

/**
 * The system binds this once the user grants notification access. It feeds the forwarder and
 * also lets the music feature see media sessions.
 */
class BandNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        active = this
        LogBook.i("Notification access connected")
        features.music.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        if (active === this) active = null
        LogBook.i("Notification access disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        val navigation = runCatching { features.navigation.onPosted(sbn) }.onFailure { LogBook.w("Navigation update failed", it) }.getOrDefault(false)
        if (navigation) return
        val ranking = rankingMap?.let { map -> Ranking().takeIf { map.getRanking(sbn.key, it) } }
        runCatching { features.notifications.onPosted(sbn, ranking) }.onFailure { LogBook.w("Forwarding failed", it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        runCatching { features.navigation.onRemoved(sbn) }.onFailure { LogBook.w("Navigation end failed", it) }
        runCatching { features.notifications.onRemoved(sbn) }.onFailure { LogBook.w("Dismiss sync failed", it) }
    }

    /** Queries top-level channels for [packageName]. Succeeds when companion-paired; falls back gracefully otherwise. */
    fun channelsFor(packageName: String): ChannelQueryResult = try {
        val raw = getNotificationChannels(packageName, Process.myUserHandle()).orEmpty()
        val topLevel = raw
            .filter { ch -> Build.VERSION.SDK_INT < Build.VERSION_CODES.R || ch.parentChannelId == null }
            .map { ch ->
                ChannelInfo(
                    id = ch.id,
                    name = ch.name?.toString()?.takeIf { it.isNotBlank() } ?: ch.id,
                    importance = ch.importance,
                )
            }
        ChannelQueryResult.Live(topLevel)
    } catch (_: SecurityException) {
        ChannelQueryResult.NeedsCompanion
    } catch (_: Throwable) {
        ChannelQueryResult.Unavailable
    }

    /** Channels visible from notifications currently sitting in the status bar for [packageName]. */
    fun activeChannelsFor(packageName: String): List<ChannelInfo> = runCatching {
        val map = currentRanking ?: return emptyList()
        val ranking = Ranking()
        activeNotifications.orEmpty()
            .filter { it.packageName == packageName }
            .mapNotNull { sbn ->
                if (!map.getRanking(sbn.key, ranking)) return@mapNotNull null
                val ch = ranking.channel ?: return@mapNotNull null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ch.parentChannelId != null) return@mapNotNull null
                ChannelInfo(
                    id = ch.id,
                    name = ch.name?.toString()?.takeIf { it.isNotBlank() } ?: ch.id,
                    importance = ch.importance,
                )
            }
            .distinctBy { it.id }
    }.getOrDefault(emptyList())

    companion object {
        @Volatile
        var active: BandNotificationListener? = null
            private set
    }
}
