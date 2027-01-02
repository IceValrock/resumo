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
        Store.update { it.copy(series = DEFAULT_SERIES) }
        val app = RuntimeEnvironment.getApplication()
        c = MediaSession(app, "x").controller; shadowOf(c).setPackageName(SPOTIFY)
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(c)
        s = Robolectric.buildService(ListenerService::class.java).create().get(); s.onListenerConnected()
        title("Teil 3"); state(PlaybackState.STATE_PLAYING, 60_000); idle(2_000)
        assertEquals("Teil 3", Store.data.value.episodes.values.single().track)
    }
    @After fun stop() { ListenerService.instance = null; Store.now.value = null; AutoNext.reset(); AutoNext.clock = { System.currentTimeMillis() } }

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

    @Test fun nachDemLetztenKapitelStartetDieNaechsteFolge() {
        val got = ArrayList<Episode>(); AutoNext.reset(); AutoNext.start = { got.add(it) }; AutoNext.hour = { 12 }; AutoNext.clock = { SystemClock.elapsedRealtime() }
        val key = Store.data.value.episodes.keys.single(); val id = key.substringBefore("|")
        Store.update { d -> d.copy(series = d.series.map { if (it.id == id) it.copy(catalog = listOf(CatalogItem("spotify:album:5", "005/und der Test", null, ""), CatalogItem("spotify:album:6", "006/und das Danach", null, ""))) else it }) }
        Store.updateEpisode(key) { it.copy(trackNo = 3, totalTracks = 3) }
        state(PlaybackState.STATE_PLAYING, 170_000); idle(9_000)
        state(PlaybackState.STATE_PAUSED, 179_900); idle(1_300)
        assertEquals("006/und das Danach", got.single().album)
    }

    private fun sessionWith(t: String, st: Int): MediaController {
        val app = RuntimeEnvironment.getApplication(); val x = MediaSession(app, "y").controller; shadowOf(x).setPackageName(SPOTIFY)
        shadowOf(x).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, t).putString(MediaMetadata.METADATA_KEY_ALBUM, "005/und der Test").putString(MediaMetadata.METADATA_KEY_ARTIST, "Die drei ???").putLong(MediaMetadata.METADATA_KEY_DURATION, 180_000).build())
        shadowOf(x).setPlaybackState(PlaybackState.Builder().setState(st, 5_000, 1f, SystemClock.elapsedRealtime()).build()); return x
    }
    @Test fun verpassteMeldungWirdBeimOeffnenNachgeholt() {
        state(PlaybackState.STATE_PAUSED, 65_000); assertFalse(now!!.playing)
        // Spotify läuft wieder, aber Android hat uns nichts gesagt.
        shadowOf(c).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 65_000, 1f, SystemClock.elapsedRealtime()).build()); assertFalse(now!!.playing)
        ListenerService.sync(RuntimeEnvironment.getApplication()); assertTrue(now!!.playing)
        Store.now.value = null; ListenerService.sync(RuntimeEnvironment.getApplication()); assertTrue(now!!.playing)
    }
    @Test fun laufendeSitzungHatVorrang() {
        val app = RuntimeEnvironment.getApplication(); val m = shadowOf(app.getSystemService(MediaSessionManager::class.java))
        state(PlaybackState.STATE_PAUSED, 65_000); m.addController(sessionWith("Teil 7", PlaybackState.STATE_PLAYING)); idle()
        ListenerService.sync(app); idle(); assertEquals("Teil 7", now!!.track); assertTrue(now!!.playing)
    }
}
