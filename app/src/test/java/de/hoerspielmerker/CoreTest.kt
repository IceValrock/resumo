package de.hoerspielmerker

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CoreTest {
    private val MIN = 60_000L
    private fun n(track: String, pos: Long, album: String = "Folge 1", artist: String = "Die drei ???", dur: Long = 10 * MIN, playing: Boolean = true) = NowPlaying(track, artist, album, dur, "spotify:track:$track", pos, playing)
    private fun Data.rec(x: NowPlaying, now: Long, g: Guard? = null) = Core.record(this, x, now, g)
    private val k = "ddf|folge 1"

    @Test fun erkenntSerien() {
        fun m(a: String, al: String = "x") = Core.match(DEFAULT_SERIES, al, a, "t")?.id
        assertEquals("ddf", m("Die drei ???")); assertEquals("sinclair", m("John Sinclair")); assertEquals("sherlock", m("Arthur Conan Doyle", "Sherlock Holmes: Folge 3"))
        assertNull(m("Rammstein"))
    }
    @Test fun musikUndAndereSerieLassenStelleStehen() {
        val d = Data().rec(n("A", 5 * MIN), 0).rec(n("Song", 0, "Mutter", "Rammstein"), MIN).rec(n("S", 0, "Folge 9", "John Sinclair"), 2 * MIN)
        assertEquals(5 * MIN, d.episodes[k]!!.pos); assertEquals(2, d.episodes.size)
    }
    @Test fun normalesHoerenErzeugtKeineFruehereStelle() {
        var d = Data(); for (i in 0..59) d = d.rec(n("A", i * 10_000L), i * 10_000L)
        d = d.rec(n("B", 2_000), 602_000)
        assertEquals("B", d.episodes[k]!!.track); assertTrue(d.episodes[k]!!.history.isEmpty())
    }
    @Test fun versehentlicherNeustartHebtAlteStelleAuf() {
        val d = Data().rec(n("C", 4 * MIN), 0).rec(n("A", 1_000), MIN)
        assertEquals("C", d.episodes[k]!!.history.single().track); assertEquals(4 * MIN, d.episodes[k]!!.history.single().pos)
    }
    @Test fun weiterhoerenUeberschreibtStelleNicht() {
        val g = Guard(k, "C", 4 * MIN, 60_000); val d = Data().rec(n("C", 4 * MIN), 0)
        assertEquals(d, d.rec(n("A", 500), 5_000, g)); assertEquals(d, d.rec(n("C", 500), 6_000, g))
        assertEquals(4 * MIN + 3_000, d.rec(n("C", 4 * MIN + 3_000), 9_000, g).episodes[k]!!.pos)
    }
    @Test fun letzterTeilZuEndeIstGehoertUndBleibtEs() {
        var d = Data().rec(n("Z", 9 * MIN), 0)
        d = d.copy(episodes = d.episodes.mapValues { it.value.copy(trackNo = 5, totalTracks = 5) }).rec(n("Z", 10 * MIN - 5_000), 55_000)
        assertTrue(d.episodes[k]!!.done); assertEquals(d, d.rec(n("A", 0, playing = false), 70_000)); assertEquals(d, d.rec(n("A", 2_000), 72_000))
    }
    @Test fun speichernUndLaden() {
        val d = Data().rec(n("C", 4 * MIN), 0).rec(n("A", 1_000), MIN)
        assertEquals(d, Core.fromJson(Core.toJson(d)))
    }

    @Test fun durchlauf() {
        val s = Series("ddf", "Die drei ???", listOf("die drei ???"), "a", listOf("Folge 10: J", "Folge 2: B", "001/A").map { CatalogItem("u$it", it, null, "2000") })
        var d = Data(series = listOf(s)); val f = Core.freshOf(d, s)
        assertEquals(listOf("001/A", "Folge 2: B", "Folge 10: J"), f.map { it.album })
        d = Core.markHeard(d, f.take(2), 5)
        assertEquals(1, Core.freshOf(d, s).size); assertEquals(1, d.episodes["ddf|folge 2: b"]!!.plays)
        d = Core.resetSeries(d, "ddf"); assertEquals(3, Core.freshOf(d, s).size)
        d = d.rec(n("A", 3_000, "Folge 2: B"), 10); val e = d.episodes["ddf|folge 2: b"]!!
        assertFalse(e.fresh); assertTrue(e.history.isEmpty()); assertEquals(1, e.plays); assertEquals("uFolge 2: B", e.albumUri)
        assertNull(Core.number("Die drei ???")); assertEquals(175, Core.number("Folge 175: Schattenwelt"))
    }

    @Test fun schoeneTitel() {
        assertEquals("Folge 1" to "und der Super-Papagei", Core.pretty("001/und der Super-Papagei"))
        assertEquals("Folge 175" to "Schattenwelt", Core.pretty("Folge 175: Schattenwelt"))
        assertEquals(null to "Rom - Berlin", Core.pretty("Rom - Berlin")); assertEquals("Folge 0" to "X", Core.pretty("000/X"))
    }
    @Test fun naechstesKapitelOhneAnfrage() {
        fun start(no: Int) = Data().rec(n("A", 10 * MIN - 9_000), 0).let { d -> d.copy(episodes = d.episodes.mapValues { it.value.copy(trackNo = no, totalTracks = 5) }) }
        assertEquals(4, start(3).rec(n("B", 1_000), 10_000).episodes[k]!!.trackNo)
        assertEquals(0, start(5).rec(n("B", 1_000), 10_000).episodes[k]!!.trackNo)
        assertEquals(0, start(3).rec(n("B", 5 * MIN), 10_000).episodes[k]!!.trackNo)
        val d = Data(series = listOf(Series("a", "A", listOf("a"), "x", listOf(CatalogItem("u", "n", null, "")), "0:40")))
        assertEquals(d, Core.fromJson(Core.toJson(d)))
    }
    @Test fun vanDusen() {
        val s = listOf(Series("v", "Professor van Dusen", listOf("professor van dusen")))
        assertEquals("v", Core.match(s, "Folge 1", "Professor Dr. Dr. Dr. Augustus van Dusen", "t")?.id)
        assertNull(Core.match(s, "Folge 1", "Professor Zamorra", "van")) 
        val r = org.json.JSONObject("""{"artists":{"items":[{"id":"1","name":"Augustus van Dusen","images":[{"url":"x"}]}]},"albums":{"items":[{"name":"Fall 1","images":[{"url":"y"}],"artists":[{"id":"2","name":"Autor"}]},{"name":"Fall 2","artists":[{"id":"1","name":"Augustus van Dusen"}]},{"name":"Mix","artists":[{"id":"0LyfQWJT6nXafLPZqxe9Of","name":"Various Artists"}]},null]}}""")
        assertEquals(listOf(Candidate("2", "Autor", "y", "Fall 1"), Candidate("1", "Augustus van Dusen", "x", "Fall 2")), Player.candidates(r))
    }

    @Test fun geteilteFolge() {
        val id = "4aawyAB9vmqN3uQ7FjRGTy"
        assertEquals("album" to id, Core.parseLink("Hör mal: https://open.spotify.com/intl-de/album/$id?si=abc"))
        assertEquals("track" to id, Core.parseLink("spotify:track:$id")); assertNull(Core.parseLink("https://example.com"))
        val x = Shared(CatalogItem("u", "Fall 1: Test", null, ""), "art", "Professor van Dusen")
        val one = Core.addShared(Data(), "n", "Van Dusen", x, false).series.last()
        assertEquals("art", one.hint); assertNull(one.artistId); assertNull(one.resume); assertEquals(1, one.catalog.size)
        val all = Core.addShared(Data(series = listOf(one)), "n", "", x, true).series.single()
        assertEquals("art", all.artistId); assertEquals("0:0", all.resume); assertEquals(1, all.catalog.size)
        // Künstler ist der Autor: nur Alben mit dem Seriennamen laden. Eine schon geladene Reihe bleibt erhalten.
        val y = Shared(CatalogItem("v", "Van Dusen: Fall 2", null, ""), "autor", "Autor")
        val two = Core.addShared(Data(series = listOf(all.copy(resume = null))), "n", "", y, true).series.single()
        assertEquals("art,autor!", two.artistId); assertEquals("1:0", two.resume); assertFalse("autor" in two.keywords)
        val z = Core.addShared(Data(), "n", "Krimi", Shared(CatalogItem("w", "Stille Nacht", null, ""), null, "Various Artists"), false)
        assertEquals("n", Core.match(z.series, "Stille Nacht", "Irgendwer", "Teil 1")?.id)
        val d = z.copy(pending = listOf("x")); assertEquals(d, Core.fromJson(Core.toJson(d)))
    }

    @Test fun specialsUndNeuerscheinungen() {
        fun c(n: String, date: String = "2001-01-01") = CatalogItem("u$n", n, null, date)
        val s = Series("ddf", "Die drei ???", listOf("die drei ???"), "a", listOf("001/A", "Folge 2: B", "003/C", "Winter-Fälle", "12 Kurzgeschichten").map { c(it) })
        val d = Data(series = listOf(s))
        assertEquals(setOf("winter-fälle", "12 kurzgeschichten"), Core.specialsOf(d, s))
        assertTrue(Core.specialsOf(d, s.copy(catalog = listOf(c("Mord"), c("Gift"), c("Fall 1: X")))).isEmpty())
        val today = java.time.LocalDate.of(2026, 12, 26)
        val (n, new) = Core.mergeNew(d, "ddf", listOf(c("004/Neu", "2026-12-16"), c("Altes Extra", "1999-01-01"), c("001/A", "2026-12-20"), c("Jahr", "2026")), today)
        assertEquals(listOf("004/Neu"), new.map { it.name }); assertEquals(8, n.series.single().catalog.size)
        assertTrue(Core.mergeNew(n, "ddf", listOf(c("004/Neu", "2026-12-16")), today).second.isEmpty())
        assertEquals(listOf("004/Neu"), Core.recentOf(n, today).map { it.album })
        assertTrue(Core.recentOf(Core.markHeard(n, Core.recentOf(n, today), 1), today).isEmpty())
    }

    @Test fun kapitelBlaettern() {
        var d = Data().rec(n("A", 5 * MIN), 0); d = d.copy(episodes = d.episodes.mapValues { it.value.copy(trackNo = 3, totalTracks = 9) })
        d = Core.record(d, n("B", 500), 2_000, null, 1); assertEquals(4, d.episodes[k]!!.trackNo)
        d = Core.record(d, n("D", 500), 5_000, null, 2); assertEquals(6, d.episodes[k]!!.trackNo)
        d = Core.record(d, n("C", 500), 8_000, null, -1); assertEquals(5, d.episodes[k]!!.trackNo)
        assertEquals(listOf("A"), d.episodes[k]!!.history.map { it.track }) // nur die Ausgangsstelle
        assertEquals(0, Core.record(d, n("X", 500), 9_000, null, 7).episodes[k]!!.trackNo)
        // Großer Sprung im selben Kapitel: alte Stelle bleibt erreichbar
        val j = Data().rec(n("A", 1 * MIN), 0).rec(n("A", 8 * MIN), 1_000); assertEquals(1 * MIN, j.episodes[k]!!.history.single().pos)
    }

    @Test fun teilAusDemTitel() {
        assertEquals("Teil 3", Core.partText("Teil 3 - Folge 5: Sturmnacht 1", 0)); assertEquals("Teil 7 von 20", Core.partText("egal", 7, 20))
        assertEquals("Teil 12", Core.partText("001 - und der Super-Papagei (Teil 12)", 0)); assertEquals("Teil 4", Core.partText("Sturmnacht Teil 1 - Kapitel 04", 0))
        assertNull(Core.partText("Das Urteil 5 Jahre", 0)); assertNull(Core.partText("Folge 5: Sturmnacht 1", 0))
    }
    @Test fun abgehaktBleibtAbgehaktWaehrendEsLaeuft() {
        val s = DEFAULT_SERIES.first(); fun n(t: String, p: Long, play: Boolean = true) = NowPlaying(t, s.name, "005/und der Test", 180_000, null, p, play)
        var d = Core.record(Data(), n("Teil 3", 60_000), 1_000_000, null); val k = d.episodes.keys.single()
        d = Core.markHeard(d, listOf(d.episodes[k]!!), 1_005_000)
        d = Core.record(d, n("Teil 3", 70_000), 1_010_000, null); assertTrue(d.episodes[k]!!.done)
        d = Core.record(d, n("Teil 3", 175_000), 1_115_000, null); d = Core.record(d, n("Teil 4", 20_000), 1_140_000, null); assertTrue(d.episodes[k]!!.done); assertEquals(1, d.episodes[k]!!.plays)
        val still = d
        d = Core.record(still, n("Teil 1", 20_000), 1_150_000, null); assertFalse("neu angefangen", d.episodes[k]!!.done)
        d = Core.record(still, n("Teil 4", 30_000), 1_140_000 + 24 * 3_600_000L, null); assertFalse("am nächsten Tag weitergehört", d.episodes[k]!!.done)
    }
    @Test fun gruendeDerFrueherenStellen() {
        val s = DEFAULT_SERIES.first(); fun n(t: String, p: Long) = NowPlaying(t, s.name, "005/und der Test", 180_000, null, p, true)
        var d = Core.record(Data(), n("Teil 3", 60_000), 1_000_000, null); d = Core.record(d, n("Teil 9", 5_000), 1_010_000, null)
        assertEquals("vor dem Springen", Core.fromJson(Core.toJson(d)).episodes.values.single().history.single().why)
    }

    @Test fun unterreihen() {
        fun c(n: String) = CatalogItem(n, n, null, "2000")
        val names = listOf("Folge 1: Im Nachtclub der Vampire (Remastered)", "Folge 2: Die Totenkopf-Insel (Remastered)", "Folge 3: Achterbahn ins Jenseits", "Geist, John", "John Sinclair, Folge 4: Damona",
            "Tonstudio Braun, Folge 1: Das Horror-Schloss im Spessart", "Tonstudio Braun, Folge 2: X", "Tonstudio Braun, Folge 3: Y", "Tonstudio Braun - Klänge des Schreckens",
            "Classics Folge 1: Der Anfang", "Classics Folge 2: Mörder aus dem Totenreich", "Classics, Folge 3: Z", "Sinclair Academy, Folge 1: Belphegor - Der Fluch", "Sinclair Academy, Folge 2: Onna - Die X", "Sinclair Academy, Folge 3: A",
            "Sinclair, Staffel 1: Dead Zone, Folge 1: Ruine", "Sinclair, Staffel 1: Dead Zone, Folge 2: B", "Sinclair, Staffel 1: Dead Zone, Folge 3: C", "Nur einmal, Folge 7: Q")
        val s = Series("j", "john sinclair", listOf("john sinclair"), catalog = names.map(::c)); val g = Core.groupsOf(Data(series = listOf(s)), s)
        fun of(x: String) = g.filterValues { it == x }.size
        assertEquals(4, of(Core.MAIN)); assertEquals(4, of("Tonstudio Braun")); assertEquals(3, of("Classics")); assertEquals(3, of("Sinclair Academy")); assertEquals(3, of("Staffel 1: Dead Zone"))
        assertEquals(setOf("geist, john", "nur einmal, folge 7: q"), Core.specialsOf(Data(series = listOf(s)), s))
        assertEquals("Tonstudio Braun, Folge 1" to "Das Horror-Schloss im Spessart", Core.pretty(names[5])); assertEquals("Folge 4" to "Damona", Core.pretty(names[4], "john sinclair"))
        assertEquals("Classics, Folge 2" to "Mörder aus dem Totenreich", Core.pretty(names[10])); assertEquals("Staffel 1: Dead Zone, Folge 1" to "Ruine", Core.pretty(names[15], "john sinclair"))
        assertEquals("Folge 1-6" to "Sinclair, Staffel 2: Underworld", Core.pretty("Sinclair, Staffel 2: Underworld, Folge 1-6"))
        // Eine Serie ohne Unterreihen bleibt, wie sie ist.
        val ddf = DEFAULT_SERIES.first().copy(catalog = listOf(c("001/und der Papagei"), c("Folge 2: Y"), c("Adventskalender")))
        assertEquals(setOf(Core.MAIN, null), Core.groupsOf(Data(series = listOf(ddf)), ddf).values.toSet())
        assertEquals("Classics", Core.fromJson(Core.toJson(Data(series = listOf(s.copy(group = "Classics"))))).series.single().group)
    }

    @Test fun ohneNummerNachDatum() {
        val s = Series("x", "Test", listOf("test"), catalog = listOf("Zuerst" to "1999-05-01", "Folge 2: B" to "2020-01-01", "Aber später" to "2010", "Folge 1: A" to "2021-01-01", "Ohne Datum" to "").map { (n, d) -> CatalogItem(n, n, null, d) })
        assertEquals(listOf("Folge 1: A", "Folge 2: B", "Zuerst", "Aber später", "Ohne Datum"), Core.freshOf(Data(series = listOf(s)), s).map { it.album })
    }

    @Test fun spaeteMeldungInDerPauseZaehltNichtAlsGehoert() {
        val h = 3_600_000L; fun n(pos: Long, on: Boolean) = NowPlaying("Teil 3", "Die drei ???", "001/Test", 180_000, null, pos, on)
        var d = Core.record(Data(), n(20_000, true), h, null); val k = d.episodes.keys.single()
        d = Core.record(d, n(28_000, false), h + 8_000, null); assertEquals(h + 8_000, d.episodes[k]!!.at)
        d = Core.record(d, n(28_000, false), 8 * h, null); assertEquals("sieben Stunden später", h + 8_000, d.episodes[k]!!.at); assertEquals(28_000, d.episodes[k]!!.pos)
        d = Core.record(d, n(25_000, false), 8 * h, null); assertEquals(h + 8_000, d.episodes[k]!!.at)
        d = Core.record(d, n(28_000, true), 8 * h + 5_000, null); assertEquals(8 * h + 5_000, d.episodes[k]!!.at)
    }
}
