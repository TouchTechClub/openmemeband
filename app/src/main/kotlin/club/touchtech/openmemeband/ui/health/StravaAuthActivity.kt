package club.touchtech.openmemeband.ui.health

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.features

/**
 * Where Strava sends the user after sign-in. It hands the answer to [club.touchtech.openmemeband.health.StravaSync]
 * and brings the app back to the front, where the Strava page shows how it went.
 */
class StravaAuthActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (savedInstanceState == null && uri != null) features.health.finishStrava(uri)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
