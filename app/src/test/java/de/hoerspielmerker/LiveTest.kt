package de.hoerspielmerker

import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.os.SystemClock
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Der echte Dienst mit nachgestelltem Spotify. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class LiveTest {
    private lateinit var c: MediaController
    private lateinit var s: ListenerService
    private val now get() = Store.now.value
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun title(t: String) {
        val m = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, t).putString(MediaMetadata.METADATA_KEY_ALBUM, "005/und der Test").putString(MediaMetadata.METADATA_KEY_ARTIST, "Die drei ???").putLong(MediaMetadata.METADATA_KEY_DURATION, 180_000).build()
        shadowOf(c).setMetadata(m); shadowOf(c).executeOnMetadataChanged(m); idle()
    }
    private fun state(st: Int, pos: Long) {
        val p = PlaybackState.Builder().setState(st, pos, 1f, SystemClock.elapsedRealtime()).build()
        shadowOf(c).setPlaybackState(p); shadowOf(c).executeOnPlaybackStateChanged(p); idle()
    }

    @Before fun start() {
        val app = RuntimeEnvironment.getApplication()
        c = MediaSession(app, "x").controller; shadowOf(c).setPackageName(SPOTIFY)
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(c)
        s = Robolectric.buildService(ListenerService::class.java).create().get(); s.onListenerConnected()
        title("Teil 3"); state(PlaybackState.STATE_PLAYING, 60_000); idle(2_000)
        assertEquals("Teil 3", Store.data.value.episodes.values.single().track)
    }
    @After fun stop() { ListenerService.instance = null; Store.now.value = null }

    @Test fun pauseUndPlaySofort() {
        assertTrue(now!!.playing)
        state(PlaybackState.STATE_PAUSED, 65_000); assertFalse(now!!.playing)
        state(PlaybackState.STATE_PLAYING, 65_000); assertTrue(now!!.playing)
    }
    @Test fun titelSofortAberErstGeprueftGespeichert() {
        title("Teil 9"); assertEquals("Teil 9", now!!.track)
        assertEquals("Teil 3", Store.data.value.episodes.values.single().track)
        state(PlaybackState.STATE_PLAYING, 0); idle(1_300); assertEquals("Teil 9", Store.data.value.episodes.values.single().track)
    }
    @Test fun kapitelwechselFlackertNicht() {
        state(PlaybackState.STATE_PAUSED, 179_500); assertTrue(now!!.playing)
        state(PlaybackState.STATE_BUFFERING, 0); assertTrue(now!!.playing)
        state(PlaybackState.STATE_PLAYING, 0); assertTrue(now!!.playing)
        // Wirklich am Kapitelende angehalten: nach der kurzen Prüfung stimmt es.
        state(PlaybackState.STATE_PAUSED, 179_500); idle(1_300); assertFalse(now!!.playing)
    }
    @Test fun knopfReagiertVorSpotify() {
        s.expect(false); assertFalse(now!!.playing)
        state(PlaybackState.STATE_PLAYING, 66_000); assertFalse("alte Meldung ändert nichts", now!!.playing)
        state(PlaybackState.STATE_PAUSED, 66_000); assertFalse(now!!.playing)
        state(PlaybackState.STATE_PLAYING, 66_000); assertTrue("bestätigt, danach gilt wieder Spotify", now!!.playing)
    }
    @Test fun ohneBestaetigungGiltWiederDasEchte() {
        s.expect(false); idle(2_000); assertFalse(now!!.playing); idle(1_000); assertTrue(now!!.playing)
    }
}
