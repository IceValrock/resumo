package de.hoerspielmerker

import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.service.media.MediaBrowserService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Ein Eintrag in den Listen im Auto. part: 0..1 gehört, null ohne Anzeige. */
data class Node(val id: String, val title: String, val sub: String? = null, val cover: String? = null, val play: Boolean = false, val part: Double? = null, val head: String? = null, val icon: Int = 0)

/** Die Listen im Auto. Reine Logik, ohne Android. */
object CarTree {
    const val ROOT = "root"
    private const val SEP = "\u001f"
    private const val PAGE = 50
    private fun id(vararg x: String) = x.joinToString(SEP)

    fun open(d: Data) = d.episodes.values.filter { !it.done && !it.fresh }.sortedByDescending { it.at }

    private fun node(d: Data, e: Episode, head: String? = null, withSeries: Boolean = false): Node {
        val name = d.series.firstOrNull { it.id == e.seriesId }?.name ?: ""
        val (no, title) = Core.pretty(e.album, name)
        val started = !e.fresh && !e.done
        val at = if (started) listOfNotNull(Core.partText(e.track, e.trackNo, e.totalTracks), "bei " + Core.time(e.pos)).joinToString(" ") else null
        // Im Auto wird abgeschnitten, deshalb steht die Nummer vor dem Titel.
        val part = if (!started) 0.0 else if (e.totalTracks > 0 && e.trackNo > 0) ((e.trackNo - 1 + (if (e.dur > 0) e.pos / e.dur.toDouble() else 0.0)) / e.totalTracks).coerceIn(0.01, 0.99) else null
        return Node(id("e", e.key), if (no != null) "${no.substringAfterLast(", ").removePrefix("Folge ")}: $title" else title,
            listOfNotNull(name.takeIf { withSeries }, no?.substringBeforeLast(", ", "")?.ifEmpty { null }, at).joinToString(", ").ifEmpty { null }, e.cover, true, part, head)
    }

    /** Die nächste Folge einer Serie: in der gewählten oder zuletzt gehörten Reihe. */
    fun next(d: Data, s: Series): Episode? {
        val g = Core.groupsOf(d, s); val fresh = Core.freshOf(d, s)
        val last = d.episodes.values.filter { it.seriesId == s.id && !it.fresh }.maxByOrNull { maxOf(it.at, it.heardAt) }
        val row = s.group ?: last?.let { g[it.album.lowercase()] } ?: Core.rowsOf(g).firstOrNull()
        return fresh.firstOrNull { g[it.album.lowercase()] == row } ?: fresh.firstOrNull()
    }

    fun children(d: Data, parent: String): List<Node>? {
        val p = parent.split(SEP)
        val s = p.getOrNull(1)?.let { x -> d.series.firstOrNull { it.id == x } }
        return when (p[0]) {
            ROOT -> listOf(Node("open", "Weiterhören", icon = R.drawable.car_open), Node("next", "Nächste Folge", icon = R.drawable.car_next), Node("series", "Serien", icon = R.drawable.car_series), Node("music", "Musik", icon = R.drawable.car_music))
            "open" -> open(d).take(30).map { node(d, it, withSeries = true) }
            "next" -> d.series.mapNotNull { x -> next(d, x)?.let { node(d, it, withSeries = true) } }
            "music" -> d.music.map { Node(id("m", it.key), it.name, "${it.track}, ${it.artist}", it.cover, true) }
            "series" -> d.series.map { x ->
                val eps = d.episodes.values.filter { it.seriesId == x.id }; val n = Core.freshOf(d, x)
                Node(id("s", x.id), x.name, "${n.size} neu" + (eps.count { it.done }.takeIf { it > 0 }?.let { ", $it gehört" } ?: ""), eps.filter { it.cover != null }.maxByOrNull { it.at }?.cover ?: n.firstNotNullOfOrNull { it.cover })
            }
            "s" -> {
                s ?: return null
                val g = Core.groupsOf(d, s); val fresh = Core.freshOf(d, s); val rows = Core.rowsOf(g)
                val special = fresh.filter { g[it.album.lowercase()] == null }
                open(d).filter { it.seriesId == s.id }.map { node(d, it, "Weiterhören") } +
                    (if (rows.size <= 1) list(d, s, rows.firstOrNull() ?: Core.MAIN, fresh - special.toSet())
                    else rows.mapNotNull { r -> val l = fresh.filter { g[it.album.lowercase()] == r }; if (l.isEmpty()) null else Node(id("g", s.id, r), r, "${l.size} neu", l.firstNotNullOfOrNull { it.cover }, head = "Reihen") }) +
                    (if (special.isEmpty()) emptyList() else listOf(Node(id("x", s.id), "Specials", "${special.size} neu", special.firstNotNullOfOrNull { it.cover }, head = "Mehr")))
            }
            "g", "p", "x" -> {
                s ?: return null
                val g = Core.groupsOf(d, s); val r = p.getOrNull(2)
                val l = Core.freshOf(d, s).filter { g[it.album.lowercase()] == r }
                if (p[0] == "p") l.filter { page(it) == p[3].toInt() }.map { node(d, it) } else list(d, s, r, l)
            }
            else -> null
        }
    }

    private fun page(e: Episode) = Core.number(e.album)?.let { (it - 1).coerceAtLeast(0) / PAGE } ?: -1

    /** Lange Listen in Fünfzigerblöcken: Am Steuer blättert niemand durch 180 Folgen. */
    private fun list(d: Data, s: Series, r: String?, l: List<Episode>): List<Node> {
        if (r == null || l.size <= PAGE) return l.map { node(d, it, "Neu") }
        return listOf(node(d, l.first(), "Als Nächstes")) + l.groupBy { page(it) }.map { (n, x) ->
            Node(id("p", s.id, r, "$n"), if (n < 0) "Ohne Nummer" else "Folge ${n * PAGE + 1} bis ${(n + 1) * PAGE}", "${x.size} neu", x.firstNotNullOfOrNull { it.cover }, head = "Neu")
        }
    }

    fun episode(d: Data, mediaId: String): Episode? {
        val key = mediaId.split(SEP, limit = 2).takeIf { it.size == 2 && it[0] == "e" }?.get(1) ?: return null
        return d.episodes[key] ?: d.series.firstOrNull { it.id == key.substringBefore("|") }?.let { s -> Core.freshOf(d, s).firstOrNull { it.key == key } }
    }

    fun music(d: Data, mediaId: String) = mediaId.split(SEP, limit = 2).takeIf { it.size == 2 && it[0] == "m" }?.let { x -> d.music.firstOrNull { it.key == x[1] } }

    private val wort = Regex("[\\p{L}\\d?]+")
    /** Sprachbefehl: „Die drei Fragezeichen Folge 12“, „John Sinclair“ oder ein Titel. Leer heißt weiterhören. */
    fun find(d: Data, query: String): Episode? {
        val q = query.lowercase().replace("fragezeichen", "???").trim()
        if (q.isEmpty()) return open(d).firstOrNull()
        val w = wort.findAll(q).map { it.value }.toSet()
        fun named(x: String) = wort.findAll(x.lowercase()).map { it.value }.toList().let { it.isNotEmpty() && w.containsAll(it) }
        val s = d.series.filter { named(it.name) || it.keywords.any(::named) }.maxByOrNull { it.name.length }
        val no = Regex("(?:folge|fall|nummer|teil)?\\s*(\\d{1,4})\\s*$").find(q)?.groupValues?.get(1)?.toInt()
        fun all(x: Series) = d.episodes.values.filter { it.seriesId == x.id } + Core.freshOf(d, x).filter { it.key !in d.episodes }
        if (s != null) {
            if (no != null) {
                val g = Core.groupsOf(d, s); val hit = all(s).filter { Core.number(it.album) == no }
                (hit.firstOrNull { e -> g[e.album.lowercase()]?.let { it != Core.MAIN && named(it) } == true } ?: hit.firstOrNull { g[it.album.lowercase()] == (s.group ?: Core.MAIN) } ?: hit.firstOrNull())?.let { return it }
            }
            return open(d).firstOrNull { it.seriesId == s.id } ?: next(d, s)
        }
        return d.series.asSequence().flatMap { all(it) }.filter { it.album.contains(q, true) }.minByOrNull { it.album.length }
    }
}

/** Zeigt die Hörspiele in Android Auto und reicht die Bedienung an Spotify weiter. Ton macht nur Spotify. */
class CarService : MediaBrowserService() {
    companion object {
        @Volatile var running = false; private set
        /** Austauschbar für Tests. */
        var start: (Episode) -> Unit = { e -> Player.inCar { if (e.fresh || e.done) Player.startFresh(if (e.done) Core.reset(e) else e) else Player.resume(e) } }
        var startMusic: (Music) -> Unit = { m -> Player.inCar { Player.music(m) } }
        var shuffle: (Music, Boolean) -> Unit = { m, on -> Player.shuffle(m, on, true) }
        var inCall: () -> Boolean = { Store.app.getSystemService(android.media.AudioManager::class.java).mode != android.media.AudioManager.MODE_NORMAL }
        private val CLIENTS = setOf("com.google.android.projection.gearhead", "com.google.android.googlequicksearchbox", "com.google.android.carassistant", "com.google.android.autosimulator", "de.hoerspielmerker")
        private const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH
        private const val LIVE = PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var session: MediaSession; private set
    private var waiting: Episode? = null
    private var tune: Music? = null // Musik, die über unsere Liste gestartet wurde
    private var tuneWaits = false
    private var before: String? = null
    private var ran: NowPlaying? = null // Musik, die eben noch lief
    private val prefs get() = getSharedPreferences("auto", MODE_PRIVATE)
    internal var state: PlaybackState? = null; private set
    internal var meta: MediaMetadata? = null; private set
    private var error: String? = null
    private var timeout: Job? = null
    private var shown: Any? = null

    override fun onCreate() {
        super.onCreate(); running = true
        session = MediaSession(this, "Resumo")
        session.setCallback(callback)
        session.setSessionActivity(PendingIntent.getActivity(this, 12, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        session.isActive = true
        sessionToken = session.sessionToken
        // Nach einer Unterbrechung der Verbindung bei der Musik bleiben, wenn sie zuletzt lief.
        val d0 = Store.data.value
        tune = d0.music.firstOrNull { it.key == prefs.getString("musik", null) }?.takeIf { it.at > (CarTree.open(d0).firstOrNull()?.at ?: 0) }
        scope.launch { Store.now.collect { interrupted(it) } }
        scope.launch { combine(Store.data, Store.now) { d, n -> d to n }.collect { (d, n) -> show(d, n) } }
        scope.launch {
            Store.message.collect { m -> if (m != null && (waiting != null || tuneWaits)) { Store.message.value = null; fail(m) } }
        }
        scope.launch {
            var old: Any? = null
            Store.data.collect { d ->
                val x = d.series.map { it.id to it.catalog.size } to (d.episodes.values.map { Triple(it.key, it.done, it.track) } to d.music.map { it.key to it.track })
                if (old != null && old != x) listOf("open", "next", "series", "music").forEach { notifyChildrenChanged(it) }
                old = x
            }
        }
    }

    override fun onDestroy() { running = false; scope.cancel(); session.release(); super.onDestroy() }

    override fun onGetRoot(client: String, uid: Int, hints: Bundle?): BrowserRoot? {
        if (client !in CLIENTS) return null
        return BrowserRoot(CarTree.ROOT, Bundle().apply {
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
        })
    }

    override fun onLoadChildren(parent: String, result: Result<List<MediaItem>>) {
        result.sendResult(CarTree.children(Store.data.value, parent)?.map { n ->
            val x = Bundle()
            n.head?.let { x.putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT", it) }
            n.part?.let { x.putInt("android.media.extra.PLAYBACK_STATUS", if (it <= 0.0) 0 else 1); if (it > 0) x.putDouble("androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE", it) }
            val icon = if (n.icon != 0) Uri.parse("android.resource://$packageName/${n.icon}") else CoverProvider.uri(n.cover)
            MediaItem(MediaDescription.Builder().setMediaId(n.id).setTitle(n.title).setSubtitle(n.sub).setIconUri(icon).setExtras(x).build(), if (n.play) MediaItem.FLAG_PLAYABLE else MediaItem.FLAG_BROWSABLE)
        })
    }

    private fun live(n: NowPlaying? = Store.now.value) = n?.takeIf { tune != null && !tuneWaits || story(it) }
    private fun story(n: NowPlaying) = Core.match(Store.data.value.series, n.album, n.artist, n.track) != null

    /** Unterbricht ein Anruf die Musik, gehört das nächste Play der Musik und nicht dem Hörspiel. */
    private suspend fun interrupted(n: NowPlaying?) {
        if (n?.playing == true) { ran = n.takeIf { !story(it) }; return }
        val r = ran ?: return; ran = null
        if (tune != null || waiting != null) return
        // Spotify hält manchmal an, kurz bevor das Handy den Anruf meldet.
        if (!inCall()) { delay(1_500); if (!inCall() || tune != null || waiting != null || Store.now.value?.playing == true) return }
        tune = Store.data.value.music.firstOrNull { it.track == r.track } ?: Music("album|" + r.album.ifBlank { r.track }, r.album.ifBlank { r.track }, null, r.track, r.artist, r.uri, r.pos, System.currentTimeMillis())
        tuneWaits = false; show(Store.data.value, Store.now.value)
    }

    /** Der gemerkte Stand zur laufenden Musik, mit aktuellem Lied und Zufallswiedergabe. */
    private fun entry(m: Music, track: String? = Store.now.value?.track): Music = Store.data.value.music.let { l -> l.firstOrNull()?.takeIf { it.track == track && it.known } ?: l.firstOrNull { it.key == m.key } ?: m }

    private fun begin(e: Episode?) {
        if (e == null) { fail("Dazu habe ich nichts gefunden."); return }
        waiting = e; error = null; tune = null; tuneWaits = false
        timeout?.cancel(); timeout = scope.launch { delay(40_000); if (waiting != null) fail("Spotify meldet sich nicht.") }
        show(Store.data.value, Store.now.value)
        start(e)
    }

    private fun begin(m: Music) {
        waiting = null; error = null; tune = m; tuneWaits = true; before = Store.now.value?.track
        timeout?.cancel(); timeout = scope.launch { delay(40_000); if (tuneWaits) fail("Spotify meldet sich nicht.") }
        show(Store.data.value, Store.now.value)
        startMusic(m)
    }

    private fun fail(m: String) {
        waiting = null; if (tuneWaits) { tune = null; tuneWaits = false }; error = m
        show(Store.data.value, Store.now.value)
        timeout?.cancel(); timeout = scope.launch { delay(8_000); error = null; show(Store.data.value, Store.now.value) }
    }

    val callback = object : MediaSession.Callback() {
        override fun onPlay() {
            val n = live(); val m = tune
            when {
                waiting != null || tuneWaits -> {} // startet schon
                n != null -> if (!n.playing) Player.toggle()
                m != null -> begin(entry(m, null))
                else -> begin(CarTree.open(Store.data.value).firstOrNull())
            }
        }
        // Läuft gerade Musik, geht uns das Pausieren nichts an.
        override fun onPause() { if (live()?.playing == true) Player.toggle() }
        override fun onStop() = onPause()
        override fun onSkipToNext() { if (live() != null) Player.next() }
        override fun onSkipToPrevious() { if (live() != null) Player.previous() }
        override fun onSeekTo(pos: Long) { if (live() != null) Player.seekTo(pos) }
        override fun onPlayFromMediaId(id: String, x: Bundle?) { CarTree.music(Store.data.value, id)?.let { begin(it) } ?: begin(CarTree.episode(Store.data.value, id)) }
        override fun onPlayFromSearch(q: String?, x: Bundle?) = begin(CarTree.find(Store.data.value, q ?: ""))
        override fun onCustomAction(a: String, x: Bundle?) { if (a == "other") { if (waiting == null && !tuneWaits) other() } else if (live() != null) when (a) { "back" -> Player.seekBy(-15_000); "forward" -> Player.seekBy(30_000); "shuffle" -> tune?.let { entry(it) }?.let { shuffle(it, !it.shuffle) } } }
    }

    private fun publish(key: Any, m: MediaMetadata.Builder) { if (key != shown) { shown = key; meta = m.build(); session.setMetadata(meta) } }

    /** Ein Tipp wechselt zur jeweils anderen Seite, genau dort, wo man war. */
    private fun other() { if (tune != null) begin(CarTree.open(Store.data.value).firstOrNull()) else Store.data.value.music.firstOrNull()?.let { begin(it) } }

    private fun publish(st: Int, pos: Long, live: Boolean, music: Music? = null) {
        val b = PlaybackState.Builder().setState(st, pos, if (st == PlaybackState.STATE_PLAYING) 1f else 0f, SystemClock.elapsedRealtime()).setActions(if (live) ACTIONS or LIVE else ACTIONS)
        error?.let { b.setErrorMessage(it) }
        // Zuerst, damit der Knopf im Auto sichtbar bleibt und nicht im Untermenü landet.
        if (waiting == null && !tuneWaits) {
            if (tune == null && Store.data.value.music.isNotEmpty()) b.addCustomAction("other", "Zur Musik wechseln", R.drawable.car_music)
            if (tune != null && CarTree.open(Store.data.value).isNotEmpty()) b.addCustomAction("other", "Zum Hörspiel wechseln", R.drawable.ic_note)
        }
        if (live && music != null) { if (music.known) b.addCustomAction("shuffle", if (music.shuffle) "Zufallswiedergabe ausschalten" else "Zufallswiedergabe einschalten", if (music.shuffle) R.drawable.ui_shuffle_on else R.drawable.ui_shuffle) }
        else if (live) { b.addCustomAction("back", "15 Sekunden zurück", R.drawable.car_back); b.addCustomAction("forward", "30 Sekunden vor", R.drawable.car_forward) }
        state = b.build(); session.setPlaybackState(state)
    }

    private fun text(title: String, sub: String, album: String, dur: Long, cover: Uri?, id: String) = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id)
        .putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, sub).putString(MediaMetadata.METADATA_KEY_ALBUM, album)
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title).putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sub).putLong(MediaMetadata.METADATA_KEY_DURATION, dur)
        .apply { if (cover != null) { putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, "$cover"); putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, "$cover") } }

    private fun show(d: Data, now: NowPlaying?) {
        tune?.let { m ->
            if (now?.playing == true && story(now)) { if (!tuneWaits) tune = null }
            else if (tuneWaits && now?.playing == true && (now.track == m.track || now.track != before)) { tuneWaits = false; timeout?.cancel() }
        }
        if (prefs.getString("musik", null) != tune?.key) prefs.edit().putString("musik", tune?.key).apply()
        tune?.let { t ->
            val m = entry(t, now?.track)
            val on = now?.takeIf { !tuneWaits && !story(it) }
            val title = on?.track ?: m.track; val artist = on?.artist ?: m.artist; val cover = CoverProvider.uri(m.cover); val dur = on?.dur ?: 0
            publish(listOf(title, artist, dur, cover), text(title, "$artist, ${m.name}", m.name, dur, cover, m.key))
            publish(when { error != null -> PlaybackState.STATE_ERROR; tuneWaits -> PlaybackState.STATE_BUFFERING; on?.playing == true -> PlaybackState.STATE_PLAYING; else -> PlaybackState.STATE_PAUSED }, on?.pos ?: m.pos, on != null, m)
            return
        }
        val n = live(now)
        waiting?.let { w -> if (n?.playing == true && n.album.equals(w.album, true)) { waiting = null; timeout?.cancel() } }
        val w = waiting
        val e = w ?: if (n != null) null else CarTree.open(d).firstOrNull()
        val album = e?.album ?: n?.album; val track = e?.track ?: n?.track ?: ""
        if (album != null) {
            val s = if (e != null) d.series.firstOrNull { it.id == e.seriesId } else Core.match(d.series, n!!.album, n.artist, n.track)
            val ep = e ?: d.episodes[s?.id + "|" + album.lowercase()]
            val (no, title) = Core.pretty(album, s?.name ?: "")
            val part = Core.partText(track, if (ep?.track == track) ep.trackNo else 0, ep?.totalTracks ?: 0)
            val sub = listOfNotNull(s?.name, no, part).joinToString(", "); val dur = e?.dur ?: n?.dur ?: 0; val cover = CoverProvider.uri(ep?.cover)
            // Nur bei echten Änderungen, sonst baut das Auto die Ansicht ständig neu auf.
            publish(listOf(title, sub, dur, cover), text(title, sub, s?.name ?: "", dur, cover, ep?.key ?: album))
        }
        publish(when { error != null -> PlaybackState.STATE_ERROR; w != null -> PlaybackState.STATE_BUFFERING; n?.playing == true -> PlaybackState.STATE_PLAYING; album != null -> PlaybackState.STATE_PAUSED; else -> PlaybackState.STATE_NONE },
            e?.pos ?: n?.pos ?: 0, n != null && w == null)
    }
}

/** Android Auto lädt Bilder nur aus Apps, nicht aus dem Netz. Herausgegeben werden allein Cover bekannter Folgen. */
class CoverProvider : ContentProvider() {
    companion object {
        private fun name(cover: String) = MessageDigest.getInstance("SHA-1").digest(cover.toByteArray()).joinToString("") { "%02x".format(it) }
        fun uri(cover: String?): Uri? = cover?.let { Uri.parse("content://de.hoerspielmerker.cover/" + name(it)) }
        fun allowed(url: URL) = url.protocol == "https" && listOf("scdn.co", "spotifycdn.com").any { url.host == it || url.host.endsWith(".$it") }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("nur lesen")
        val id = uri.lastPathSegment ?: throw FileNotFoundException()
        val d = Store.data.value
        val cover = (d.episodes.values.asSequence().mapNotNull { it.cover } + d.series.asSequence().flatMap { it.catalog }.mapNotNull { it.cover } + d.music.asSequence().mapNotNull { it.cover }).firstOrNull { name(it) == id } ?: throw FileNotFoundException("unbekannt")
        val file = if (cover.startsWith("/")) File(cover) else load(cover, id)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun load(cover: String, id: String): File {
        val dir = File(context!!.cacheDir, "auto").apply { mkdirs() }; val f = File(dir, id)
        if (f.length() > 0) return f
        val url = URL(cover); if (!allowed(url)) throw FileNotFoundException("fremde Adresse")
        val tmp = File.createTempFile("cover", null, dir)
        try {
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 8_000; c.instanceFollowRedirects = false
            if (c.responseCode != 200) throw FileNotFoundException("${c.responseCode}")
            c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (!tmp.renameTo(f)) throw FileNotFoundException()
            return f
        } catch (e: java.io.IOException) { throw FileNotFoundException(e.message) } finally { tmp.delete() }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
