package club.touchtech.openmemeband.features

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features

/**
 * The system binds this once the user grants notification access. It feeds the forwarder and the
 * band's Messages app, and also lets the music feature see media sessions.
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

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val navigation = runCatching { features.navigation.onPosted(sbn) }.onFailure { LogBook.w("Navigation update failed", it) }.getOrDefault(false)
        if (navigation) return
        runCatching { features.notifications.onPosted(sbn) }.onFailure { LogBook.w("Forwarding failed", it) }
        runCatching { features.messages.onPosted(sbn) }.onFailure { LogBook.w("Messages update failed", it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        runCatching { features.navigation.onRemoved(sbn) }.onFailure { LogBook.w("Navigation end failed", it) }
        runCatching { features.notifications.onRemoved(sbn) }.onFailure { LogBook.w("Dismiss sync failed", it) }
        runCatching { features.messages.onRemoved(sbn) }.onFailure { LogBook.w("Messages update failed", it) }
    }

    companion object {
        @Volatile
        var active: BandNotificationListener? = null
            private set
    }
}
