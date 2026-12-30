package de.hoerspielmerker

import org.json.JSONArray
import org.json.JSONObject

/** Reine Merk-Logik ohne Android, damit sie sich testen lässt. */
data class Series(val id: String, val name: String, val keywords: List<String>, val artistId: String? = null, val catalog: List<CatalogItem> = emptyList(),
    /** Wo das Laden der Folgenliste unterbrochen wurde („Künstlerindex:Versatz“), sonst null. */
    val resume: String? = null,
    /** Künstler einer bekannten Folge, aus der sich die ganze Serie laden lässt. Endung „!“: nur Alben mit passendem Namen. */
    val hint: String? = null,
    /** Zuletzt unter „Neu“ gewählte Unterreihe. */
    val group: String? = null)
/** Eine aus Spotify geteilte Folge. */
data class Shared(val item: CatalogItem, val artistId: String?, val artist: String)
data class Candidate(val id: String, val name: String, val image: String?, val example: String?)
data class CatalogItem(val uri: String, val name: String, val cover: String?, val date: String)
data class Spot(val track: String, val uri: String?, val pos: Long, val at: Long, val no: Int = 0, val why: String? = null)

data class Episode(
    val seriesId: String, val album: String, val artist: String,
    val track: String, val uri: String?, val pos: Long, val dur: Long, val at: Long,
    val albumUri: String? = null, val trackNo: Int = 0, val totalTracks: Int = 0,
    val cover: String? = null, val done: Boolean = false, val history: List<Spot> = emptyList(),
    val plays: Int = 0, val heardAt: Long = 0,
) {
    /** Noch nicht begonnen, etwa nach dem Zurücksetzen. */
    val fresh get() = track.isBlank() && !done
    val key get() = seriesId + "|" + album.lowercase()
}

data class NowPlaying(val track: String, val artist: String, val album: String, val dur: Long, val uri: String?, val pos: Long, val playing: Boolean)
/** Zuletzt gehörte Musik. key ist die Playlist oder das Album bei Spotify, sonst „album|Name“. */
data class Music(val key: String, val name: String, val cover: String?, val track: String, val artist: String, val uri: String?, val pos: Long, val at: Long, val shuffle: Boolean = false) {
    val known get() = key.startsWith("spotify:")
    val kind get() = when { ":playlist:" in key -> "Playlist"; ":artist:" in key -> "Künstler"; ":collection" in key -> "Deine Songs"; else -> "Album" }
}
data class Guard(val key: String, val track: String?, val pos: Long, val until: Long)
data class Data(val series: List<Series> = DEFAULT_SERIES, val episodes: Map<String, Episode> = emptyMap(), val rewindSec: Int = 10, val pending: List<String> = emptyList(), val notifyNew: Boolean = true, val fade: Boolean = true, val sleepAsk: Boolean = true, val lockScreen: Boolean = true, val music: List<Music> = emptyList(), val chime: Boolean = true, val autoNext: Boolean = true)

val DEFAULT_SERIES = listOf(
    Series("ddf", "Die drei ???", listOf("die drei ???", "drei fragezeichen")),
    Series("sherlock", "Sherlock Holmes", listOf("sherlock")),
    Series("sinclair", "John Sinclair", listOf("john sinclair", "sinclair")),
)

object Core {
    const val JUMP = 60_000L
    private const val NEW_SESSION = 30 * 60_000L

    fun match(series: List<Series>, album: String, artist: String, track: String): Series? {
        val fields = listOf(artist, album, track).map { it.lowercase() }
        val all = series.flatMap { s -> s.keywords.map { s to it.lowercase().trim() } }.filter { it.second.isNotEmpty() }
        val hit = all.filter { (_, k) -> fields.any { it.contains(k) } }.ifEmpty {
            // „Professor van Dusen“ passt auch auf „Professor Dr. Dr. Dr. Augustus van Dusen“.
            all.filter { (_, k) -> val w = k.split(" ").filter { it.isNotBlank() }; w.size > 1 && fields.any { f -> val have = f.split(Regex("[\\s,:;/()-]+")); w.all { it in have } } }
        }
        return hit.maxByOrNull { it.second.length }?.first
            // Von Hand hinzugefügte Folgen erkennt man am Albumnamen.
            ?: series.firstOrNull { s -> s.catalog.any { it.name.equals(album, true) } }
    }

    /** Übernimmt eine Beobachtung. Gibt dieselben Daten zurück, wenn nichts zu merken ist. */
    fun record(d: Data, n: NowPlaying, now: Long, guard: Guard?, step: Int = 0): Data {
        if (n.track.isBlank() || n.album.isBlank()) return d
        val s = match(d.series, n.album, n.artist, n.track) ?: return d
        val key = s.id + "|" + n.album.lowercase()
        val old = d.episodes[key]
        // Beim Weiterhören startet Spotify manchmal kurz am Anfang: das darf die Stelle nicht überschreiben.
        if (guard != null && guard.key == key && now < guard.until) {
            val there = (guard.track == null || guard.track == n.track) && n.pos >= guard.pos - 5_000
            if (!there) return d
        }
        if (old == null) {
            if (!n.playing) return d
            return d.put(Episode(s.id, n.album, n.artist, n.track, n.uri, n.pos, n.dur, now))
        }
        val same = old.track == n.track
        if (!n.playing && !(same && n.pos > 1_000)) return d
        // Nach dem Ende springt Spotify gern auf Track 1 zurück.
        if (old.done && n.pos < 15_000) return d

        val elapsed = (now - old.at).coerceAtLeast(0)
        val natural = if (same) n.pos >= old.pos - JUMP && n.pos <= old.pos + elapsed + JUMP
        else old.dur > 0 && old.pos >= old.dur - 30_000 && n.pos < 45_000
        // Beim Blättern durch Kapitel nur die Ausgangsstelle aufheben, nicht jedes Zwischenkapitel.
        val leafing = step != 0 && !same && old.history.firstOrNull()?.let { now - it.at < 120_000 } == true
        val push = !leafing && n.playing && old.track.isNotBlank() && !old.done && (!natural || elapsed > NEW_SESSION)
        // Pausiert meldet sich Spotify auch Stunden später noch. Gehört wurde nur so lange, wie die Stelle weitergerückt ist.
        val at = if (n.playing) now else (old.at + (n.pos - old.pos).coerceAtLeast(0)).coerceAtMost(now)
        val ep = old.copy(
            artist = n.artist, track = n.track, uri = n.uri ?: old.uri.takeIf { same }, pos = n.pos,
            dur = n.dur, at = at, trackNo = when {
                same -> old.trackNo
                step != 0 && old.trackNo > 0 && old.trackNo + step in 1..old.totalTracks -> old.trackNo + step
                // Läuft es normal weiter, ist es einfach das nächste Kapitel. Das spart eine Anfrage bei Spotify.
                natural && old.trackNo in 1 until old.totalTracks -> old.trackNo + 1
                else -> 0
            },
            history = if (push) addSpot(old.history, Spot(old.track, old.uri, old.pos, old.at, old.trackNo, if (natural) "vor einer Pause" else "vor dem Springen")) else old.history,
        )
        // Beim Hören abgehakt: einfach weiterlaufen lassen macht die Folge nicht wieder auf, neu anfangen schon.
        val again = !same && (old.trackNo == old.totalTracks && old.trackNo > 0 || part(n.track) == 1)
        val done = finished(ep) || (old.done && (!n.playing || (natural && elapsed <= NEW_SESSION && !again)))
        return d.put(if (done && !old.done) heard(ep, at) else ep.copy(done = done))
    }

    fun finished(e: Episode) = e.totalTracks > 0 && e.trackNo == e.totalTracks && e.dur > 0 && e.pos >= e.dur - 45_000

    fun heard(e: Episode, now: Long) = if (e.done) e else e.copy(done = true, plays = e.plays + 1, heardAt = now)

    /** Für den nächsten Durchlauf: Stelle weg, Zähler und Cover bleiben. */
    fun reset(e: Episode) = e.copy(track = "", uri = null, pos = 0, dur = 0, trackNo = 0, done = false, history = emptyList())

    fun resetSeries(d: Data, id: String) = d.copy(episodes = d.episodes.mapValues { (_, e) -> if (e.seriesId == id && e.done) reset(e) else e })

    fun fromCatalog(s: Series, c: CatalogItem) = Episode(s.id, c.name, "", "", null, 0, 0, 0, albumUri = c.uri, cover = c.cover)

    /** Alle noch nicht begonnenen Folgen, nach Folgennummer. Ohne Nummer zählt das Erscheinungsdatum. */
    fun freshOf(d: Data, s: Series): List<Episode> {
        val mine = d.episodes.values.filter { it.seriesId == s.id }
        val known = mine.map { it.key }.toSet()
        return (mine.filter { it.fresh } + s.catalog.map { fromCatalog(s, it) }.filter { it.key !in known }.distinctBy { it.key })
            .sortedWith(order(s))
    }

    private fun order(s: Series): Comparator<Episode> {
        val date = s.catalog.associate { it.name.lowercase() to it.date }
        return compareBy({ number(it.album) ?: Int.MAX_VALUE }, { if (number(it.album) == null) date[it.album.lowercase()].orEmpty().ifEmpty { "9999" } else "" }, { it.album.lowercase() })
    }

    /** Die nächste ungehörte Folge hinter dieser, in derselben Reihe. Eine angefangene zählt mit. */
    fun nextAfter(d: Data, key: String): Episode? {
        val s = d.series.firstOrNull { it.id == key.substringBefore("|") } ?: return null
        val uri = s.catalog.associate { it.name.lowercase() to it.uri }
        val mine = d.episodes.values.filter { it.seriesId == s.id }; val known = mine.map { it.key }.toSet()
        val g = groupsOf(d, s)
        val all = (mine + s.catalog.map { fromCatalog(s, it) }.filter { it.key !in known }.distinctBy { it.key }).filter { g[it.album.lowercase()] == g[key.substringAfter("|")] }.sortedWith(order(s))
        val at = all.indexOfFirst { it.key == key }; if (at < 0) return null
        val no = number(all[at].album)
        // Dieselbe Nummer noch einmal ist nur eine andere Ausgabe derselben Folge.
        return all.drop(at + 1).filter { no == null || number(it.album) != no }.map { it.copy(albumUri = it.albumUri ?: uri[it.album.lowercase()]) }.firstOrNull { !it.done && it.albumUri != null }
    }

    fun markHeard(d: Data, list: List<Episode>, now: Long) = d.copy(episodes = d.episodes + list.associate { it.key to heard(d.episodes[it.key] ?: it, now) })

    private val folge = Regex("(?:folge|fall|nr\\.?|teil|band)\\s*(\\d{1,4})", RegexOption.IGNORE_CASE)
    private val vorn = Regex("^\\D{0,3}(\\d{1,4})\\b")
    private val vorneFolge = Regex("^(?:folge|fall|nr\\.?)\\s*\\d", RegexOption.IGNORE_CASE)
    private fun numbered(album: String) = titel.any { it.containsMatchIn(album.trim()) } || vorneFolge.containsMatchIn(album.trim())

    const val MAIN = "Hauptserie"
    private val wort = Regex("[\\p{L}\\d?]+")
    private fun words(x: String) = wort.findAll(x.lowercase()).map { it.value }.toList()

    /** Name der Unterreihe vor der Nummer, etwa „Tonstudio Braun“; der Serienname selbst zählt nicht. */
    private fun sub(prefix: String, series: String): String? {
        val own = words(series).toSet()
        if (words(prefix).all { it in own }) return null
        val head = prefix.substringBefore(','); val rest = prefix.substringAfter(',', "").trim()
        return if (rest.isNotEmpty() && words(head).all { it in own }) rest else prefix
    }

    /**
     * Ordnet jedes Album (klein geschrieben) seiner Unterreihe zu, null steht für ein Special.
     * Manche Künstler führen mehrere Reihen, und jede hat ihre eigene Folge 1.
     */
    fun groupsOf(d: Data, s: Series): Map<String, String?> {
        val all = (s.catalog.map { it.name } + d.episodes.values.filter { it.seriesId == s.id }.map { it.album }).distinctBy { it.lowercase() }
        val raw = all.associateWith { a -> if (numbered(a)) MAIN else unter.find(a.trim())?.let { sub(it.groupValues[1].trim(), s.name) ?: MAIN } }
        // Einheitlich schreiben und erst ab drei Folgen als eigene Reihe führen.
        val real = raw.values.filterNotNull().filter { it != MAIN }.groupBy { words(it) }.filterValues { it.size >= 3 }.mapValues { it.value.first() }
        val out = raw.map { (a, g) ->
            a.lowercase() to when (g) {
                MAIN -> MAIN
                null -> { val w = words(a); real.entries.filter { (k, _) -> w.take(k.size) == k }.maxByOrNull { it.key.size }?.value }
                else -> real[words(g)]
            }
        }.toMap()
        // Hat eine Reihe überwiegend keine Nummern, gibt es bei ihr keine Specials.
        return if (out.values.count { it == null } * 2 > all.size) out.mapValues { it.value ?: MAIN } else out
    }

    /** Hauptserie zuerst, dann nach Größe. */
    fun rowsOf(groups: Map<String, String?>): List<String> =
        groups.values.filterNotNull().groupingBy { it }.eachCount().entries.sortedWith(compareBy({ it.key != MAIN }, { -it.value })).map { it.key }

    fun specialsOf(d: Data, s: Series): Set<String> = groupsOf(d, s).filterValues { it == null }.keys

    /** Ergänzt frisch abgefragte Alben. Gemeldet wird nur, was unbekannt und in den letzten 30 Tagen erschienen ist. */
    fun mergeNew(d: Data, id: String, items: List<CatalogItem>, today: java.time.LocalDate): Pair<Data, List<CatalogItem>> {
        val s = d.series.firstOrNull { it.id == id } ?: return d to emptyList()
        val names = s.catalog.map { it.name.lowercase() }.toSet() + d.episodes.values.filter { it.seriesId == id }.map { it.album.lowercase() }
        val uris = s.catalog.map { it.uri }.toSet()
        val new = items.filter { it.name.lowercase() !in names && it.uri !in uris }.distinctBy { it.name.lowercase() }
        if (new.isEmpty()) return d to emptyList()
        return d.copy(series = d.series.map { if (it.id == id) it.copy(catalog = it.catalog + new) else it }) to new.filter { recent(it, today) }
    }

    fun recent(c: CatalogItem, today: java.time.LocalDate): Boolean =
        runCatching { java.time.LocalDate.parse(c.date) }.getOrNull()?.let { it > today.minusDays(30) } ?: false

    /** Neu erschienene Folgen, die noch nicht angefangen oder abgehakt sind. */
    fun recentOf(d: Data, today: java.time.LocalDate): List<Episode> = d.series.flatMap { s ->
        s.catalog.filter { recent(it, today) }.sortedByDescending { it.date }.map { c -> val e = fromCatalog(s, c); d.episodes[e.key] ?: e }
    }.filter { it.fresh }

    fun number(album: String) = (folge.find(album) ?: vorn.find(album))?.groupValues?.get(1)?.toInt()

    private val titel = listOf(Regex("^(?:folge|fall|nr\\.?)\\s*0*(\\d{1,4})\\s*[:/\\-–.]\\s*(.+)$", RegexOption.IGNORE_CASE), Regex("^0*(\\d{1,4})\\s*[:/\\-–]\\s*(.+)$"))
    /** „Tonstudio Braun, Folge 1: Das Horror-Schloss“, auch „Classics Folge 2: …“ oder „…, Folge 1-6“. */
    private val unter = Regex("^(\\S.{2,70}?)[\\s,:/\\-–]+(?:folge|fall|nr\\.?|episode)\\s*0*(\\d{1,4}(?:\\s?[-–]\\s?\\d{1,4}\\b)?)\\s*(?:[:/\\-–.,]\\s*(.+))?$", RegexOption.IGNORE_CASE)

    /** „001/und der Super-Papagei“ wird zu („Folge 1“, „und der Super-Papagei“), eine Unterreihe steht mit vor der Nummer. */
    fun pretty(album: String, series: String = ""): Pair<String?, String> {
        titel.firstNotNullOfOrNull { it.find(album.trim()) }?.let { return "Folge ${it.groupValues[1]}" to it.groupValues[2] }
        val (vor, no, title) = unter.find(album.trim())?.destructured ?: return null to album
        val name = if (series.isEmpty()) vor.trim() else sub(vor.trim(), series)
        return if (title.isBlank()) "Folge $no" to (name ?: album) else listOfNotNull(name, "Folge $no").joinToString(", ") to title
    }

    private val kapitel = Regex("\\bkapitel\\s*0*(\\d{1,3})\\b", RegexOption.IGNORE_CASE)
    private val teilVorn = Regex("^\\W*teil\\s*0*(\\d{1,3})\\b", RegexOption.IGNORE_CASE)
    private val teilHinten = Regex("\\bteil\\s*0*(\\d{1,3})\\W*$", RegexOption.IGNORE_CASE)
    /** Kapitelnummer aus dem Titel, etwa „Teil 3 - Folge 5: Sturmnacht 1“. Nur zum Anzeigen; 0 heißt unbekannt. */
    fun part(track: String): Int = (kapitel.find(track) ?: teilVorn.find(track) ?: teilHinten.find(track))?.groupValues?.get(1)?.toInt() ?: 0

    fun partText(track: String, no: Int, total: Int = 0): String? {
        val x = if (no > 0) no else part(track)
        return if (x <= 0) null else if (total >= x) "Teil $x von $total" else "Teil $x"
    }

    /** Neueste zuerst, jede Playlist nur einmal. drop entfernt einen vorläufigen Eintrag. */
    fun putMusic(d: Data, m: Music, drop: String? = null) = d.copy(music = (listOf(m) + d.music.filter { it.key != m.key && it.key != drop }).take(20))

    fun addSpot(h: List<Spot>, s: Spot): List<Spot> {
        val last = h.firstOrNull()
        if (last != null && last.track == s.track && kotlin.math.abs(last.pos - s.pos) < JUMP) return h
        return (listOf(s) + h).take(10)
    }

    private val link = Regex("(?:open\\.spotify\\.com/(?:intl-[a-z-]+/)?|spotify:)(album|track|artist|playlist|episode|show)[/:]([A-Za-z0-9]{22})")
    /** Findet in geteiltem Text Art und Kennung, zum Beispiel („album“, „4aawy…“). */
    fun parseLink(text: String): Pair<String, String>? = link.find(text)?.let { it.groupValues[1] to it.groupValues[2] }

    /** Enthält nur das Album den Seriennamen, nicht der Künstler, dann soll auch nur nach Namen geladen werden. */
    fun artistToken(s: Series, artistId: String, artist: String, album: String): String {
        val byArtist = match(listOf(s.copy(catalog = emptyList())), "", artist, "") != null
        val byAlbum = match(listOf(s.copy(catalog = emptyList())), album, "", "") != null
        return if (!byArtist && byAlbum) "$artistId!" else artistId
    }

    /** Fügt eine Folge einer Serie hinzu; whole merkt zusätzlich die ganze Reihe zum Laden vor. */
    fun addShared(d: Data, id: String, name: String, x: Shared, whole: Boolean): Data {
        val old = d.series.firstOrNull { it.id == id } ?: Series(id, name, listOf(name.lowercase()))
        val token = x.artistId?.let { artistToken(old, it, x.artist, x.item.name) }
        var s = old.copy(catalog = (old.catalog.associateBy { it.name.lowercase() } + (x.item.name.lowercase() to x.item)).values.toList(), hint = old.hint ?: token)
        if (whole && token != null) {
            val ids = old.artistId?.split(",").orEmpty()
            if (ids.none { it.removeSuffix("!") == token.removeSuffix("!") }) s = s.copy(artistId = (ids + token).joinToString(","), resume = old.resume ?: "${ids.size}:0")
            if (!token.endsWith("!")) s = s.copy(keywords = (s.keywords + x.artist.lowercase()).distinct())
        }
        return d.copy(series = if (d.series.any { it.id == id }) d.series.map { if (it.id == id) s else it } else d.series + s)
    }

    fun Data.put(e: Episode) = copy(episodes = episodes + (e.key to e))

    fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    // ---- Speicherformat ----
    fun toJson(d: Data): String = JSONObject().apply {
        put("version", 1); put("rewind", d.rewindSec); put("pending", JSONArray(d.pending)); put("notifyNew", d.notifyNew); put("fade", d.fade); put("sleepAsk", d.sleepAsk); put("lockScreen", d.lockScreen); put("chime", d.chime); put("autoNext", d.autoNext)
        put("music", JSONArray(d.music.map { JSONObject().put("key", it.key).put("name", it.name).putOpt("cover", it.cover).put("track", it.track).put("artist", it.artist).putOpt("uri", it.uri).put("pos", it.pos).put("at", it.at).put("shuffle", it.shuffle) }))
        put("series", JSONArray(d.series.map { s ->
            JSONObject().put("id", s.id).put("name", s.name).put("keywords", JSONArray(s.keywords)).putOpt("artistId", s.artistId).putOpt("resume", s.resume).putOpt("hint", s.hint).putOpt("group", s.group)
                .put("catalog", JSONArray(s.catalog.map { JSONObject().put("uri", it.uri).put("name", it.name).putOpt("cover", it.cover).put("date", it.date) }))
        }))
        put("episodes", JSONArray(d.episodes.values.map { e ->
            JSONObject().put("s", e.seriesId).put("album", e.album).put("artist", e.artist).put("track", e.track).putOpt("uri", e.uri)
                .put("pos", e.pos).put("dur", e.dur).put("at", e.at).putOpt("albumUri", e.albumUri).put("no", e.trackNo).put("total", e.totalTracks)
                .putOpt("cover", e.cover).put("done", e.done).put("plays", e.plays).put("heardAt", e.heardAt)
                .put("history", JSONArray(e.history.map { JSONObject().put("track", it.track).putOpt("uri", it.uri).put("pos", it.pos).put("at", it.at).put("no", it.no).putOpt("why", it.why) }))
        }))
    }.toString()

    fun fromJson(text: String): Data {
        val o = JSONObject(text)
        val eps = o.getJSONArray("episodes").objects().map { e ->
            Episode(e.getString("s"), e.getString("album"), e.getString("artist"), e.getString("track"), e.str("uri"),
                e.getLong("pos"), e.getLong("dur"), e.getLong("at"), e.str("albumUri"), e.getInt("no"), e.getInt("total"), e.str("cover"), e.getBoolean("done"),
                e.getJSONArray("history").objects().map { Spot(it.getString("track"), it.str("uri"), it.getLong("pos"), it.getLong("at"), it.optInt("no"), it.str("why")) }, e.optInt("plays"), e.optLong("heardAt"))
        }
        return Data(o.getJSONArray("series").objects().map { s ->
            Series(s.getString("id"), s.getString("name"), s.getJSONArray("keywords").let { a -> List(a.length()) { a.getString(it) } }, s.str("artistId"),
                s.getJSONArray("catalog").objects().map { CatalogItem(it.getString("uri"), it.getString("name"), it.str("cover"), it.getString("date")) }, s.str("resume"), s.str("hint"), s.str("group"))
        }, eps.associateBy { it.key }, o.optInt("rewind", 10), o.optJSONArray("pending")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(), o.optBoolean("notifyNew", true), o.optBoolean("fade", true), o.optBoolean("sleepAsk", true), o.optBoolean("lockScreen", true),
            o.optJSONArray("music")?.objects()?.map { Music(it.getString("key"), it.getString("name"), it.str("cover"), it.getString("track"), it.getString("artist"), it.str("uri"), it.getLong("pos"), it.getLong("at"), it.optBoolean("shuffle")) } ?: emptyList(), o.optBoolean("chime", true), o.optBoolean("autoNext", true))
    }
}

fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
