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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class InOrderTest {
    private var t = 1_000_000L; private var tries = 0; private var fails = 0; private var last: Boolean? = null
    private val rock = Music("spotify:playlist:p", "Rock", null, "Lied", "Band", null, 0, 5, true)
    private fun idle(ms: Long = 0) { t += ms; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) }
    private fun story(track: String, on: Boolean = true) { InOrder.observe(NowPlaying(track, "X", "Folge 1", 100_000, null, 0, on), "s|folge 1"); idle() }
    private fun song() { InOrder.observe(NowPlaying("Lied", "Band", "Platte", 100_000, null, 0, true), null); idle() }
    @Before fun start() { Store.update { it.copy(series = DEFAULT_SERIES) }; InOrder.reset(); AutoNext.reset(); Store.update { it.copy(music = emptyList()) }; InOrder.clock = { t }; InOrder.ready = { true }; InOrder.put = { tries++; last = it; if (fails-- > 0) throw ApiError(404, "kein Gerät") } }
    @After fun stop() { InOrder.reset(); InOrder.ready = { Spotify.connected }; InOrder.clock = { System.currentTimeMillis() } }

    @Test fun einmalProKapitel() {
        story("Teil 1"); assertEquals(1, tries); repeat(20) { idle(10_000); story("Teil 1") }; assertEquals(1, tries)
        story("Teil 2"); assertEquals(2, tries); idle(5_000); story("Teil 3"); assertEquals("nicht öfter als jede Minute", 2, tries); idle(60_000); story("Teil 3"); assertEquals(3, tries)
    }
    @Test fun nachMusikSofort() { story("Teil 1"); song(); assertEquals(1, tries); idle(5_000); story("Teil 1"); assertEquals(2, tries) }
    @Test fun nachPauseErneut() { story("Teil 1"); idle(70_000); story("Teil 1", false); story("Teil 1"); assertEquals(2, tries) }
    @Test fun versuchtEsErneut() { fails = 1; story("Teil 1"); assertEquals(1, tries); idle(3_100); assertEquals(2, tries); idle(20_000); assertEquals(2, tries) }
    @Test fun musikBrichtVersucheAb() { fails = 5; story("Teil 1"); song(); idle(20_000); assertEquals("bei Musik nichts umstellen", 1, tries) }

    @Test fun musikUeberResumoBekommtZufallZurueck() {
        Store.update { it.copy(music = listOf(rock)) }; story("Teil 1"); assertEquals(false, last)
        fails = 1; InOrder.music(rock); idle(1_000); story("Teil 1"); assertEquals("altes Hörspiel stört nicht", 1, tries)
        song(); assertEquals(true, last); idle(3_100); assertEquals("zweiter Versuch", 3, tries); idle(10_000); song(); assertEquals(3, tries)
        InOrder.story(); story("Teil 1"); assertEquals(false, last)
    }
    @Test fun musikOhneZufallBleibtOhne() { InOrder.music(rock.copy(shuffle = false)); song(); assertEquals(false, last) }
    @Test fun musikDirektInSpotify() {
        Store.update { it.copy(music = listOf(rock)) }; story("Teil 1"); song(); assertEquals(true, last); assertEquals(2, tries)
        Store.update { it.copy(music = listOf(rock.copy(shuffle = false))) }; idle(70_000); story("Teil 1"); song(); assertEquals("war vorher aus", 3, tries)
    }
}
