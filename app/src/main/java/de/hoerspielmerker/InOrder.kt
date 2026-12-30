package de.hoerspielmerker

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hörspiele laufen immer der Reihe nach, egal wo sie gestartet wurden. */
object InOrder {
    private const val GAP = 60_000L
    private var done: String? = null // Folge und Kapitel, für die Zufall sicher aus ist
    private var at = 0L
    private var job: Job? = null

    // Austauschbar für Tests
    var clock: () -> Long = { System.currentTimeMillis() }
    var off: suspend () -> Unit = { Spotify.call("PUT", "/me/player/shuffle?state=false") }
    var ready: () -> Boolean = { Spotify.connected }

    /** Musik läuft oder startet gleich: Deren Zufallswiedergabe bleibt unberührt. */
    fun music() { job?.cancel(); job = null; done = null; at = 0 }

    /** Zu Beginn, nach einer Pause und bei jedem Kapitel einmal, höchstens jede Minute. */
    fun observe(n: NowPlaying, key: String?) {
        if (key == null) { if (n.playing) music(); return }
        if (!n.playing) { done = null; return }
        val now = clock(); val id = "$key|${n.track}"
        if (done == id || job?.isActive == true || now - at < GAP || !ready()) return
        at = now
        job = Store.scope.launch {
            // Direkt nach dem Start kennt Spotify das Gerät manchmal noch nicht.
            for (wait in listOf(0L, 3_000L, 8_000L)) {
                delay(wait)
                try { off(); done = id; return@launch }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { if ((e as? ApiError)?.code == 429) return@launch }
            }
        }
    }
}
