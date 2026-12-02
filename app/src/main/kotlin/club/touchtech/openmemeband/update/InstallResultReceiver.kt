package club.touchtech.openmemeband.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import club.touchtech.openmemeband.updater

/** The installer's answer to an update session: passes the status (and the confirm prompt) on. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val confirm = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") // the typed overload is API 33+
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        context.updater.onInstallStatus(status, confirm)
    }
}
