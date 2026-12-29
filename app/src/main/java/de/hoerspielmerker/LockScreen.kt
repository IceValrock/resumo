package de.hoerspielmerker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lautlose Anzeige für den Sperrbildschirm. Den Countdown zählt Android selbst herunter. */
object LockScreen {
    private const val ID = 11
    private const val CHANNEL = "wiedergabe"
    const val TOGGLE = "toggle"; const val MORE = "more"; const val OFF = "off"; const val START = "start"; const val GONE = "gone"; const val BACK = "back"

    data class Content(val title: String, val text: String, val playing: Boolean, val timerAt: Long, val untilEpisodeEnd: Boolean, val warning: Boolean, val cover: String?, val series: String?, val left: Int = 0)

    /** Weggewischt: bleibt weg, bis wieder gestartet oder ein Timer gestellt wird. */
    private var dismissed: Pair<Boolean, Long>? = null

    fun content(d: Data, n: NowPlaying?, t: TimerState?, warning: Boolean, now: Long = System.currentTimeMillis()): Content? {
        if (!d.lockScreen || n == null || n.track.isBlank()) return null
        val s = Core.match(d.series, n.album, n.artist, n.track)
        if (s == null && t == null) return null // Musik ohne Timer geht uns nichts an
        val e = s?.let { d.episodes[it.id + "|" + n.album.lowercase()] }
        val (no, title) = Core.pretty(n.album, s?.name ?: "")
        val part = if (s == null) null else Core.partText(n.track, if (e?.track == n.track) e.trackNo else 0, e?.totalTracks ?: 0)
        return Content(if (s != null) title else n.track, if (s != null) listOfNotNull(s.name.takeIf { t == null || part == null }, no, part).joinToString(", ") else n.artist, n.playing, t?.at ?: 0, t?.episode != null, warning, e?.cover, s?.id, left(t, now))
    }

    /** Restzeit in Prozent, in Zweierschritten, damit die Anzeige nicht dauernd neu gebaut wird. */
    private fun left(t: TimerState?, now: Long) = if (t == null || t.at <= 0 || t.at <= t.from) 0 else ((t.at - now) * 50 / (t.at - t.from)).toInt().coerceIn(0, 50) * 2

    /** Cover als abgedunkelter Hintergrund: breiter Ausschnitt, links dunkler für die Schrift. */
    fun backdrop(art: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
        val h = art.width / 2; val top = ((art.height - h) / 2).coerceAtLeast(0)
        c.drawBitmap(art, android.graphics.Rect(0, top, art.width, (top + h).coerceAtMost(art.height)), android.graphics.Rect(0, 0, 640, 320), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        c.drawColor(0x8C0B0B14.toInt())
        c.drawRect(0f, 0f, 640f, 320f, android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 640f, 0f, 0x8C0B0B14.toInt(), 0x260B0B14, android.graphics.Shader.TileMode.CLAMP) })
        return out
    }

    private val again = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Beim Öffnen der App, etwa nachdem Benachrichtigungen erlaubt wurden. */
    fun refresh() { again.value++ }

    fun init(c: Context) {
        Store.scope.launch {
            combine(Store.data, Store.now, SleepTimer.state, SleepTimer.warning, again) { d, n, t, w, a -> content(d, n, t, w) to a }.distinctUntilChanged().collect { (x, _) ->
                val nm = c.getSystemService(NotificationManager::class.java)
                if (x == null) { nm.cancel(ID); return@collect }
                val now = x.playing to x.timerAt
                if (dismissed != null && (dismissed == now || !x.playing)) return@collect
                dismissed = null
                if (!NewEpisodes.allowed(c)) return@collect
                val art = if (x.cover != null && x.cover == lastCover) lastArt else x.cover?.takeIf { it.startsWith("/") }?.let { withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() } } ?: ListenerService.instance?.art()
                lastCover = x.cover
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Laufende Wiedergabe", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false); setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
                if (art !== lastArt) { lastArt = art; lastBack = art?.let { withContext(Dispatchers.Default) { runCatching { backdrop(it) }.getOrNull() } } }
                nm.notify(ID, build(c, x, lastBack))
            }
        }
    }

    private var lastCover: String? = null; private var lastArt: Bitmap? = null; private var lastBack: Bitmap? = null

    fun onDismissed() { dismissed = (Store.now.value?.playing == true) to (SleepTimer.state.value?.at ?: 0) }

    private fun action(c: Context, what: String) = PendingIntent.getBroadcast(c, what.hashCode(), Intent(c, LockActions::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun view(c: Context, layout: Int, x: Content, back: Bitmap?) = RemoteViews(c.packageName, layout).also { v ->
        v.setTextViewText(R.id.title, x.title); v.setTextViewText(R.id.text, x.text)
        when {
            x.timerAt > 0 -> {
                v.setChronometerCountDown(R.id.clock, true)
                v.setChronometer(R.id.clock, SystemClock.elapsedRealtime() + (x.timerAt - System.currentTimeMillis()).coerceAtLeast(0), null, true)
                v.setTextViewText(R.id.label, if (x.warning) "gleich Pause" else "bis " + SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(x.timerAt)))
            }
            x.untilEpisodeEnd -> { v.setViewVisibility(R.id.clock, View.GONE); v.setTextViewText(R.id.label, "bis Folgenende") }
            else -> v.setViewVisibility(R.id.timer, View.GONE)
        }
        if (back != null) v.setImageViewBitmap(R.id.art, back)
        v.setImageViewResource(R.id.toggle, if (x.playing) R.drawable.lock_pause else R.drawable.lock_play)
        v.setContentDescription(R.id.toggle, if (x.playing) "Pause" else "Weiter")
        v.setOnClickPendingIntent(R.id.toggle, action(c, TOGGLE))
    }

    fun build(c: Context, x: Content, back: Bitmap?): Notification {
        val small = view(c, R.layout.lock, x, back)
        val big = view(c, R.layout.lock_big, x, back)
        big.setOnClickPendingIntent(R.id.back, action(c, BACK)); big.setOnClickPendingIntent(R.id.off, action(c, OFF))
        val timed = x.timerAt > 0
        big.setProgressBar(R.id.bar, 100, x.left, false); big.setViewVisibility(R.id.bar, if (timed) View.VISIBLE else View.GONE)
        big.setTextViewText(R.id.more, if (timed) "+ 10 Min" else "Timer 30 Min"); big.setOnClickPendingIntent(R.id.more, action(c, if (timed) MORE else START))
        big.setViewVisibility(R.id.more, if (timed || (x.playing && !x.untilEpisodeEnd)) View.VISIBLE else View.GONE)
        if (x.warning) { big.setInt(R.id.more, "setBackgroundResource", R.drawable.lock_amber); big.setTextColor(R.id.more, 0xFF1A1A24.toInt()) }
        else { big.setInt(R.id.more, "setBackgroundResource", R.drawable.lock_round); big.setTextColor(R.id.more, 0xFFFFFFFF.toInt()) }
        big.setViewVisibility(R.id.off, if (timed || x.untilEpisodeEnd) View.VISIBLE else View.GONE)
        val open = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_note).setColor(0xFFF2B84B.toInt())
            .setCustomContentView(small).setCustomBigContentView(big)
            .setContentTitle(x.title).setContentText(x.text)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_STATUS).setOnlyAlertOnce(true).setShowWhen(false)
            .setOngoing(x.playing).setContentIntent(open).setDeleteIntent(action(c, GONE))
            .apply { if (!x.playing) setTimeoutAfter(30 * 60_000L) }.build()
    }
}

class LockActions : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            LockScreen.TOGGLE -> Player.toggle()
            LockScreen.BACK -> Player.seekBy(-15_000)
            LockScreen.MORE -> SleepTimer.more()
            LockScreen.OFF -> SleepTimer.cancel()
            LockScreen.START -> SleepTimer.startMinutes(30)
            LockScreen.GONE -> LockScreen.onDismissed()
        }
    }
}
