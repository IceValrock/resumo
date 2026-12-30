package de.hoerspielmerker

import android.os.Looper
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class MusicTest {
    private var t = 10_000_000L; private var asked = 0
    private var answer: MusicLog.Source? = MusicLog.Source("spotify:playlist:rock", "Rock", "https://i.scdn.co/r", true)
    private val list get() = Store.data.value.music
    private fun play(track: String, pos: Long, wait: Long, on: Boolean = true, album: String = "Platte") { t += wait; MusicLog.observe(NowPlaying(track, "Band", album, 200_000, "spotify:track:$track", pos, on)); shadowOf(Looper.getMainLooper()).idle() }

    @Before fun start() { Store.update { it.copy(series = DEFAULT_SERIES) }; Store.update { it.copy(music = emptyList()) }; MusicLog.reset(); MusicLog.clock = { t }; MusicLog.ask = { asked++; answer } }
    @After fun stop() { MusicLog.reset(); MusicLog.clock = { System.currentTimeMillis() }; MusicLog.art = { null } }

    @Test fun merktPlaylistLiedUndStelle() {
        play("A", 1_000, 0); assertEquals("Rock", list.single().name); assertTrue(list.single().shuffle)
        play("B", 500, 199_000, album = "Andere"); assertEquals("B", list.single().track)
        play("B", 90_000, 5_000, on = false); assertEquals(90_000, list.single().pos)
        assertEquals(list, Core.fromJson(Core.toJson(Store.data.value)).music)
    }
    @Test fun fragtSpotifySparsam() {
        play("A", 0, 0); for (i in 1..18) play("L$i", 0, 200_000) // eine Stunde Musik
        assertTrue("$asked Anfragen", asked in 4..7)
        val before = asked; for (i in 1..30) play("X$i", 0, 3_000); assertTrue("beim Durchblättern", asked - before <= 2)
    }
    @Test fun erkenntDenWechselDerPlaylist() {
        play("A", 0, 0); MusicLog.leave()
        answer = MusicLog.Source("spotify:playlist:pop", "Pop", null, false)
        play("Q", 0, 3_600_000); assertEquals(listOf("Pop", "Rock"), list.map { it.name }); assertEquals("A", list[1].track)
        MusicLog.leave(); answer = MusicLog.Source("spotify:playlist:rock", "Rock", null, false); play("C", 0, 3_600_000); assertEquals(listOf("Rock", "Pop"), list.map { it.name })
    }
    @Test fun ohneAntwortBleibtDasAlbum() {
        answer = null; play("A", 0, 0); play("B", 0, 30_000, album = "Zweite"); assertEquals(listOf("Zweite"), list.map { it.name }); assertFalse(list.single().known)
        answer = MusicLog.Source("spotify:playlist:rock", "Rock", null, false); play("C", 0, 200_000); assertEquals(listOf("Rock"), list.map { it.name })
    }
    @Test fun podcastsBleibenDraussen() { MusicLog.observe(NowPlaying("P", "Q", "R", 1, "spotify:episode:x", 1, true)); assertTrue(list.isEmpty()) }

    @Test fun spaeteMeldungInDerPauseAendertNichts() {
        play("A", 1_000, 0); play("A", 9_000, 8_000, on = false); val at = list.single().at
        play("A", 9_000, 7 * 3_600_000, on = false); assertEquals(at, list.single().at); assertEquals(t - 7 * 3_600_000, at)
        play("A", 9_000, 1_000); assertEquals(t, list.single().at)
    }

    @Test fun fragtBeimSelbenLiedBaldNochEinmal() {
        answer = null; play("A", 0, 0); assertEquals(1, asked); assertFalse(list.single().known)
        answer = MusicLog.Source("spotify:playlist:rock", "Rock", "https://i.scdn.co/r", false)
        play("A", 10_000, 10_000); assertEquals(2, asked); assertEquals("Rock", list.single().name); assertEquals("https://i.scdn.co/r", list.single().cover)
    }
    @Test fun nachKurzemHoerspielSchnellWiederBekannt() {
        play("A", 0, 0); MusicLog.leave(); play("B", 0, 3_000, album = "Zweite"); play("B", 10_000, 10_000, album = "Zweite")
        assertEquals(listOf("Rock"), list.map { it.name }); assertEquals("B", list.single().track)
    }
    @Test fun andereListeKurzNachDemFragenWirdErkannt() {
        play("A", 0, 0); answer = MusicLog.Source("spotify:playlist:pop", "Pop", null, false)
        play("Q", 0, 20_000); for (i in 1..5) play("Q", i * 10_000L, 10_000); assertEquals("Pop", list.first().name); assertEquals(2, asked)
    }
    @Test fun vorlaeufigerEintragHatDasCoverVomHandy() {
        answer = null; MusicLog.art = { android.graphics.Bitmap.createBitmap(50, 50, android.graphics.Bitmap.Config.ARGB_8888) }
        play("A", 0, 0); for (i in 1..40) { if (list.single().cover != null) break; Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() }
        assertTrue(java.io.File(list.single().cover!!).length() > 0)
        play("B", 0, 200_000); assertNotNull("bleibt beim nächsten Lied", list.single().cover)
    }

    @Test fun selbstGestartetePlaylistIstSofortBekannt() {
        MusicLog.starting(Music("spotify:playlist:x", "Meine", null, "A", "Band", null, 0, 0, true)); play("Alt", 0, 0); play("A", 0, 3_000)
        assertEquals("Meine", list.first().name); assertTrue(list.first().shuffle); assertEquals("nur für das alte Lied gefragt", 1, asked)
        MusicLog.setShuffle("spotify:playlist:x", false); play("B", 0, 200_000); assertFalse(list.first().shuffle); assertEquals("B", list.first().track)
    }

    @Test fun eigeneKnoepfeFragenNichtNach() {
        play("A", 0, 0); assertEquals(1, asked); t += 70_000; MusicLog.skipping(); play("B", 0, 1_000); assertEquals(1, asked); assertEquals("B", list.single().track); assertEquals("Rock", list.single().name)
        play("C", 0, 70_000); assertEquals("in Spotify gesprungen", 2, asked)
    }
}
