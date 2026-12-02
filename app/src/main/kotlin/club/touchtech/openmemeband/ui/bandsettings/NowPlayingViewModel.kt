package club.touchtech.openmemeband.ui.bandsettings

import android.app.Application
import android.content.ComponentName
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.features.BandNotificationListener
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the phone is playing, for the Weather & music screen. Shown on screen only; never logged. */
data class NowPlayingUi(val title: String, val artist: String, val playing: Boolean, val volumePercent: Int)

/**
 * Watches the phone's media sessions while the Weather & music screen is open, the same way the
 * band's music feature does (it needs notification access), and drives play / pause / skip.
 */
class NowPlayingViewModel(application: Application) : AndroidViewModel(application) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = application.getSystemService(MediaSessionManager::class.java)
    private val audio = application.getSystemService(AudioManager::class.java)
    private val listener = ComponentName(application, BandNotificationListener::class.java)
    private var controller: MediaController? = null
    private var watching = false

    private val _now = MutableStateFlow<NowPlayingUi?>(null)
    val now: StateFlow<NowPlayingUi?> = _now.asStateFlow()

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { refresh() }

    /** Starts watching; safe to call again. Does nothing useful without notification access. */
    fun start() {
        if (watching) return
        watching = runCatching { manager.addOnActiveSessionsChangedListener(sessionsChanged, listener, main) }.isSuccess
        refresh()
    }

    fun stop() {
        if (watching) runCatching { manager.removeOnActiveSessionsChangedListener(sessionsChanged) }
        watching = false
        controller?.unregisterCallback(callback)
        controller = null
        _now.value = null
    }

    fun playPause() {
        val c = controller ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    fun previous() {
        controller?.transportControls?.skipToPrevious()
    }

    fun next() {
        controller?.transportControls?.skipToNext()
    }

    private fun refresh() {
        val sessions = runCatching { manager.getActiveSessions(listener) }.getOrElse { emptyList() }
        val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = best
            best?.registerCallback(callback, main)
        }
        publish()
    }

    private fun publish() {
        val c = controller
        val meta = c?.metadata
        val state = c?.playbackState?.state
        if (c == null || (meta == null && state != PlaybackState.STATE_PLAYING)) {
            _now.value = null
            return
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        _now.value = NowPlayingUi(
            title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
            playing = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING,
            volumePercent = (100.0 * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max).roundToInt(),
        )
    }

    override fun onCleared() = stop()
}
