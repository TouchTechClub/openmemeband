package club.touchtech.openmemeband.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.bandManager

/** Brings the background connection back after a reboot or an app update, if it was on. */
class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> context.bandManager.resumeIfEnabled()
        }
    }
}
