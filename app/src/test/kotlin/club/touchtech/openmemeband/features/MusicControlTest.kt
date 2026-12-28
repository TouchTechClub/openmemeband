package club.touchtech.openmemeband.features

import android.media.session.PlaybackState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MusicControlTest {
    @Test
    fun `the play button pauses a track that is playing or buffering`() {
        assertTrue(isPlaying(PlaybackState.STATE_PLAYING))
        assertTrue(isPlaying(PlaybackState.STATE_BUFFERING))
        assertFalse(isPlaying(PlaybackState.STATE_PAUSED))
        assertFalse(isPlaying(null))
    }
}
