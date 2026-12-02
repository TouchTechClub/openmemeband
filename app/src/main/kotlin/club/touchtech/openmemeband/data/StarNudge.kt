package club.touchtech.openmemeband.data

import android.content.Context
import club.touchtech.openmemeband.update.AppUpdater
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The one-time "star us on GitHub" card: shown once the band has been connected on [DAYS] different
 * days, until it is tapped or closed. Only a day count and a done flag are kept, in a private
 * preferences file; nothing leaves the phone. Started once from the Application.
 */
class StarNudge(context: Context, link: StateFlow<LinkState>) {
    private val prefs = context.getSharedPreferences("star_nudge", Context.MODE_PRIVATE)
    private val _show = MutableStateFlow(shouldShow())
    val show: StateFlow<Boolean> = _show.asStateFlow()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            link.collect { if (it is LinkState.Connected) countToday() }
        }
    }

    /** Never show the card again: the star was tapped, or the card was closed. */
    fun done() {
        prefs.edit().putBoolean(K_DONE, true).apply()
        _show.value = false
    }

    private fun countToday() {
        if (prefs.getBoolean(K_DONE, false)) return
        val today = LocalDate.now().toEpochDay()
        if (prefs.getLong(K_LAST_DAY, Long.MIN_VALUE) == today) return
        prefs.edit()
            .putLong(K_LAST_DAY, today)
            .putInt(K_DAYS, prefs.getInt(K_DAYS, 0) + 1)
            .apply()
        _show.value = shouldShow()
    }

    private fun shouldShow() = !prefs.getBoolean(K_DONE, false) && prefs.getInt(K_DAYS, 0) >= DAYS

    companion object {
        const val REPO_URL = AppUpdater.REPO
        private const val DAYS = 5
        private const val K_DAYS = "connected_days"
        private const val K_LAST_DAY = "last_counted_day"
        private const val K_DONE = "done"
    }
}
