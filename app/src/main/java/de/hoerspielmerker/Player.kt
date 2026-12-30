package de.hoerspielmerker

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

object Player {
    private var job: Job? = null

    /** Vom Auto aus darf nichts auf dem Handy aufgehen; dort fehlen Blick und Hände dafür. */
    private var nextQuiet = false
    private var quiet = false
    fun inCar(f: () -> Unit) { nextQuiet = true; try { f() } finally { nextQuiet = false } }

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        quiet = nextQuiet
        job = Store.scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { Store.message.value = e.message ?: "Das hat nicht geklappt." }
        }
    }

    fun toggle() { val c = ListenerService.instance ?: return; own(); if (SleepTimer.warning.value) SleepTimer.cancel(); 
        // Der Knopf tut immer das, was gerade auf ihm steht, auch bei schnellem Doppeltippen.
        val on = Store.now.value?.playing ?: c.isPlaying()
        if (on) c.pauseNow() else c.controller?.transportControls?.play()
        c.expect(!on)
    }

    /** Über die eigenen Knöpfe übersprungene Kapitel, bis das neue Kapitel beobachtet wurde. */
    var step = 0

    private fun own(auto: Boolean = false) { SleepTimer.own(); if (!auto) Night.awake() }

    fun seekTo(pos: Long) { own(); ListenerService.instance?.controller?.transportControls?.seekTo(pos.coerceAtLeast(0)) }

    fun seekBy(ms: Long) {
        val n = ListenerService.instance?.current() ?: return
        if (n.dur > 0 && n.pos + ms >= n.dur) next() else seekTo(n.pos + ms)
    }

    fun next() { own(); MusicLog.skipping(); if (ListenerService.instance?.current()?.let { AutoNext.skip(it) } == true) return; ListenerService.instance?.controller?.transportControls?.let { step++; it.skipToNext() } }

    /** Wie überall üblich: erst an den Kapitelanfang, gleich noch einmal getippt zum vorigen Kapitel. */
    fun previous() {
        val s = ListenerService.instance ?: return; val n = s.current() ?: return
        if (n.pos > 3_000) seekTo(0) else s.controller?.transportControls?.let { own(); MusicLog.skipping(); step--; it.skipToPrevious() }
    }

    /** Weiterhören an der gemerkten oder einer früheren Stelle. */
    fun resume(e: Episode, spot: Spot? = null, auto: Boolean = false) = run {
        own(auto); InOrder.story()
        val track = spot?.track ?: e.track
        val uri = if (spot != null) spot.uri else e.uri
        val from = spot?.pos ?: e.pos
        val pos = (from - Store.data.value.rewindSec * 1000L).coerceAtLeast(0)
        // Die bisherige Stelle bleibt erhalten, auch wenn man zu einer früheren springt.
        if (spot != null) Store.updateEpisode(e.key) { it.copy(history = Core.addSpot(it.history, Spot(it.track, it.uri, it.pos, it.at, it.trackNo, "vor dem Springen"))) }
        
        val svc = ListenerService.instance
        val cur = svc?.current()
        if (cur != null && cur.track == track && cur.album.equals(e.album, true)) {
            Store.updateEpisode(e.key) { it.copy(done = false) }
            svc.controller?.transportControls?.apply { seekTo(pos); play() }
            svc.expect(true)
            return@run
        }
        Store.updateEpisode(e.key) { it.copy(done = false) }
        if (!AutoNext.busy) MusicLog.capture()
        val guard = Guard(e.key, track, pos, System.currentTimeMillis() + 60_000)
        Store.guard = guard
        try {
            if (Spotify.connected) {
                try {
                    val album = e.albumUri ?: uri?.let { trackInfo(it).optJSONObject("album")?.str("uri") }
                    if (uri != null || (album != null && (spot?.no ?: e.trackNo) > 0)) { play(album, uri, pos, spot?.no ?: e.trackNo); return@run }
                } catch (x: ApiError) { if (x.code != 429) Store.message.value = x.message }
            }
            if (quiet) direct(uri, track, pos) else manual(e, track, uri, pos)
        } finally { settle(guard, track) }
    }

    /** Musik dort weiter, wo sie unterbrochen wurde: dieselbe Playlist, dasselbe Lied, dieselbe Stelle. */
    fun music(m: Music) = run {
        own()
        ListenerService.instance?.remember()
        MusicLog.starting(m); InOrder.music(m)
        val svc = ListenerService.instance; val cur = svc?.current()
        if (cur != null && cur.track == m.track && cur.artist == m.artist) { svc.controller?.transportControls?.play(); svc.expect(true); return@run }
        if (Spotify.connected) try {
            if (m.known) {
                // Bei Künstlern erlaubt Spotify kein bestimmtes Lied, und manches Lied ist inzwischen aus der Playlist verschwunden.
                val at = m.uri.takeIf { ":artist:" !in m.key }
                try { play(m.key, at, if (at != null) m.pos else 0, shuffle = m.shuffle) }
                catch (x: ApiError) { if (at == null || x.code !in 400..404 || x.code == 401) throw x; play(m.key, null, 0, shuffle = m.shuffle) }
                return@run
            }
            if (m.uri != null) { play(null, m.uri, m.pos); return@run }
        } catch (x: ApiError) { if (quiet && x.code != 429) throw x }
        val target = if (m.known) m.key else m.uri
        if (quiet) direct(target, null, 0)
        else { openSpotify(target ?: ("spotify:search:" + Uri.encode("${m.artist} ${m.track}"))); Store.message.value = "Tippe in Spotify auf Play." }
    }

    /** Zufallswiedergabe umschalten. Läuft die Musik gerade nicht, gilt es ab dem nächsten Start. */
    fun shuffle(m: Music, on: Boolean, live: Boolean) {
        MusicLog.setShuffle(m.key, on)
        if (live) Store.scope.launch {
            try {
                if (!Spotify.connected) throw ApiError(0, "Dafür muss Spotify in den Einstellungen verbunden sein.")
                Spotify.call("PUT", "/me/player/shuffle?state=$on")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { MusicLog.setShuffle(m.key, !on); Store.message.value = e.message ?: "Das hat nicht geklappt." }
        }
    }

    /** Folge von vorn. */
    fun startFresh(e: Episode, auto: Boolean = false) = run {
        own(auto); InOrder.story()
        if (!AutoNext.busy) MusicLog.capture()
        try {
            if (Spotify.connected && e.albumUri != null) { play(e.albumUri, null, 0); return@run }
        } catch (x: ApiError) { if (x.code != 429 && !auto) throw x }
        if (quiet) { direct(e.albumUri, null, 0); return@run }
        openSpotify(e.albumUri ?: ("spotify:search:" + Uri.encode(e.album))); Store.message.value = "Tippe in Spotify auf Play, ab dann merke ich mit."
    }

    private suspend fun settle(g: Guard, track: String) {
        repeat(20) {
            val n = ListenerService.instance?.current()
            if (n != null && n.playing && n.track == track && n.pos >= g.pos - 5_000) { if (Store.guard === g) Store.guard = null; return }
            delay(500)
        }
    }

    private suspend fun play(album: String?, track: String?, pos: Long, no: Int = 0, shuffle: Boolean = false) {
        val body = JSONObject().put("position_ms", pos)
        if (album != null) { body.put("context_uri", album); if (track != null) body.put("offset", JSONObject().put("uri", track)) else if (no > 0) body.put("offset", JSONObject().put("position", no - 1)) }
        else body.put("uris", org.json.JSONArray(listOf(track)))
        val dev = device()
        // Zufallswiedergabe würde Kapitel durcheinanderbringen. Klappt es hier nicht, holt InOrder es nach, sobald das Hörspiel läuft.
        runCatching { Spotify.call("PUT", "/me/player/shuffle?state=$shuffle&device_id=$dev") }
        SleepTimer.own()
        Spotify.call("PUT", "/me/player/play?device_id=$dev", body)
    }

    private suspend fun device(): String {
        var launched = false
        repeat(9) {
            val list = Spotify.call("GET", "/me/player/devices").optJSONArray("devices")?.objects().orEmpty().filter { it.str("id") != null && !it.optBoolean("is_restricted") }
            val d = list.firstOrNull { it.optBoolean("is_active") } ?: list.firstOrNull { it.optString("type") == "Smartphone" }
            if (d != null) return d.getString("id")
            if (!launched) { launched = true; if (quiet) wake() else openSpotify(null) }
            delay(2_000)
        }
        throw ApiError(0, "Spotify meldet sich nicht. Öffne Spotify kurz und versuche es noch einmal.")
    }

    /** Weckt den zuletzt benutzten Player per Medientaste, ohne etwas auf den Bildschirm zu holen. */
    private fun wake() {
        val am = Store.app.getSystemService(android.media.AudioManager::class.java)
        if (am.isMusicActive) return
        SleepTimer.own()
        for (a in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) am.dispatchMediaKeyEvent(android.view.KeyEvent(a, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
    }

    /** Ohne Web-API im Auto: Spotify den Titel direkt über seine Medien-Sitzung nennen, falls es das anbietet. */
    private suspend fun direct(uri: String?, track: String?, pos: Long) {
        val c = ListenerService.instance?.controller
        if (uri == null || c == null || (c.playbackState?.actions ?: 0) and android.media.session.PlaybackState.ACTION_PLAY_FROM_URI == 0L)
            throw ApiError(0, "Spotify ist gerade nicht erreichbar. Starte Spotify kurz und versuche es noch einmal.")
        c.transportControls.playFromUri(Uri.parse(uri), null)
        repeat(30) {
            val n = ListenerService.instance?.current()
            if (n != null && n.playing && (track == null || n.track == track)) { if (pos > 0) c.transportControls.seekTo(pos); return }
            delay(500)
        }
        throw ApiError(0, "Spotify hat die Folge nicht gestartet. Versuche es noch einmal.")
    }

    private fun openSpotify(uri: String?) {
        val i = if (uri != null) Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(SPOTIFY) else Store.app.packageManager.getLaunchIntentForPackage(SPOTIFY)
        try { Store.app.startActivity(i!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { throw ApiError(0, "Spotify ist nicht installiert.") }
    }

    /** Ohne Web-API: Titel öffnen, warten bis er läuft, dann spulen. */
    private suspend fun manual(e: Episode, track: String, uri: String?, pos: Long) {
        openSpotify(uri ?: e.albumUri ?: ("spotify:search:" + Uri.encode("${e.album} $track")))
        Store.message.value = "Tippe in Spotify auf „$track“. Ich springe dann zu ${Core.time(pos)}."
        repeat(120) {
            val s = ListenerService.instance; val n = s?.current()
            if (n != null && n.playing && n.track == track) { s.controller?.transportControls?.seekTo(pos); return }
            delay(500)
        }
    }

    private suspend fun trackInfo(uri: String) = Spotify.call("GET", "/tracks/" + uri.substringAfterLast(':'))

    /** Holt Kapitelnummer, Album und Cover nach, damit „gehört“ und Weiterhören funktionieren. */
    suspend fun enrich(e: Episode) {
        try {
            val t = if (e.uri?.startsWith("spotify:track:") == true) trackInfo(e.uri)
            else Spotify.call("GET", "/me/player/currently-playing").optJSONObject("item")?.takeIf { it.str("name") == e.track } ?: return
            val a = t.optJSONObject("album") ?: return
            val cover = a.optJSONArray("images")?.objects()?.firstOrNull()?.str("url")
            a.optJSONArray("artists")?.objects()?.firstOrNull { it.str("id") != VARIOUS }?.let { ar ->
                Store.update { d -> d.copy(series = d.series.map { s -> if (s.id == e.seriesId && s.hint == null) s.copy(hint = Core.artistToken(s, ar.getString("id"), ar.optString("name"), e.album)) else s }) }
            }
            Store.updateEpisode(e.key) {
                if (it.track != e.track) it.copy(albumUri = a.str("uri"), totalTracks = a.optInt("total_tracks"), cover = cover ?: it.cover)
                else it.copy(uri = it.uri ?: t.str("uri"), albumUri = a.str("uri"), trackNo = t.optInt("track_number"), totalTracks = a.optInt("total_tracks"), cover = cover ?: it.cover)
            }
        } catch (x: CancellationException) { throw x } catch (x: Exception) { /* Merken funktioniert auch ohne diese Angaben. */ }
    }

    private fun image(o: JSONObject) = o.optJSONArray("images")?.objects()?.let { l -> l.getOrNull(1) ?: l.firstOrNull() }?.str("url")
    private const val VARIOUS = "0LyfQWJT6nXafLPZqxe9Of" // „Various Artists“

    /** Sucht Künstler und Alben, damit man die richtige Reihe selbst auswählen kann. */
    var search: suspend (String) -> List<Candidate> = { q ->
        val r = Spotify.call("GET", "/search?type=artist,album&limit=10&q=" + Uri.encode(q))
        candidates(r)
    }

    fun candidates(r: JSONObject): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()
        r.optJSONObject("albums")?.optJSONArray("items")?.objects().orEmpty().forEach { al ->
            val ar = al.optJSONArray("artists")?.objects()?.firstOrNull() ?: return@forEach
            val id = ar.str("id") ?: return@forEach
            if (id != VARIOUS && id !in out) out[id] = Candidate(id, ar.optString("name"), image(al), al.optString("name"))
        }
        r.optJSONObject("artists")?.optJSONArray("items")?.objects().orEmpty().forEach { ar ->
            val id = ar.str("id") ?: return@forEach
            out[id] = out[id]?.let { it.copy(image = image(ar) ?: it.image) } ?: Candidate(id, ar.optString("name"), image(ar), null)
        }
        return out.values.toList()
    }

    private val tried = HashSet<String>()
    /** Holt für neue Serien nur die erste Seite, damit ein Cover da ist. Der Rest lädt beim Öffnen der Serie. */
    suspend fun fillCovers() {
        if (!Spotify.connected || Spotify.blockedUntil("list") != null) return
        Store.data.value.series.filter { it.catalog.isEmpty() && tried.add(it.id + it.artistId) }.forEach { loadCatalog(it.id, false, firstPageOnly = true) {}.join() }
    }

    val status = MutableStateFlow<String?>(null)

    /** Holt Titel, Cover und Künstler zu einem geteilten Link. Eine einzige Anfrage. */
    var lookup: suspend (String) -> Shared = { text ->
        val (type, id) = Core.parseLink(text) ?: throw ApiError(0, "In dem geteilten Text steckt kein Link zu einer Spotify-Folge.")
        when (type) {
            "playlist" -> throw ApiError(0, "Das ist eine Playlist. Teile bitte das Album, also die Folge selbst.")
            "episode", "show" -> throw ApiError(0, "Das ist ein Podcast. Dort merkt sich Spotify die Stelle selbst.")
            "artist" -> throw ApiError(0, "Das ist ein Künstler. Teile bitte eine Folge von ihm.")
        }
        try {
            val a = if (type == "album") Spotify.call("GET", "/albums/$id") else Spotify.call("GET", "/tracks/$id").getJSONObject("album")
            val ar = a.optJSONArray("artists")?.objects()?.firstOrNull()
            Shared(CatalogItem(a.getString("uri"), a.getString("name"), image(a), a.optString("release_date")), ar?.str("id")?.takeIf { it != VARIOUS }, ar?.optString("name") ?: "")
        } catch (e: ApiError) {
            // Gesperrt oder nicht verbunden: die öffentliche Vorschau reicht für eine einzelne Folge.
            if (e.code != 429 && e.code != 401) throw e
            if (type == "track") throw ApiError(429, "Das ist ein einzelnes Kapitel. Teile bitte das ganze Album, das geht sofort.", e.waitSec)
            fromPreview(id, Spotify.preview(type, id))
        }
    }

    fun fromPreview(id: String, o: JSONObject) =
        Shared(CatalogItem("spotify:album:$id", o.str("title")?.takeIf { it.isNotBlank() } ?: throw ApiError(0, "Spotify hat zu diesem Link keinen Titel geliefert."), o.str("thumbnail_url"), ""), null, "")

    /** Künstler einer von Hand hinzugefügten Folge, um daraus die ganze Reihe zu laden. */
    private suspend fun artistFromEpisode(s: Series): String? {
        val c = s.catalog.firstOrNull { it.uri.startsWith("spotify:album:") } ?: return null
        val ar = patient("/albums/" + c.uri.substringAfterLast(':')).optJSONArray("artists")?.objects()?.firstOrNull { it.str("id") != VARIOUS } ?: return null
        return Core.artistToken(s, ar.getString("id"), ar.optString("name"), c.name)
    }
    private val loading = Mutex()

    /** Wartet kurze Bremsen von Spotify ab, statt aufzugeben. */
    private suspend fun patient(path: String): JSONObject {
        repeat(4) {
            try { return Spotify.call("GET", path) } catch (e: ApiError) {
                if (e.code != 429 || e.waitSec > 90) throw e
                status.value = "Spotify macht kurz Pause, es geht gleich von selbst weiter."
                delay((e.waitSec + 1) * 1000); status.value = null
            }
        }
        return Spotify.call("GET", path)
    }

    /**
     * Lädt alle Folgen der gewählten Künstler. Jede Seite wird sofort gespeichert, nach einer Unterbrechung
     * geht es dort weiter. Meldet null oder den Grund, warum es nicht ging.
     */
    fun loadCatalog(id: String, refresh: Boolean, firstPageOnly: Boolean = false, onEnd: (String?) -> Unit) = Store.scope.launch {
        var error: String? = null
        try {
            loading.withLock {
                val s = Store.data.value.series.firstOrNull { it.id == id } ?: return@withLock
                if (!refresh && s.catalog.isNotEmpty() && s.resume == null) return@withLock
                val ids = s.artistId ?: s.hint ?: artistFromEpisode(s) ?: patient("/search?type=artist&limit=10&q=" + Uri.encode(s.name)).optJSONObject("artists")?.optJSONArray("items")?.objects().orEmpty()
                    .firstOrNull { a -> Core.match(listOf(s), "", a.optString("name"), "") != null }?.str("id")
                    ?: throw ApiError(0, "Zu „${s.name}“ habe ich keine eindeutige Reihe gefunden. Tippe auf „Reihe bei Spotify wählen“.")
                val artists = ids.split(",")
                var (index, offset) = (s.resume ?: "0:0").split(":").map { it.toInt() }
                val singles = LinkedHashMap<String, CatalogItem>()
                while (index < artists.size) {
                    val page = patient("/artists/${artists[index].removeSuffix("!")}/albums?include_groups=album,single&limit=10&offset=$offset")
                    val items = page.optJSONArray("items")?.objects().orEmpty()
                    val found = LinkedHashMap<String, CatalogItem>()
                    val onlyNamed = artists[index].endsWith("!")
                    items.forEach { a ->
                        val u = a.str("uri") ?: return@forEach
                        if (onlyNamed && Core.match(listOf(s.copy(catalog = emptyList())), a.optString("name"), "", "") == null) return@forEach
                        // Kurze Singles sind meist Titelmusik; nur zeigen, wenn es sonst nichts gibt.
                        val short = a.optString("album_type") == "single" && a.optInt("total_tracks", 99) < 4
                        (if (short) singles else found)[a.optString("name").lowercase()] = CatalogItem(u, a.optString("name"), image(a), a.optString("release_date"))
                    }
                    if (items.isEmpty() || page.isNull("next") || offset >= 1000) { index++; offset = 0 } else offset += 10
                    val next = if (index < artists.size) "$index:$offset" else null
                    val still = store(id, s.artistId, ids, found, next)
                    if (!still) return@withLock
                    if (firstPageOnly && found.isNotEmpty()) return@withLock
                    if (next != null) delay(3_000)
                }
                if (Store.data.value.series.firstOrNull { it.id == id }?.catalog?.isEmpty() == true) {
                    if (singles.isEmpty()) error = "Spotify liefert zu dieser Auswahl keine Folgen. Wähle eine andere Reihe." else store(id, ids, ids, singles, null)
                }
            }
        } catch (x: CancellationException) { throw x } catch (x: ApiError) {
            error = if (x.code == 429) "${x.message} Danach lädt die Liste weiter, wenn du die Serie öffnest. Hören und Merken gehen trotzdem: Starte die Folge einfach in Spotify." else x.message
        } catch (x: Exception) { error = "Folgen konnten nicht geladen werden. Besteht eine Internetverbindung?" }
        finally { status.value = null; onEnd(error) }
    }

    /** Die zuletzt erschienenen Alben, eine Anfrage je Künstler. */
    suspend fun newest(s: Series): List<CatalogItem> = s.artistId.orEmpty().split(",").filter { it.isNotEmpty() }.flatMap { token ->
        Spotify.call("GET", "/artists/${token.removeSuffix("!")}/albums?include_groups=album&limit=10&offset=0").optJSONArray("items")?.objects().orEmpty()
            .filter { !token.endsWith("!") || Core.match(listOf(s.copy(catalog = emptyList())), it.optString("name"), "", "") != null }
            .mapNotNull { a -> a.str("uri")?.let { CatalogItem(it, a.optString("name"), image(a), a.optString("release_date")) } }
    }

    /** Ergänzt die Liste. false, wenn inzwischen eine andere Reihe gewählt oder die Serie gelöscht wurde. */
    private fun store(id: String, before: String?, ids: String, found: Map<String, CatalogItem>, next: String?): Boolean {
        var ok = false
        Store.update { d ->
            ok = false
            d.copy(series = d.series.map { s ->
                if (s.id != id || (s.artistId != ids && s.artistId != before)) s
                else { ok = true; s.copy(artistId = ids, catalog = (s.catalog.associateBy { it.name.lowercase() } + found).values.toList(), resume = next) }
            })
        }
        return ok
    }
}
