package de.hoerspielmerker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.PowerManager
import android.view.KeyEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Entweder eine Uhrzeit (at) oder das Ende einer Folge (episode). */
data class TimerState(val at: Long = 0, val episode: String? = null, val from: Long = 0)

object SleepTimer {
    const val EXTEND = 10
    const val WARN = 60_000L
    private const val REPLAY = 15 * 60_000L
    val state = MutableStateFlow<TimerState?>(null)
    /** Die letzte Minute: leiser, Kopfhörerknopf und Schütteln verlängern. */
    val warning = MutableStateFlow(false)
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("timer", Context.MODE_PRIVATE)
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private var job: Job? = null
    private var check: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var stoppedAt = 0L
    private var ownUntil = 0L
    private var paused = false
    private var pausedTrack: String? = null
    private var outputsBefore = emptySet<String>()

    // Austauschbar für Tests
    var clock: () -> Long = { System.currentTimeMillis() }
    var playing: () -> Boolean = { ListenerService.instance?.isPlaying() == true }
    var chime: () -> Unit = { Chime.play() }
    var play: () -> Unit = { ListenerService.instance?.controller?.transportControls?.play() }
    var pause: () -> Unit = {
        val s = ListenerService.instance
        if (s?.controller != null) s.pauseNow()
        else { audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)); audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)) }
    }
    var outputs: () -> Set<String> = {
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type !in setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_TELEPHONY) }.map { "${it.type}:${it.productName}" }.toSet()
    }

    fun init(c: Context) {
        app = c.applicationContext
        restoreVolume() // falls die App mitten in der leisen Minute beendet wurde
        val at = prefs.getLong("at", 0); val ep = prefs.getString("episode", null)
        state.value = when { at > clock() -> TimerState(at, from = prefs.getLong("from", clock())); ep != null -> TimerState(episode = ep); else -> null }
    }

    private fun intent(warn: Boolean) = PendingIntent.getBroadcast(app, if (warn) 2 else 1, Intent(app, TimerReceiver::class.java).putExtra("warn", warn), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun alarm(at: Long, warn: Boolean) {
        val am = app.getSystemService(AlarmManager::class.java)
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(warn)) }
        catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(warn)) }
    }
    private fun set(s: TimerState?) {
        state.value = s
        prefs.edit().putLong("at", s?.at ?: 0).putLong("from", s?.from ?: 0).putString("episode", s?.episode).commit()
    }

    fun startMinutes(min: Int, mark: Boolean = true) = startUntil(clock() + min * 60_000L, mark)

    /** Knopf „+ 10 Min“: kommt zur Restzeit dazu. In der leisen Minute zählen die 10 Minuten ab jetzt. */
    fun more() { val at = state.value?.at ?: 0; if (warning.value || at <= clock()) extend() else { startUntil(at + EXTEND * 60_000L, false); sound() } }

    private fun startUntil(at: Long, mark: Boolean) {
        cancel()
        if (Store.data.value.fade) alarm(at - WARN, true)
        alarm(at, false)
        set(TimerState(at, from = clock())); Night.awake()
        if (mark) markSpot()
    }

    fun startEpisode(key: String) { cancel(); set(TimerState(episode = key)); Night.awake(); markSpot() }

    fun cancel() {
        val am = app.getSystemService(AlarmManager::class.java); am.cancel(intent(false)); am.cancel(intent(true))
        stoppedAt = 0; calm(); set(null)
    }

    /** Beendet leise Minute, Schüttelerkennung und Wachhalten. */
    private fun calm() { job?.cancel(); job = null; check?.cancel(); check = null; warning.value = false; restoreVolume(); listen(false); wake?.let { if (it.isHeld) it.release() }; wake = null }

    fun extend() { startMinutes(EXTEND, mark = false); sound() }
    private fun sound() { if (Store.data.value.chime) chime() }

    fun warn() {
        val at = state.value?.at ?: return
        if (at <= clock() || warning.value || job?.isActive == true && wake != null && stoppedAt == 0L) return
        wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hoerspielmerker:timer").apply { setReferenceCounted(false); acquire(WARN * 3) }
        job = Store.scope.launch {
            // Beim Kapitelwechsel meldet Spotify kurz „spielt nicht“. Dann warten statt auslassen.
            while (!playing()) { delay(1_000); if (at <= clock()) return@launch }
            outputsBefore = outputs(); warning.value = true; listen(true)
            lower(0.6f); delay(((at - clock()) / 2).coerceAtLeast(0)); lower(0.35f)
            delay((at - clock()).coerceAtLeast(0)); fire()
        }
    }

    fun fire() {
        val before = job
        own(); pause()
        warning.value = false; stoppedAt = clock(); set(null)
        val am = app.getSystemService(AlarmManager::class.java); am.cancel(intent(false)); am.cancel(intent(true))
        // Lautstärke erst nach dem Stopp zurückstellen; Schütteln zählt noch eine Dreiviertelminute.
        job = Store.scope.launch { delay(1_500); restoreVolume(); delay(45_000); listen(false); wake?.let { if (it.isHeld) it.release() }; wake = null }
        before?.cancel()
    }

    fun onShake() {
        if (warning.value) extend()
        else if (stoppedAt > 0 && clock() - stoppedAt < 60_000) { own(); play(); extend() }
    }

    /** Eigene Befehle an Spotify dürfen nicht wie ein Druck am Kopfhörer wirken. */
    fun own() { ownUntil = clock() + 3_000 }

    /** Jede Zustandsmeldung von Spotify. Kurze Aussetzer beim Kapitelwechsel werden ausgesiebt. */
    fun onState(isPlaying: Boolean, atEdge: Boolean, track: String? = null) {
        val now = clock()
        if (isPlaying) {
            val short = check != null; check?.cancel(); check = null
            // Schnell Pause und wieder Play mitten im selben Kapitel: Das war ein Mensch, kein Kapitelwechsel.
            if (short && warning.value && now >= ownUntil && track != null && track == pausedTrack) { Night.awake(); extend(); return }
            if (!paused) return
            paused = false
            if (now < ownUntil) return
            Night.awake()
            if (state.value == null && stoppedAt > 0 && now - stoppedAt < REPLAY) extend()
            return
        }
        if (paused || check != null) return
        if (now < ownUntil) { paused = true; return }
        pausedTrack = track.takeIf { !atEdge }
        val quiet = warning.value
        val before = if (quiet) outputsBefore else outputs()
        check = Store.scope.launch {
            delay(900)
            check = null
            if (playing()) return@launch
            paused = true
            val there = outputs().containsAll(before)
            if (there && !atEdge) Night.awake()
            if (!quiet || !warning.value) return@launch
            // Kopfhörer weg oder Anruf: auf keinen Fall über den Lautsprecher weiterspielen.
            if (there && !atEdge && audio.mode == AudioManager.MODE_NORMAL) {
                // Erst der Ton in die Stille, dann geht es weiter. Solange muss das Handy wach bleiben.
                app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hoerspielmerker:ton").acquire(3_000)
                own(); extend()
                if (Store.data.value.chime) delay(Chime.MS)
                own(); play()
            } else cancel()
        }
    }

    private fun lower(part: Float) = runCatching {
        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val full = prefs.getInt("vol", -1).takeIf { it >= 0 } ?: cur.also { prefs.edit().putInt("vol", it).commit() }
        val to = (full * part).toInt().coerceAtLeast(1)
        if (to < cur) audio.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0)
    }
    private fun restoreVolume() {
        val full = prefs.getInt("vol", -1); if (full < 0) return
        runCatching { if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) < full) audio.setStreamVolume(AudioManager.STREAM_MUSIC, full, 0) }
        prefs.edit().remove("vol").commit()
    }

    private val shake = ShakeDetector { onShake() }
    private val sensor = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) = shake.feed(e.values[0], e.values[1], e.values[2], clock())
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    private fun listen(on: Boolean) {
        val m = app.getSystemService(SensorManager::class.java) ?: return
        m.unregisterListener(sensor)
        if (on) m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(sensor, it, SensorManager.SENSOR_DELAY_UI) }
    }

    /** Die Stelle beim Stellen des Timers bleibt als „Frühere Stelle“ erhalten. */
    private fun markSpot() {
        val n = Store.now.value ?: return
        val s = Core.match(Store.data.value.series, n.album, n.artist, n.track) ?: return
        val live = ListenerService.instance?.current() ?: n
        Store.updateEpisode(s.id + "|" + n.album.lowercase()) {
            it.copy(history = Core.addSpot(it.history, Spot(live.track, live.uri, live.pos, clock(), if (it.track == live.track) it.trackNo else 0, "Timer gestellt")))
        }
    }

    /** Folge vorbei, sobald Spotify etwas anderes spielt. */
    fun onPlaying(key: String?) { val e = state.value?.episode ?: return; if (key != e) fire() }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = if (i.getBooleanExtra("warn", false)) SleepTimer.warn() else SleepTimer.fire()
}
