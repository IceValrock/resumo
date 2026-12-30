package de.hoerspielmerker

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import java.util.Calendar

/** Ist eine Folge zu Ende gelaufen, startet die nächste derselben Reihe. */
object AutoNext {
    private data class Last(val key: String, val track: String, val pos: Long, val dur: Long, val at: Long, val timer: TimerState?)
    private var last: Last? = null
    private var busyUntil = 0L

    // Austauschbar für Tests
    var clock: () -> Long = { System.currentTimeMillis() }
    var hour: (Long) -> Int = { Calendar.getInstance().apply { timeInMillis = it }.get(Calendar.HOUR_OF_DAY) }
    var inCall: () -> Boolean = { Store.app.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL }
    var start: (Episode) -> Unit = { e -> begin(e, true) }

    fun reset() { last = null; busyUntil = 0 }

    /** Bis die nächste Folge läuft, zählt fremde Musik von Spotify nicht als gehört. */
    val busy get() = clock() < busyUntil

    private fun begin(e: Episode, auto: Boolean) = Player.inCar { if (e.fresh) Player.startFresh(e, auto) else Player.resume(e, auto = auto) }

    /** Bei ausgeschaltetem Bildschirm schläft das Handy sonst ein, bevor die nächste Folge startet. */
    fun stayAwake(ms: Long) = Store.app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hoerspielmerker:weiter").acquire(ms)

    private fun lastChapter(e: Episode) = e.totalTracks > 0 && e.trackNo == e.totalTracks

    /** Jede Beobachtung. key gehört zur laufenden Folge und ist bei Musik null. */
    fun observe(n: NowPlaying?, key: String?) {
        val now = clock(); val l = last
        if (n?.playing == true && key != null) {
            // Eine andere Folge, die Spotify von sich aus mittendrin beginnt, ist nur die automatische Fortsetzung.
            if (l != null && key != l.key && Core.part(n.track) > 1 && ended(l, now, true)) { last = null; go(l, now); return }
            last = Last(key, n.track, n.pos, n.dur, now, SleepTimer.state.value)
            if (l?.key != key) busyUntil = 0
            return
        }
        l ?: return
        last = null
        if (n?.playing == true) { if (n.pos < 30_000 && ended(l, now, true)) go(l, now); return }
        val edge = n == null || n.track != l.track || n.pos < 1_000 || n.pos > l.dur - 2_000
        if (edge && ended(l, now, false)) go(l, now)
    }

    /** Lief das letzte Kapitel von selbst bis zum Schluss? */
    private fun ended(l: Last, now: Long, other: Boolean): Boolean {
        val e = Store.data.value.episodes[l.key] ?: return false
        if (l.dur <= 0 || e.track != l.track && !e.done) return false
        if (!lastChapter(e) && !(other && e.trackNo == 0)) return false
        return l.pos + (now - l.at) >= l.dur - 3_000
    }

    private fun go(l: Last, now: Long) {
        if (!Store.data.value.autoNext || inCall()) return
        val t = l.timer
        // „Ende der Folge“ heißt Ende, und kurz vor Ablauf fängt nichts Neues mehr an.
        if (t?.episode != null) return
        if (t != null && t.at - now < SleepTimer.WARN + 10_000) { if (ListenerService.instance?.isPlaying() == true) SleepTimer.fire(); return }
        // Nachts ohne Timer und lange ohne Lebenszeichen: Da schläft vermutlich jemand.
        if (t == null && !CarService.running && hour(now).let { it >= 22 || it < 6 } && now - Night.lastAwake > 90 * 60_000L) return
        val e = Core.nextAfter(Store.data.value, l.key) ?: return
        busyUntil = now + 40_000; stayAwake(40_000)
        start(e)
    }

    /** Vom letzten Kapitel aus weitergeblättert, etwa um den Abspann zu überspringen. */
    fun skip(n: NowPlaying): Boolean {
        if (!Store.data.value.autoNext || SleepTimer.state.value?.episode != null) return false
        val s = Core.match(Store.data.value.series, n.album, n.artist, n.track) ?: return false
        val e = Store.data.value.episodes[s.id + "|" + n.album.lowercase()]?.takeIf { it.track == n.track && lastChapter(it) } ?: return false
        val next = Core.nextAfter(Store.data.value, e.key) ?: return false
        Store.update { Core.markHeard(it, listOf(e), clock()) }
        last = null; busyUntil = clock() + 40_000
        begin(next, false)
        return true
    }
}
