package de.hoerspielmerker

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Spotify hat nur einen Schalter für die Zufallswiedergabe. Hörspiele laufen immer der Reihe nach,
 * danach bekommt die Musik ihre Einstellung zurück. Gestellt wird erst, wenn wirklich etwas läuft.
 */
object InOrder {
    private const val GAP = 60_000L
    private var done: String? = null // Folge und Kapitel, für die Zufall sicher aus ist
    private var at = 0L
    private var ran = false // zuletzt lief ein Hörspiel
    private var tune: Pair<Music, Long>? = null // von uns gestartet, läuft aber noch nicht
    private var job: Job? = null
    private var forMusic = false

    // Austauschbar für Tests
    var clock: () -> Long = { System.currentTimeMillis() }
    var put: suspend (Boolean) -> Unit = { Spotify.call("PUT", "/me/player/shuffle?state=$it") }
    var ready: () -> Boolean = { Spotify.connected }

    fun reset() { job?.cancel(); job = null; done = null; at = 0; ran = false; tune = null }

    /** Wir starten gleich ein Hörspiel. */
    fun story() { job?.cancel(); done = null; at = 0; tune = null }

    /** Wir starten gleich diese Musik. */
    fun music(m: Music) { job?.cancel(); done = null; at = 0; tune = if (m.known) m to clock() else null }

    fun observe(n: NowPlaying, key: String?) {
        val now = clock()
        if (tune?.let { now - it.second > GAP } == true) tune = null
        if (key == null) { if (n.playing) song(n, now); return }
        if (!n.playing) { done = null; return }
        ran = true
        if (tune != null) return // das alte Hörspiel läuft nur noch, bis die Musik übernimmt
        if (forMusic && job?.isActive == true) job?.cancel()
        // Zu Beginn, nach einer Pause und bei jedem Kapitel einmal, höchstens jede Minute.
        val id = "$key|${n.track}"
        if (done == id || job?.isActive == true || now - at < GAP || !ready()) return
        at = now
        set(false, { false }) { done = id }
    }

    private fun song(n: NowPlaying, now: Long) {
        // Zwischen zwei Folgen spielt Spotify manchmal kurz irgendetwas an.
        if (AutoNext.busy && tune == null) return
        val t = tune
        if (t != null) {
            if (n.track != t.first.track && now - t.second < 5_000) return // noch das vorige Lied
            tune = null; ran = false; done = null; at = 0
            if (ready()) set(true, { stored(t.first.key) ?: t.first.shuffle }) {}
            return
        }
        if (!ran) return
        ran = false; done = null; at = 0; job?.cancel()
        // Direkt in Spotify gestartet: so zurückstellen, wie es vor dem Hörspiel war.
        if (ready() && Store.data.value.music.firstOrNull()?.shuffle == true) set(true, { true }) { MusicLog.shuffled() }
    }

    private fun stored(key: String) = Store.data.value.music.firstOrNull { it.key == key }?.shuffle

    private fun set(music: Boolean, on: () -> Boolean, ok: () -> Unit) {
        job?.cancel(); forMusic = music
        job = Store.scope.launch {
            // Direkt nach dem Start kennt Spotify das Gerät manchmal noch nicht.
            for (wait in listOf(0L, 3_000L, 8_000L)) {
                delay(wait)
                try { put(on()); ok(); return@launch }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { if ((e as? ApiError)?.code == 429) return@launch }
            }
        }
    }
}
