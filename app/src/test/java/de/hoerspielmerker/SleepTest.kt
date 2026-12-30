package de.hoerspielmerker

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class SleepTest {
    private val m = 60_000L
    private fun s(at: Long, track: String, pos: Long, end: Boolean = false, no: Int = 1) = Sample(at * m, "k", track, null, no, pos, 10 * m, end)
    private val night: (Long) -> Int = { 23 }

    @Test fun findetLetzteWacheStelle() {
        val x = listOf(s(0, "A", 0), s(5, "A", 5 * m), s(10, "B", 0, no = 2), s(20, "C", 0, no = 3), s(30, "D", 0, no = 4), s(40, "D", 10 * m, true, 4))
        val h = Sleep.detect(x, listOf(0, 12 * m), 500 * m, 0, night)!!
        assertEquals(12 * m, h.awakeAt); assertEquals("k", h.options[0].first)
        assertEquals("B" to 2 * m, h.options[0].second.let { it.track to it.pos })
        assertEquals("C" to 2 * m, h.options[1].second.let { it.track to it.pos }); assertEquals(4, h.options[2].second.no)
        assertNull("schon beantwortet", Sleep.detect(x, listOf(12 * m), 500 * m, 40 * m, night))
        assertNull("tagsüber", Sleep.detect(x, listOf(12 * m), 500 * m, 0) { 15 })
        assertNull("selbst gestoppt", Sleep.detect(x, listOf(40 * m), 500 * m, 0, night))
        assertNull("kurz danach wach", Sleep.detect(x, listOf(12 * m, 50 * m), 500 * m, 0, night))
        assertNull("noch keine Stunde her", Sleep.detect(x, listOf(12 * m), 60 * m, 0, night))
        // Morgens weitergehört: die Nacht bleibt trotzdem auffindbar
        assertNotNull(Sleep.detect(x + s(490, "E", 0), listOf(12 * m, 489 * m), 500 * m, 0, night))
    }
    @Test fun schuettelnBrauchtZweiKraeftigeStoesse() {
        var n = 0; val d = ShakeDetector { n++ }
        for (i in 0..50) d.feed(3f, 9.8f, 2f, 10_000L + i * 60); assertEquals(0, n)
        d.feed(25f, 0f, 0f, 20_000); d.feed(25f, 0f, 0f, 20_050); assertEquals(0, n); d.feed(-25f, 0f, 0f, 20_300); assertEquals(1, n)
        d.feed(25f, 0f, 0f, 40_000); d.feed(25f, 0f, 0f, 45_000); assertEquals(1, n)
    }

    private var on = true; private var plays = 0; private var toene = 0; private var out = setOf("bt")
    private val audio get() = RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)
    private fun warte(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun left() = SleepTimer.state.value?.let { it.at - SleepTimer.clock() } ?: -1

    companion object { private var base = 1_800_000_000_000L }
    @org.junit.After fun echteUhr() { SleepTimer.cancel(); SleepTimer.clock = { System.currentTimeMillis() } }
    @Before fun attrappe() {
        Store.update { it.copy(series = DEFAULT_SERIES) }
        base += 100_000_000L; val from = base; SleepTimer.clock = { from + android.os.SystemClock.uptimeMillis() }
        SleepTimer.playing = { on }; SleepTimer.play = { plays++; on = true; SleepTimer.onState(true, false) }; SleepTimer.pause = { on = false; SleepTimer.onState(false, false) }; SleepTimer.outputs = { out }
        SleepTimer.chime = { toene++ }; Store.update { it.copy(chime = true, fade = true) }
        SleepTimer.cancel(); SleepTimer.play(); plays = 0; warte(5_000)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 10, 0)
    }
    private fun vol() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    private fun headset(p: Boolean) { on = p; SleepTimer.onState(p, false) }

    @Test fun pauseAmKopfhoererVerlaengert() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100)
        assertTrue(SleepTimer.warning.value); assertEquals(6, vol())
        headset(false); warte(1_000); assertEquals("erst der Ton", 1 to 0, toene to plays); warte(600); assertEquals(1, plays); assertTrue(on); assertFalse(SleepTimer.warning.value); assertEquals(10, vol()); assertTrue(left() > 9 * m)
    }
    @Test fun schuettelnVerlaengert() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100); SleepTimer.onShake()
        assertEquals(10, vol()); assertTrue(left() > 9 * m); assertTrue(on)
    }
    @Test fun kopfhoererWegSpieltNichtUeberLautsprecher() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100)
        out = emptySet(); headset(false); warte(1_500)
        assertEquals(0, plays); assertFalse(on); assertNull(SleepTimer.state.value); assertEquals(10, vol())
    }
    @Test fun kapitelwechselVerlaengertNicht() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100)
        headset(false); warte(300); headset(true); warte(2_000)
        assertTrue(SleepTimer.warning.value); assertEquals(0, plays); assertTrue(left() < 2 * m)
    }
    @Test fun ohneReaktionStoppUndPlayGibtZehnMinuten() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100); SleepTimer.fire(); warte(3_000)
        assertFalse(on); assertEquals(10, vol()); assertNull(SleepTimer.state.value)
        warte(60_000); headset(true); assertTrue(left() > 9 * m)
    }
    @Test fun normalePauseBleibtPause() {
        SleepTimer.startMinutes(30); headset(false); warte(2_000); assertFalse(on); assertEquals(0, plays); assertTrue(left() > 28 * m)
    }
    @Test fun leiseMinuteEndetVonSelbst() {
        SleepTimer.startMinutes(2); warte(60_500); SleepTimer.warn(); warte(31_000); assertEquals(3, vol()); assertTrue(on)
        warte(30_000); assertFalse(on); assertNull(SleepTimer.state.value); warte(2_000); assertEquals(10, vol()); assertEquals(0, plays)
        SleepTimer.onShake(); assertEquals(1, plays); assertTrue(on); assertTrue(left() > 9 * m)
    }
    @Test fun spaetesPlayStelltKeinenTimer() {
        SleepTimer.startMinutes(2); SleepTimer.fire(); warte(16 * m); headset(true); assertNull(SleepTimer.state.value)
    }
    @Test fun plusZehnKommtZurRestzeitDazu() {
        SleepTimer.startMinutes(20); SleepTimer.more(); assertTrue(left() > 29 * m)
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100); SleepTimer.more(); assertTrue(left() in 9 * m..10 * m); assertEquals(10, vol())
        SleepTimer.startEpisode("k"); SleepTimer.more(); assertTrue(left() in 9 * m..10 * m)
    }
    @Test fun kapitelwechselGenauBeimLeiserwerden() {
        SleepTimer.startMinutes(2); warte(60_100); on = false; SleepTimer.warn(); warte(500); assertFalse(SleepTimer.warning.value)
        on = true; warte(1_500); assertTrue(SleepTimer.warning.value); assertEquals(6, vol())
        warte(60_000); assertFalse(on); assertNull(SleepTimer.state.value); warte(2_000); assertEquals(10, vol())
    }
    @Test fun pausiertBeimLeiserwerdenBleibtStill() {
        SleepTimer.startMinutes(2); warte(60_100); on = false; SleepTimer.warn(); warte(70_000)
        assertFalse(SleepTimer.warning.value); assertEquals(0, plays); assertEquals(10, vol())
    }

    private fun knopf(p: Boolean, track: String, edge: Boolean = false) { on = p; SleepTimer.onState(p, edge, track) }
    @Test fun schnellPauseUndPlayVerlaengertAuch() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100)
        knopf(false, "A"); warte(400); knopf(true, "A"); warte(2_000)
        assertEquals(1, toene); assertEquals(0, plays); assertTrue(on); assertTrue(left() > 9 * m); assertEquals(10, vol())
    }
    @Test fun echterKapitelwechselBleibtStumm() {
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100)
        knopf(false, "A"); warte(300); knopf(true, "B"); warte(1_000); knopf(false, "B", edge = true); warte(300); knopf(true, "B"); warte(1_000)
        assertEquals(0, toene); assertTrue(SleepTimer.warning.value); assertTrue(left() < 2 * m)
    }
    @Test fun jedesVerlaengernKlingtNurDasStellenNicht() {
        SleepTimer.startMinutes(30); assertEquals(0, toene); SleepTimer.more(); assertEquals(1, toene)
        SleepTimer.startMinutes(2); SleepTimer.warn(); warte(100); SleepTimer.onShake(); assertEquals(2, toene)
        SleepTimer.fire(); warte(5_000); headset(true); assertEquals(3, toene); assertTrue(left() > 9 * m)
        Store.update { it.copy(chime = false) }; SleepTimer.more(); assertEquals(3, toene)
        assertFalse(Core.fromJson(Core.toJson(Store.data.value)).chime)
    }
    @Test fun tonIstLeiseUndOhneKnacken() {
        val x = Chime.samples().map { it.toInt() }; assertTrue(x.max() in 3_000..12_000)
        assertTrue(kotlin.math.abs(x.first()) < 50 && kotlin.math.abs(x.last()) < 50); assertTrue(x.zipWithNext { a, b -> kotlin.math.abs(a - b) }.max() < 1_600)
        Chime.play()
    }

    @Test fun spaetBemerkterStoppVerschiebtDieNachtNicht() {
        Night.init(RuntimeEnvironment.getApplication()); val t0 = 1_700_000_000_000L; val e = Episode("ddf", "001/x", "x", "Teil 1", null, 0, 600_000, t0, trackNo = 1, totalTracks = 9)
        fun n(pos: Long, on: Boolean) = NowPlaying("Teil 1", "x", "001/x", 600_000, null, pos, on)
        Night.observe(n(0, true), e, t0); Night.observe(n(60_000, false), e, t0 + 7 * 60 * m)
        val f = Night::class.java.getDeclaredField("samples").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val l = (f.get(Night) as List<Sample>).last(); assertTrue(l.end); assertEquals(t0 + 60_000, l.at)
    }
}
