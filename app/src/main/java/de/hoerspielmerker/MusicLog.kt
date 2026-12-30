package de.hoerspielmerker

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    private var askedFor: String? = null
    private var job: Job? = null

    // Austauschbar für Tests
    var clock: () -> Long = { System.currentTimeMillis() }
    var ask: suspend () -> Source? = { if (Spotify.connected && Spotify.blockedUntil("play") == null) fetch() else null }

    fun reset() { job?.cancel(); source = null; draft = null; last = null; lastAt = 0; savedAt = 0; askedAt = 0; askedFor = null }

    /** Ein Hörspiel läuft: Die Musik davor ist abgeschlossen. */
    fun leave() { if (last != null) { val a = askedAt; reset(); askedAt = a } }

    fun observe(n: NowPlaying) {
        if (n.track.isBlank() || n.uri?.startsWith("spotify:episode:") == true) return // Podcasts merkt sich Spotify selbst
        val old = last; val now = clock()
        // Wer nicht spielt, zählt nur im Moment des Anhaltens; spätere Meldungen ändern nichts mehr.
        if (!n.playing && (old?.playing != true || old.track != n.track)) return
        val fresh = old == null || now - lastAt > 30 * 60_000
        if (fresh) { source = null; draft = null; askedFor = null }
        val changed = fresh || old!!.track != n.track
        val natural = old != null && old.dur > 0 && old.pos + (now - lastAt) >= old.dur - 15_000
        val paused = old?.playing == true && !n.playing
        last = n; lastAt = now
        val gap = now - askedAt
        // Neue Musik: gleich. Selbst weitergesprungen: vielleicht andere Playlist. Sonst reicht alle zehn Minuten.
        val need = n.playing && askedFor != n.track && (fresh && gap > 20_000 || source == null && gap > 60_000 || changed && gap > if (natural) 600_000 else 120_000)
        if (changed || paused || now - savedAt > 60_000) save(n)
        if (need) { askedAt = now; askedFor = n.track; job?.cancel(); job = Store.scope.launch { refresh() } }
    }

    private suspend fun refresh() {
        val s = try { ask() } catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: return
        source = s
        last?.let { save(it, if (it.playing) clock() else lastAt) }
    }

    private fun save(n: NowPlaying, at: Long = clock()) {
        val s = source; savedAt = at
        val key = s?.key ?: ("album|" + n.album.ifBlank { n.track })
        // Während die Playlist noch unbekannt ist, je Sitzung nur einen vorläufigen Eintrag führen.
        val drop = draft?.takeIf { it != key }
        draft = if (s == null) key else null
        Store.update { Core.putMusic(it, Music(key, s?.name ?: n.album.ifBlank { n.track }, s?.cover, n.track, n.artist, n.uri, n.pos, savedAt, s?.shuffle ?: false), drop) }
    }

    /** Kurz bevor wir selbst die Musik ablösen: genaue Stelle und, falls noch unklar, die Playlist festhalten. */
    suspend fun capture() {
        val n = ListenerService.instance?.current() ?: return
        if (Core.match(Store.data.value.series, n.album, n.artist, n.track) != null || n.track.isBlank() || n.uri?.startsWith("spotify:episode:") == true) return
        if (last == null && !n.playing) return
        if (n.playing || last?.track != n.track) lastAt = clock()
        last = n
        if (askedFor != n.track) { askedAt = clock(); askedFor = n.track; withTimeoutOrNull(2_500) { refresh() } }
        save(n, if (n.playing) clock() else lastAt)
    }

    private suspend fun fetch(): Source? {
        val o = Spotify.call("GET", "/me/player")
        val item = o.optJSONObject("item") ?: return null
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
