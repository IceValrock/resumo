package de.hoerspielmerker

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class AutoNextTest {
    private var t = 1_000_000_000L
    private val got = ArrayList<String>()
    private val sid = DEFAULT_SERIES.first().id
    private val key = "$sid|folge 5: haupt"
    private fun ep(no: Int, done: Boolean = false, pos: Long = 0) = Episode(sid, "Folge $no: Haupt", "X", if (done || pos > 0) "Teil 1" else "", null, pos, 100_000, 1, "spotify:album:$no", if (pos > 0) 1 else 0, 3, done = done)
    private fun set(vararg e: Episode) = Store.update { d -> d.copy(episodes = e.associateBy { it.key }) }
    private fun hoert(pos: Long, track: String = "Teil 3") = AutoNext.observe(NowPlaying(track, "X", "Folge 5: Haupt", 100_000, null, pos, true), key)
    private fun radio() = AutoNext.observe(NowPlaying("Lied", "Band", "Platte", 200_000, null, 2_000, true), null)
    private fun pause(pos: Long, track: String = "Teil 3") = AutoNext.observe(NowPlaying(track, "X", "Folge 5: Haupt", 100_000, null, pos, false), key)

    @Before fun start() {
        AutoNext.reset(); AutoNext.clock = { t }; AutoNext.hour = { 12 }; AutoNext.inCall = { false }; AutoNext.start = { got.add(it.album) }
        SleepTimer.state.value = null
        Store.update { d -> d.copy(autoNext = true, series = listOf(DEFAULT_SERIES.first().copy(catalog = (1..9).map { CatalogItem("spotify:album:$it", "Folge $it: Haupt", null, "") }))) }
        set(ep(5).copy(track = "Teil 3", trackNo = 3, pos = 90_000, at = t))
    }
    @After fun stop() { SleepTimer.state.value = null; AutoNext.reset(); AutoNext.clock = { System.currentTimeMillis() } }

    @Test fun spotifySpieltDanachIrgendwas() { hoert(92_000); t += 10_000; radio(); assertEquals(listOf("Folge 6: Haupt"), got); assertTrue(AutoNext.busy); t += 5_000; radio(); assertEquals(1, got.size) }
    @Test fun spotifyHaeltAn() { hoert(92_000); t += 9_000; pause(0, "Teil 1"); assertEquals(listOf("Folge 6: Haupt"), got) }
    @Test fun gehoerteUeberspringenAngefangeneNicht() {
        set(ep(5).copy(track = "Teil 3", trackNo = 3, pos = 90_000), ep(6, done = true), ep(7, pos = 50_000)); hoert(92_000); t += 9_000; radio(); assertEquals(listOf("Folge 7: Haupt"), got)
    }
    @Test fun selbstPausiertOderGewechseltIstKeinEnde() {
        hoert(50_000); t += 5_000; pause(55_000); t += 60_000; radio(); assertTrue(got.isEmpty())
        hoert(50_000); t += 5_000; radio(); assertTrue("Musik mitten in der Folge", got.isEmpty())
    }
    @Test fun nurNachDemLetztenKapitel() { Store.updateEpisode(key) { it.copy(trackNo = 2) }; hoert(92_000); t += 9_000; pause(99_500); assertTrue(got.isEmpty()) }
    @Test fun amEndeDerReiheIstSchluss() { assertNull(Core.nextAfter(Store.data.value, "$sid|folge 9: haupt")); assertEquals("Folge 9: Haupt", Core.nextAfter(Store.data.value, "$sid|folge 8: haupt")!!.album) }
    @Test fun timerHatVorrang() {
        SleepTimer.state.value = TimerState(episode = key); hoert(92_000); SleepTimer.state.value = null; t += 9_000; radio(); assertTrue("Ende der Folge", got.isEmpty())
        SleepTimer.state.value = TimerState(at = t + 40_000); hoert(92_000); t += 9_000; pause(99_500); assertTrue("letzte Minute", got.isEmpty())
        SleepTimer.state.value = TimerState(at = t + 900_000); hoert(92_000); t += 9_000; pause(99_500); assertEquals("noch viel Zeit", 1, got.size)
    }
    @Test fun ausgeschaltetOderAnruf() {
        AutoNext.inCall = { true }; hoert(92_000); t += 9_000; radio(); AutoNext.inCall = { false }
        Store.update { it.copy(autoNext = false) }; hoert(92_000); t += 9_000; radio(); assertTrue(got.isEmpty()); assertFalse(Core.fromJson(Core.toJson(Store.data.value)).autoNext)
    }
    @Test fun nachtsNichtEndlosWeiter() {
        AutoNext.hour = { 2 }; Night.awake(t - 3 * 3_600_000L); hoert(92_000); t += 9_000; radio(); assertTrue(got.isEmpty())
        Night.awake(t - 30 * 60_000L); hoert(92_000); t += 9_000; radio(); assertEquals(1, got.size)
    }
}
