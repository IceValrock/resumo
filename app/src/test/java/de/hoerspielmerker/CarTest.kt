package de.hoerspielmerker

import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Looper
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
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class CarTest {
    private fun c(n: String, cover: String? = null) = CatalogItem("spotify:album:$n", n, cover, "2000-01-01")
    private val sinclair = Series("sinclair", "John Sinclair", listOf("john sinclair"), catalog = (1..120).map { c("Folge $it: Haupt $it") } + (1..15).map { c("Tonstudio Braun, Folge $it: Braun $it") } + c("Einzelstück"))
    private val ddf = Series("ddf", "Die drei ???", listOf("die drei ???"), catalog = (1..12).map { c("Folge $it: Fall $it", "https://i.scdn.co/image/$it") })
    private val e = Episode("ddf", "Folge 5: Fall 5", "Die drei ???", "Teil 3", "spotify:track:x", 65_000, 200_000, 1_000, trackNo = 3, totalTracks = 20, cover = "https://i.scdn.co/image/5")
    private val d = Data(series = listOf(ddf, sinclair), episodes = mapOf(e.key to e))
    private val got = ArrayList<Episode>(); private val tunes = ArrayList<Music>(); private var call = false
    private val rock = Music("spotify:playlist:p", "Rock", null, "Lied", "Band", "spotify:track:l", 30_000, 5)
    private fun lied(on: Boolean) { Store.now.value = NowPlaying("Lied", "Band", "Platte", 180_000, null, 30_000, on); idle() }
    private fun title() = s.meta!!.getString(MediaMetadata.METADATA_KEY_TITLE)
    private lateinit var s: CarService
    private val state get() = s.state!!
    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun kids(id: String) = CarTree.children(d, id)!!

    @Before fun start() {
        Store.update { d }; Store.now.value = null; Store.message.value = null; CarService.start = { got.add(it) }; CarService.inCall = { call }; CarService.startMusic = { tunes.add(it) }
        RuntimeEnvironment.getApplication().getSharedPreferences("auto", 0).edit().clear().commit()
        s = Robolectric.buildService(CarService::class.java).create().get(); idle()
    }
    @After fun stop() { s.onDestroy(); Store.now.value = null; Store.message.value = null }

    @Test fun listen() {
        assertEquals(listOf("Weiterhören", "Nächste Folge", "Serien", "Musik"), kids("root").map { it.title })
        val o = kids("open").single(); assertEquals("5: Fall 5", o.title); assertEquals("Die drei ???, Teil 3 von 20 bei 1:05", o.sub); assertTrue(o.play); assertEquals(0.116, o.part!!, 0.001)
        assertEquals(listOf("1: Fall 1", "1: Haupt 1"), kids("next").map { it.title })
        val (a, b) = kids("series"); assertEquals("11 neu", a.sub)
        // Eine Reihe: Folgen direkt. Mehrere: erst die Reihe wählen.
        assertEquals(12, kids(a.id).size); assertEquals("Weiterhören", kids(a.id).first().head)
        assertEquals(listOf("Hauptserie", "Tonstudio Braun", "Specials"), kids(b.id).map { it.title })
        val main = kids(kids(b.id)[0].id); assertEquals(listOf("1: Haupt 1", "Folge 1 bis 50", "Folge 51 bis 100", "Folge 101 bis 150"), main.map { it.title })
        assertEquals(50, kids(main[2].id).size); assertEquals("51: Haupt 51", kids(main[2].id).first().title)
        assertEquals("Einzelstück", kids(kids(b.id)[2].id).single().title); assertEquals("1: Braun 1", kids(kids(b.id)[1].id).first().title)
        // Jeder abspielbare Eintrag lässt sich wiederfinden.
        fun walk(id: String): List<Node> = kids(id).flatMap { if (it.play) listOf(it) else walk(it.id) }
        val all = walk("root"); assertTrue(all.size > 140); all.forEach { assertNotNull(it.title, CarTree.episode(d, it.id)) }
        assertNull(CarTree.children(d, "quatsch")); assertNull(CarTree.episode(d, "open"))
    }
    @Test fun sprache() {
        assertEquals("Folge 5: Fall 5", CarTree.find(d, "")?.album); assertEquals("Folge 12: Fall 12", CarTree.find(d, "Die drei Fragezeichen Folge 12")?.album)
        assertEquals("Folge 5: Fall 5", CarTree.find(d, "die drei ???")?.album); assertEquals("Folge 7: Haupt 7", CarTree.find(d, "John Sinclair Folge 7")?.album)
        assertEquals("Tonstudio Braun, Folge 7: Braun 7", CarTree.find(d, "john sinclair tonstudio braun folge 7")?.album); assertEquals("Einzelstück", CarTree.find(d, "Einzelstück")?.album); assertNull(CarTree.find(d, "Helene Fischer"))
    }
    @Test fun nurAndroidAutoDarfLesen() {
        assertNotNull(s.onGetRoot("com.google.android.projection.gearhead", 1, null)); assertNull(s.onGetRoot("com.evil.app", 1, null))
    }
    @Test fun nachMusikWeiterhoeren() {
        // Musik läuft: wir zeigen das Hörspiel als pausiert und lassen die Musik in Ruhe.
        Store.now.value = NowPlaying("Lied", "Band", "Platte", 1, null, 1, true); idle()
        assertEquals(PlaybackState.STATE_PAUSED, state.state); assertEquals("Fall 5", s.meta!!.getString(MediaMetadata.METADATA_KEY_TITLE)); assertEquals(65_000, state.position)
        s.callback.onPause(); assertTrue(Store.now.value!!.playing)
        s.callback.onPlay(); idle(); assertEquals(e.key, got.single().key); assertEquals(PlaybackState.STATE_BUFFERING, state.state)
        Store.now.value = NowPlaying("Teil 3", "Die drei ???", e.album, 200_000, null, 66_000, true); idle()
        assertEquals(PlaybackState.STATE_PLAYING, state.state); assertEquals(2, state.customActions.size); assertTrue(state.actions and PlaybackState.ACTION_SEEK_TO != 0L)
        assertEquals("Die drei ???, Folge 5, Teil 3 von 20", s.meta!!.getString(MediaMetadata.METADATA_KEY_ARTIST))
    }
    @Test fun fehlerErscheintImAuto() {
        s.callback.onPlayFromMediaId(kids("next")[1].id, null); idle(); assertEquals("Folge 1: Haupt 1", got.single().album); assertTrue(got.single().fresh)
        Store.message.value = "Kaputt"; idle(); assertEquals(PlaybackState.STATE_ERROR, state.state); assertEquals("Kaputt", state.errorMessage); assertNull(Store.message.value)
        idle(9_000); assertEquals(PlaybackState.STATE_PAUSED, state.state)
        s.callback.onPlayFromSearch("Helene Fischer", null); idle(); assertEquals(PlaybackState.STATE_ERROR, state.state)
    }
    @Test fun nurBekannteCover() {
        val app = RuntimeEnvironment.getApplication(); val f = File(app.filesDir, "c.jpg").apply { writeText("bild") }
        Store.updateEpisode(e.key) { it.copy(cover = f.path) }
        val r = app.contentResolver; assertEquals("bild", r.openInputStream(CoverProvider.uri(f.path)!!)!!.reader().readText())
        assertThrows(FileNotFoundException::class.java) { r.openInputStream(CoverProvider.uri(File(app.filesDir, "data.json").path)!!) }
        assertTrue(CoverProvider.allowed(java.net.URL("https://i.scdn.co/x"))); assertFalse(CoverProvider.allowed(java.net.URL("https://boese-scdn.co/x"))); assertFalse(CoverProvider.allowed(java.net.URL("http://i.scdn.co/x")))
    }
    @Test fun musikImAuto() {
        val m = Music("spotify:playlist:p", "Rock", null, "Lied", "Band", "spotify:track:l", 30_000, 5)
        Store.update { it.copy(music = listOf(m)) }
        Store.now.value = NowPlaying("Teil 3", "Die drei ???", e.album, 200_000, null, 66_000, true); idle(); assertEquals(PlaybackState.STATE_PLAYING, state.state)
        val node = CarTree.children(Store.data.value, "music")!!.single(); assertEquals("Rock", node.title)
        s.callback.onPlayFromMediaId(node.id, null); idle(); assertEquals(m, tunes.single()); assertEquals(PlaybackState.STATE_BUFFERING, state.state)
        Store.now.value = NowPlaying("Lied", "Band", "Platte", 180_000, null, 30_000, true); idle()
        assertEquals(PlaybackState.STATE_PLAYING, state.state); assertEquals("Lied", s.meta!!.getString(MediaMetadata.METADATA_KEY_TITLE))
        Store.now.value = NowPlaying("Zweites", "Band", "Platte", 180_000, null, 0, true); idle(); assertEquals("Zweites", s.meta!!.getString(MediaMetadata.METADATA_KEY_TITLE))
        // Zurück zum Hörspiel, die Musik ist kein Hindernis.
        s.callback.onPlayFromMediaId(CarTree.children(Store.data.value, "open")!!.single().id, null); idle(); assertEquals(e.key, got.single().key); assertEquals("Fall 5", s.meta!!.getString(MediaMetadata.METADATA_KEY_TITLE))
    }

    @Test fun nachDemAnrufGehtDieMusikWeiter() {
        Store.update { it.copy(music = listOf(rock)) }; lied(true); assertEquals("Fall 5", title())
        call = true; lied(false); assertEquals("Lied", title()); assertEquals(PlaybackState.STATE_PAUSED, state.state)
        call = false; s.callback.onPlay(); idle(); assertTrue("kein Hörspiel", got.isEmpty()); lied(true); assertEquals("Lied", title())
        // Spotify hat sich während des Anrufs beendet: dann neu starten, aber die Musik.
        call = true; lied(false); Store.now.value = null; idle(); call = false; s.callback.onPlay(); idle(); assertTrue(got.isEmpty()); assertEquals(rock.key, tunes.single().key)
        s.callback.onPlay(); idle(); assertEquals("doppeltes Play ändert nichts", 1, tunes.size); assertTrue(got.isEmpty())
    }
    @Test fun anrufWirdErstKurzNachDerPauseGemeldet() {
        lied(true); lied(false); call = true; idle(2_000); call = false; s.callback.onPlay(); idle(); assertTrue(got.isEmpty()); assertEquals("Lied", title())
    }
    @Test fun selbstPausierteMusikLaesstDasHoerspielStarten() {
        lied(true); lied(false); idle(2_000); s.callback.onPlay(); idle(); assertEquals(e.key, got.single().key)
    }
    @Test fun nachNeuverbindungBleibtDieMusik() {
        Store.update { it.copy(music = listOf(rock.copy(at = 5_000))) }; s.callback.onPlayFromMediaId(CarTree.children(Store.data.value, "music")!!.single().id, null); lied(true); lied(false)
        s.onDestroy(); s = Robolectric.buildService(CarService::class.java).create().get(); idle(); assertEquals("Lied", title())
        // Lief danach noch ein Hörspiel, gilt wieder das.
        s.onDestroy(); Store.updateEpisode(e.key) { it.copy(at = 9_000) }; s = Robolectric.buildService(CarService::class.java).create().get(); idle(); assertEquals("Fall 5", title())
    }
    @Test fun zufallsKnopfNurBeiMusik() {
        val x = ArrayList<Boolean>(); CarService.shuffle = { m, on -> x.add(on); MusicLog.setShuffle(m.key, on) }
        Store.update { it.copy(music = listOf(rock)) }; s.callback.onPlayFromMediaId(CarTree.children(Store.data.value, "music")!!.single().id, null); lied(true)
        assertEquals("Zufallswiedergabe einschalten", state.customActions.last().name.toString()); s.callback.onCustomAction("shuffle", null); idle()
        assertEquals("Zufallswiedergabe ausschalten", state.customActions.last().name.toString()); s.callback.onCustomAction("shuffle", null); assertEquals(listOf(true, false), x)
    }

    @Test fun einTippWechseltHinUndHer() {
        fun knoepfe() = state.customActions.map { it.action }
        assertFalse("ohne Musik kein Knopf", "other" in knoepfe()); Store.update { it.copy(music = listOf(rock)) }
        Store.now.value = NowPlaying("Teil 3", "Die drei ???", e.album, 200_000, null, 66_000, true); idle(); assertEquals(listOf("other", "back", "forward"), knoepfe())
        s.callback.onCustomAction("other", null); idle(); assertEquals(rock.key, tunes.single().key); assertEquals(PlaybackState.STATE_BUFFERING, state.state)
        s.callback.onCustomAction("other", null); idle(); assertTrue("während des Wechsels gesperrt", got.isEmpty())
        lied(true); assertEquals("Lied", title()); assertEquals(listOf("other", "shuffle"), knoepfe())
        s.callback.onCustomAction("other", null); idle(); assertEquals(e.key, got.single().key); assertEquals("Fall 5", title())
        // Musik läuft direkt aus Spotify: auch dann ist der Weg zum Hörspiel nur ein Tipp auf Play.
        Store.now.value = NowPlaying("Teil 3", "Die drei ???", e.album, 200_000, null, 66_000, true); idle(); lied(true); assertEquals("Fall 5", title()); assertEquals(listOf("other"), knoepfe())
    }
}
