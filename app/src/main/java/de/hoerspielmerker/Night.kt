package de.hoerspielmerker

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

/** Welche Stelle lief zu welcher Uhrzeit. end: hier hörte die Wiedergabe auf. */
data class Sample(val at: Long, val key: String, val track: String, val uri: String?, val no: Int, val pos: Long, val dur: Long, val end: Boolean = false)
data class NightHit(val awakeAt: Long, val stoppedAt: Long, val options: List<Pair<String, Spot>>)

/** Grenzt ein, wo jemand eingeschlafen ist. Reine Logik, ohne Android. */
object Sleep {
    private const val MIN = 60_000L

    fun sessions(all: List<Sample>): List<List<Sample>> {
        val out = ArrayList<MutableList<Sample>>()
        for (s in all) { val l = out.lastOrNull()?.lastOrNull(); if (l == null || s.at - l.at > 15 * MIN) out.add(mutableListOf(s)) else out.last().add(s) }
        return out
    }

    /** alive: Zeitpunkte, zu denen man sicher wach war. */
    fun detect(samples: List<Sample>, alive: List<Long>, now: Long, handled: Long, hour: (Long) -> Int): NightHit? =
        sessions(samples).asReversed().firstNotNullOfOrNull { s ->
            val start = s.first().at; val end = s.last().at
            if (end <= handled || now - end < 60 * MIN || now - end > 16 * 60 * MIN) return@firstNotNullOfOrNull null
            val awake = maxOf(start, alive.filter { it <= end }.maxOrNull() ?: start)
            // Zehn Minuten ohne Reaktion, nachts, und auch danach nicht gleich wieder wach.
            if (end - awake < 9 * MIN + MIN / 2 || hour(awake) in 6..19) return@firstNotNullOfOrNull null
            if (alive.any { it > end && it - end < 45 * MIN }) return@firstNotNullOfOrNull null
            val first = spotAt(s, awake) ?: return@firstNotNullOfOrNull null
            val key = first.first
            val more = listOf(10, 20).filter { awake + it * MIN < end - MIN }.mapNotNull { m -> spotAt(s, awake + m * MIN)?.takeIf { it.first == key }?.let { "$m Min später" to it.second } }
            NightHit(awake, end, listOf(key to first.second) + more)
        }

    private fun spotAt(s: List<Sample>, t: Long): Pair<String, Spot>? {
        val x = s.lastOrNull { it.at <= t } ?: return null
        val pos = if (x.end) x.pos else x.pos + (t - x.at)
        return x.key to Spot(x.track, x.uri, if (x.dur > 0) pos.coerceAtMost((x.dur - 1_000).coerceAtLeast(0)) else pos, t, x.no)
    }

    /** Neue Aufzeichnung nötig? Bei Kapitelwechsel, Sprung, Stopp und sonst alle fünf Minuten. */
    fun worth(last: Sample?, n: Sample): Boolean {
        if (last == null) return !n.end
        if (n.end) return !last.end
        return last.end || last.key != n.key || last.track != n.track || n.at - last.at >= 5 * MIN || kotlin.math.abs(last.pos + (n.at - last.at) - n.pos) > 20_000
    }
}

/** Zweimal kräftig innerhalb einer Sekunde; einfaches Umdrehen im Bett reicht nicht. */
class ShakeDetector(private val onShake: () -> Unit) {
    private var last = 0L
    fun feed(x: Float, y: Float, z: Float, now: Long) {
        val g = kotlin.math.sqrt(x * x + y * y + z * z) / 9.81f
        if (g < 2f || now - last < 120) return
        if (now - last < 1_000) { last = 0; onShake() } else last = now
    }
}

/** Führt das Nachtprotokoll. Es bleibt auf dem Gerät und reicht 36 Stunden zurück. */
object Night {
    val hit = MutableStateFlow<NightHit?>(null)
    private var samples = listOf<Sample>()
    private var alive = listOf<Long>()
    private var handled = 0L
    val lastAwake get() = alive.lastOrNull() ?: 0L
    private lateinit var file: AtomicFile
    private val io = Executors.newSingleThreadExecutor()

    fun init(c: Context) {
        file = AtomicFile(File(c.filesDir, "nacht.json")); samples = emptyList(); alive = emptyList(); handled = 0; hit.value = null
        runCatching {
            val o = JSONObject(String(file.readFully())); handled = o.getLong("handled")
            alive = o.getJSONArray("alive").let { a -> List(a.length()) { a.getLong(it) } }
            samples = o.getJSONArray("samples").objects().map { Sample(it.getLong("at"), it.getString("key"), it.getString("track"), it.str("uri"), it.getInt("no"), it.getLong("pos"), it.getLong("dur"), it.getBoolean("end")) }
        }
    }

    private fun save(now: Long) {
        val from = now - 36 * 3_600_000L
        samples = samples.filter { it.at > from }; alive = alive.filter { it > from }
        val text = JSONObject().put("handled", handled).put("alive", JSONArray(alive)).put("samples", JSONArray(samples.map {
            JSONObject().put("at", it.at).put("key", it.key).put("track", it.track).putOpt("uri", it.uri).put("no", it.no).put("pos", it.pos).put("dur", it.dur).put("end", it.end)
        })).toString()
        io.execute { val out = file.startWrite(); try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out) } }
    }

    fun observe(n: NowPlaying, e: Episode?, now: Long = System.currentTimeMillis()) {
        val last = samples.lastOrNull()
        val s = if (e != null && n.playing) Sample(now, e.key, n.track, e.uri.takeIf { e.track == n.track }, if (e.track == n.track) e.trackNo else 0, n.pos, n.dur)
            else if (last != null && !last.end) last.copy(at = endAt(last, n, now), pos = if (n.track == last.track) n.pos else last.pos, end = true) else return
        // Spotify springt am Schluss auf Position 0; dann zählt die letzte bekannte Stelle.
        if (Sleep.worth(last, s)) { samples = samples + s; save(now) }
        else if (last != null && last.track == s.track && last.no == 0 && s.no > 0) { samples = samples.dropLast(1) + last.copy(no = s.no, uri = s.uri); save(now) }
    }

    /** Wird der Stopp erst viel später bemerkt, zählt die gehörte Zeit und nicht der Moment des Bemerkens. */
    private fun endAt(last: Sample, n: NowPlaying, now: Long) = if (now - last.at < 6 * 60_000) now
        else (last.at + if (n.track == last.track) (n.pos - last.pos).coerceAtLeast(0) else 0).coerceAtMost(now)

    /** Lebenszeichen: Knopf gedrückt, entsperrt, geschüttelt. */
    fun awake(now: Long = System.currentTimeMillis()) {
        alive = (if (alive.lastOrNull()?.let { now - it < 20_000 } == true) alive.dropLast(1) else alive) + now; save(now)
    }

    fun check(now: Long = System.currentTimeMillis()) {
        hit.value = if (!Store.data.value.sleepAsk) null else Sleep.detect(samples, alive, now, handled) { Calendar.getInstance().apply { timeInMillis = it }.get(Calendar.HOUR_OF_DAY) }
            ?.takeIf { h -> h.options.first().first in Store.data.value.episodes }
    }

    fun done() { handled = hit.value?.stoppedAt ?: return; hit.value = null; save(System.currentTimeMillis()) }
}
