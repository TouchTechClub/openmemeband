package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Music
import club.touchtech.openmemeband.protocol.features.NowPlaying
import club.touchtech.openmemeband.protocol.features.PlayState
import kotlin.math.roundToInt

/** Whether a session in [state] plays, so the play/pause button means pause. A track that is still buffering counts. */
internal fun isPlaying(state: Int?): Boolean = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

/**
 * Now playing on the band and its media buttons, through Android media sessions. Needs
 * notification access (the system only shows other apps' sessions to a notification listener).
 * Track titles are never logged.
 */
class MusicControl(
    private val context: Context,
    private val connection: BandConnection,
    private val settings: () -> FeatureState,
) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var controller: MediaController? = null
    private var lastSent: NowPlaying? = null
    private var buttons = 0

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = schedulePush()
        override fun onMetadataChanged(metadata: MediaMetadata?) = schedulePush()
        override fun onSessionDestroyed() = refreshSessions()
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { refreshSessions() }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = schedulePush()
    }

    private val pushNow = Runnable { push(force = false) }

    fun start() {
        // Unofficial but long-standing broadcast; if it ever stops, volume just updates on the next push.
        ContextCompat.registerReceiver(
            context,
            volumeReceiver,
            IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /** Called by the listener once notification access is live. */
    fun onListenerConnected() {
        main.post {
            val manager = context.getSystemService(MediaSessionManager::class.java)
            runCatching { manager.addOnActiveSessionsChangedListener(sessionsChanged, listener(), main) }
                .onFailure { LogBook.w("Can't watch media sessions", it) }
            refreshSessions()
        }
    }

    private fun refreshSessions() {
        main.post {
            val sessions = runCatching {
                context.getSystemService(MediaSessionManager::class.java).getActiveSessions(listener())
            }.getOrElse { emptyList() }
            val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
            if (best?.sessionToken != controller?.sessionToken) {
                controller?.unregisterCallback(callback)
                controller = best
                best?.registerCallback(callback, main)
                LogBook.i("Media session: ${best?.packageName ?: "none"}")
            }
            schedulePush()
        }
    }

    fun onBand(event: Incoming) {
        when (event) {
            Incoming.MusicRequest -> main.post {
                if (controller == null) refreshSessions()
                push(force = true)
            }
            is Incoming.MediaButton -> main.post { press(event) }
            else -> Unit
        }
    }

    private fun press(event: Incoming.MediaButton) {
        if (!settings().musicOn) return
        buttons++
        val controls = controller?.transportControls
        LogBook.i("Media button ${event.key} from the band")
        when (event.key) {
            Music.KEY_PLAY -> controls?.play()
            Music.KEY_PAUSE -> controls?.pause()
            Music.KEY_TOGGLE -> if (isPlaying(controller?.playbackState?.state)) controls?.pause() else controls?.play()
            Music.KEY_PREVIOUS -> controls?.skipToPrevious()
            Music.KEY_NEXT -> controls?.skipToNext()
            Music.KEY_VOLUME -> event.volume?.let(::setVolume)
        }
        schedulePush()
    }

    private fun setVolume(percent: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (percent.coerceIn(0, 100) * max / 100.0).roundToInt()
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
    }

    private fun schedulePush() {
        main.removeCallbacks(pushNow)
        main.postDelayed(pushNow, DEBOUNCE_MS)
    }

    private fun push(force: Boolean) {
        if (!settings().musicOn || !connection.isReady) return
        val np = nowPlaying()
        // Position changes on every state callback; only resend for a real change, or when asked.
        if (!force && np.copy(positionSeconds = 0) == lastSent?.copy(positionSeconds = 0)) return
        if (connection.send(Music.nowPlaying(np), "now playing (${np.state.name.lowercase()}, vol ${np.volumePercent})")) lastSent = np
    }

    private fun nowPlaying(): NowPlaying {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volume = (100.0 * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max).roundToInt()
        val c = controller ?: return NowPlaying(PlayState.NOTHING, volume)
        val state = when (c.playbackState?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> PlayState.PLAYING
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED, PlaybackState.STATE_CONNECTING -> PlayState.PAUSED
            else -> if (c.metadata != null) PlayState.PAUSED else PlayState.NOTHING
        }
        if (state == PlayState.NOTHING) return NowPlaying(PlayState.NOTHING, volume)
        val meta = c.metadata
        return NowPlaying(
            state = state,
            volumePercent = volume,
            title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
            positionSeconds = ((c.playbackState?.position ?: 0L) / 1000).toInt(),
            durationSeconds = ((meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000).toInt(),
        )
    }

    private fun listener() = ComponentName(context, BandNotificationListener::class.java)

    fun report(): List<String> = listOf(
        "Music on: ${settings().musicOn}; session: ${controller?.packageName ?: "none"}; buttons from band: $buttons; last state sent: ${lastSent?.state}",
    )

    private companion object {
        const val DEBOUNCE_MS = 300L
    }
}
