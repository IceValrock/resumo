package de.hoerspielmerker

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Merkt sich, welche Playlist oder welches Album zuletzt als Musik lief.
 * Lied und Stelle meldet das Handy selbst. Nur die Playlist kennt allein Spotify; danach wird sparsam gefragt.
 */
object MusicLog {
    data class Source(val key: String, val name: String, val cover: String?, val shuffle: Boolean)

    private var source: Source? = null
    private var draft: String? = null // vorläufiger Eintrag, bis die Playlist bekannt ist
    private var last: NowPlaying? = null
    private var lastAt = 0L
    private var savedAt = 0L
    private var askedAt = 0L
    private var askedFor: String? = null // Lied der letzten gültigen Antwort
    private var fails = 0
    private var doubt = false // selbst weitergesprungen, vielleicht in eine andere Playlist
    private var drawing: String? = null
    private var job: Job? = null

    // Austauschbar für Tests
    var clock: () -> Long = { System.currentTimeMillis() }
    var art: () -> android.graphics.Bitmap? = { ListenerService.instance?.art() }
    var ask: suspend () -> Source? = { if (Spotify.connected && Spotify.blockedUntil("play") == null) fetch() else null }

    fun reset() { job?.cancel(); source = null; draft = null; last = null; lastAt = 0; savedAt = 0; askedAt = 0; askedFor = null; fails = 0; doubt = false; drawing = null; skipUntil = 0 }

    private var expected: Pair<Music, Long>? = null

    /** Wir starten die Playlist selbst, dann muss niemand bei Spotify nachfragen. */
    fun starting(m: Music) { expected = if (m.known) m to clock() else null }

    fun setShuffle(key: String, on: Boolean) {
        source = source?.let { if (it.key == key) it.copy(shuffle = on) else it }
        Store.update { d -> d.copy(music = d.music.map { if (it.key == key) it.copy(shuffle = on) else it }) }
    }

    /** Wir haben die Zufallswiedergabe wieder eingeschaltet; eine Antwort von vorher kann noch „aus“ sagen. */
    fun shuffled() { source?.let { setShuffle(it.key, true) } }

    private var skipUntil = 0L
    /** Mit unseren eigenen Knöpfen geblättert: bleibt dieselbe Playlist, also keine Rückfrage nötig. */
    fun skipping() { skipUntil = clock() + 10_000 }

    /** Ein Hörspiel läuft: Die Musik davor ist abgeschlossen. */
    fun leave() { if (last != null) { val a = askedAt; reset(); askedAt = a } }

    fun observe(n: NowPlaying) {
        if (n.track.isBlank() || n.uri?.startsWith("spotify:episode:") == true) return // Podcasts merkt sich Spotify selbst
        val old = last; val now = clock()
        // Wer nicht spielt, zählt nur im Moment des Anhaltens; spätere Meldungen ändern nichts mehr.
        if (!n.playing && (old?.playing != true || old.track != n.track)) return
        val fresh = old == null || now - lastAt > 30 * 60_000
        if (fresh) { source = null; draft = null; askedFor = null; fails = 0; doubt = false }
        val changed = fresh || old!!.track != n.track
        val natural = old != null && old.dur > 0 && old.pos + (now - lastAt) >= old.dur - 15_000
        val paused = old?.playing == true && !n.playing
        val own = expected?.takeIf { n.playing && it.first.track == n.track && now - it.second < 60_000 }?.first
        last = n; lastAt = now
        if (changed && !fresh && !natural && now > skipUntil) doubt = true
        if (own != null) {
            expected = null; draft = null; doubt = false; fails = 0; askedAt = now; askedFor = n.track
            source = Source(own.key, own.name, own.cover, Store.data.value.music.firstOrNull { it.key == own.key }?.shuffle ?: own.shuffle)
        }
        val gap = now - askedAt
        // Unbekannt: gleich, bei Misserfolg bald noch einmal, danach jede Minute. Sonst reicht es alle zehn Minuten.
        val need = n.playing && !(job?.isActive == true && gap < 20_000) && when {
            source == null -> gap > when (fails) { 0 -> 5_000; 1 -> 8_000; else -> 60_000 }
            doubt -> gap > 60_000
            else -> changed && gap > 600_000
        }
        if (own != null || changed || paused || now - savedAt > 60_000) save(n)
        else if (n.playing && draft != null) picture(draft!!)
        if (need) { askedAt = now; job?.cancel(); job = Store.scope.launch { refresh() } }
    }

    private suspend fun refresh() {
        val s = try { ask() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (s == null) { fails++; return }
        source = s; fails = 0; doubt = false; askedFor = last?.track
        last?.let { save(it, if (it.playing) clock() else lastAt) }
    }

    private fun save(n: NowPlaying, at: Long = clock()) {
        val s = source; savedAt = at
        val key = s?.key ?: ("album|" + n.album.ifBlank { n.track })
        // Während die Playlist noch unbekannt ist, je Sitzung nur einen vorläufigen Eintrag führen.
        val drop = draft?.takeIf { it != key }
        draft = if (s == null) key else null
        val known = Store.data.value.music.firstOrNull { it.key == key }?.cover
        Store.update { Core.putMusic(it, Music(key, s?.name ?: n.album.ifBlank { n.track }, s?.cover ?: known, n.track, n.artist, n.uri, n.pos, savedAt, s?.shuffle ?: false), drop) }
        if (s == null) picture(key)
    }

    /** Solange die Playlist unbekannt ist, kommt das Cover vom Handy selbst. */
    private fun picture(key: String) {
        if (drawing == key || Store.data.value.music.firstOrNull { it.key == key }?.let { it.cover == null } != true) return
        val b = art() ?: return
        drawing = key
        Store.scope.launch {
            val f = withContext(Dispatchers.IO) { runCatching {
                val dir = File(Store.app.filesDir, "covers").apply { mkdirs() }
                val used = Store.data.value.music.mapNotNull { it.cover }.toSet()
                dir.listFiles { x -> x.name.startsWith("musik-") && x.path !in used }?.forEach { it.delete() }
                File(dir, "musik-${Integer.toHexString(key.hashCode())}.jpg").also { x -> x.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) } }.path
            }.getOrNull() }
            if (f != null) Store.update { d -> d.copy(music = d.music.map { if (it.key == key && it.cover == null) it.copy(cover = f) else it }) }
            drawing = null
        }
    }

    /** Kurz bevor wir selbst die Musik ablösen: genaue Stelle und, falls noch unklar, die Playlist festhalten. */
    suspend fun capture() {
        val n = ListenerService.instance?.current() ?: return
        if (Core.match(Store.data.value.series, n.album, n.artist, n.track) != null || n.track.isBlank() || n.uri?.startsWith("spotify:episode:") == true) return
        if (last == null && !n.playing) return
        if (n.playing || last?.track != n.track) lastAt = clock()
        last = n
        if (askedFor != n.track) { askedAt = clock(); withTimeoutOrNull(2_500) { refresh() } }
        save(n, if (n.playing) clock() else lastAt)
    }

    private suspend fun fetch(): Source? {
        val o = Spotify.call("GET", "/me/player")
        val item = o.optJSONObject("item") ?: return null
        // Spotify hinkt beim Wechsel kurz hinterher; eine Antwort zum vorigen Lied würde die falsche Playlist zeigen.
        if (last?.let { it.track != item.optString("name") } == true) return null
        val album = item.optJSONObject("album")
        val pic = album?.optJSONArray("images")?.objects()?.let { it.getOrNull(1) ?: it.firstOrNull() }?.str("url")
        val shuffle = o.optBoolean("shuffle_state")
        val key = o.optJSONObject("context")?.str("uri") ?: album?.str("uri") ?: return null
        // Schon bekannt: Name und Bild wiederverwenden.
        Store.data.value.music.firstOrNull { it.key == key && it.name != "Playlist" }?.let { return Source(key, it.name, it.cover ?: pic, shuffle) }
        if (key == album?.str("uri")) return Source(key, album.optString("name"), pic, shuffle)
        if (":collection" in key) return Source(key, "Lieblingssongs", pic, shuffle)
        val (type, id) = key.split(":").takeLast(2).let { it[0] to it[1] }
        val p = try { Spotify.preview(type, id) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val title = p?.str("title") ?: ListenerService.instance?.controller?.queueTitle?.toString()?.takeIf { it.isNotBlank() }
        return Source(key, title ?: if (type == "artist") item.optJSONArray("artists")?.objects()?.firstOrNull()?.optString("name") ?: "Künstler" else "Playlist", p?.str("thumbnail_url") ?: pic, shuffle)
    }
}
