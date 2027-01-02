package de.hoerspielmerker

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

const val SPOTIFY = "com.spotify.music"

/** Liest mit, was Spotify gerade spielt. Benachrichtigungen selbst werden nicht ausgewertet. */
class ListenerService : NotificationListenerService() {
    companion object {
        @Volatile var instance: ListenerService? = null
        private var askedAt = 0L; private var missing = 0

        /** Solange die App offen ist: nachsehen, was wirklich läuft, falls eine Meldung von Android ausgeblieben ist. */
        fun sync(c: Context) {
            instance?.let { missing = 0; it.rescan(); return }
            val now = SystemClock.elapsedRealtime()
            if (!hasAccess(c) || askedAt > 0 && now - askedAt < 5_000) return
            askedAt = now; missing++
            val me = ComponentName(c, ListenerService::class.java)
            runCatching { requestRebind(me) }
            // Manche Handys verbinden einen beendeten Dienst erst wieder, wenn er einmal aus- und eingeschaltet wurde.
            if (missing == 3) runCatching {
                val pm = c.packageManager
                pm.setComponentEnabledSetting(me, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(me, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP)
            }
        }
    }

    private fun rescan() {
        val list = try { manager?.getActiveSessions(ComponentName(this, ListenerService::class.java)) } catch (e: SecurityException) { null } ?: return
        val before = controller?.sessionToken; val c = pick(list)
        if (c?.sessionToken != before) attach(list)
        else { val old = Store.now.value; show(); if (old?.track != Store.now.value?.track || old?.playing != Store.now.value?.playing) soon() }
    }

    /** Spotify kann mehrere Sitzungen haben. Es zählt die, in der etwas läuft, sonst bleibt es bei der bisherigen. */
    private fun pick(list: List<MediaController>?): MediaController? {
        val l = list.orEmpty().filter { it.packageName == SPOTIFY }; val cur = controller?.sessionToken
        val on = l.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        return on.firstOrNull { it.sessionToken == cur } ?: on.firstOrNull() ?: l.firstOrNull { it.sessionToken == cur } ?: l.firstOrNull { it.metadata != null } ?: l.firstOrNull()
    }

    private val handler = Handler(Looper.getMainLooper())
    private var manager: MediaSessionManager? = null
    var controller: MediaController? = null; private set
    private var lastBroadcast: Pair<String, String>? = null // Titel, URI
    private var lookedUp: String? = null
    private var coverFor: String? = null

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { attach(it) }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) { show(); soon() }
        override fun onPlaybackStateChanged(s: PlaybackState?) {
            show(); soon()
            when (s?.state) {
                PlaybackState.STATE_PLAYING -> SleepTimer.onState(true, false, current()?.track)
                PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> {
                    if (atEdge(s)) AutoNext.stayAwake(5_000)
                    SleepTimer.onState(false, atEdge(s), current()?.track)
                }
            }
        }
        override fun onSessionDestroyed() { controller = null; Store.now.value = null }
    }
    private val tick = object : Runnable {
        override fun run() { observe(); handler.removeCallbacks(this); if (isPlaying()) handler.postDelayed(this, 10_000) }
    }
    private val broadcast = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_USER_PRESENT) { Night.awake(); return }
            val id = i.getStringExtra("id") ?: return
            lastBroadcast = (i.getStringExtra("track") ?: return) to id
        }
    }

    private fun atEdge(s: PlaybackState): Boolean {
        val dur = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        return s.position < 1_000 || (dur > 0 && s.position > dur - 2_000)
    }

    private var want: Boolean? = null
    private var wantUntil = 0L
    private val recheck = Runnable { show() }

    /** Nach dem Antippen gleich den neuen Zustand zeigen. Bestätigt Spotify ihn nicht, gilt nach 2,5 s wieder der echte. */
    fun expect(playing: Boolean) {
        want = playing; wantUntil = SystemClock.elapsedRealtime() + 2_500
        handler.removeCallbacks(recheck); handler.postDelayed(recheck, 2_600); show()
    }

    /** Nur die Anzeige, sofort und ohne zu speichern. Alles kommt vom Handy selbst, nicht aus dem Netz. */
    fun show() {
        val s = controller?.playbackState
        val settled = s == null || s.state == PlaybackState.STATE_PLAYING || ((s.state == PlaybackState.STATE_PAUSED || s.state == PlaybackState.STATE_STOPPED) && !atEdge(s))
        // Beim Puffern und am Kapitelwechsel meldet Spotify kurz „spielt nicht“; der Knopf soll dabei nicht flackern.
        publish(current()?.let { if (settled) it else it.copy(playing = Store.now.value?.playing ?: it.playing) })
    }

    private fun publish(n: NowPlaying?) {
        if (want != null && (isPlaying() == want || SystemClock.elapsedRealtime() >= wantUntil)) want = null
        Store.now.value = want?.let { n?.copy(playing = it) } ?: n
    }

    // Zum Speichern: Titel und Position kommen getrennt an; kurz warten, damit beides zusammenpasst.
    private fun soon() { handler.removeCallbacks(tick); handler.postDelayed(tick, 1_200) }

    override fun onListenerConnected() {
        instance = this
        val m = getSystemService(MediaSessionManager::class.java); manager = m
        val me = ComponentName(this, ListenerService::class.java)
        try {
            m.removeOnActiveSessionsChangedListener(sessions)
            m.addOnActiveSessionsChangedListener(sessions, me, handler)
            attach(m.getActiveSessions(me))
        } catch (e: SecurityException) { instance = null; return }
        runCatching { unregisterReceiver(broadcast) }
        ContextCompat.registerReceiver(this, broadcast, IntentFilter("$SPOTIFY.metadatachanged"), ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(this, broadcast, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onListenerDisconnected() { cleanup(); requestRebind(ComponentName(this, ListenerService::class.java)) }
    override fun onDestroy() { cleanup(); super.onDestroy() }

    private fun cleanup() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        controller?.unregisterCallback(callback); controller = null
        manager?.removeOnActiveSessionsChangedListener(sessions)
        runCatching { unregisterReceiver(broadcast) }
    }

    private fun attach(list: List<MediaController>?) {
        val c = pick(list)
        if (c?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = c
            c?.registerCallback(callback, handler)
        }
        if (c == null) Store.now.value = null else { show(); soon() }
    }

    fun art(): Bitmap? = controller?.metadata?.let { it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART) }

    fun isPlaying() = controller?.playbackState?.state == PlaybackState.STATE_PLAYING

    fun current(): NowPlaying? {
        val c = controller ?: return null
        val m = c.metadata ?: return null
        val st = c.playbackState ?: return null
        val title = m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0)
        val playing = st.state == PlaybackState.STATE_PLAYING
        var pos = st.position.coerceAtLeast(0)
        if (playing && st.lastPositionUpdateTime > 0) pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        if (dur > 0) pos = pos.coerceAtMost(dur)
        val uri = m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf { it.startsWith("spotify:track:") || it.startsWith("spotify:episode:") }
            ?: lastBroadcast?.takeIf { it.first == title }?.second
        return NowPlaying(title, m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "", m.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "", dur, uri, pos, playing)
    }

    private fun observe() {
        val n = current()
        publish(n)
        if (n == null) { AutoNext.observe(null, null); return }
        val series = Core.match(Store.data.value.series, n.album, n.artist, n.track)
        val key = series?.let { it.id + "|" + n.album.lowercase() }
        // Vor dem Timer: Ist der schon abgelaufen, weiß niemand mehr, dass am Folgenende Schluss sein soll.
        AutoNext.observe(n, key)
        InOrder.observe(n, key)
        if (n.playing) SleepTimer.onPlaying(key)
        val before = key?.let { Store.data.value.episodes[it]?.track }
        Store.update { Core.record(it, n, System.currentTimeMillis(), Store.guard, Player.step) }
        if (before != n.track) Player.step = 0
        val ep = key?.let { Store.data.value.episodes[it] }
        Night.observe(n, ep)
        if (series == null) { if (!AutoNext.busy) MusicLog.observe(n) } else if (n.playing) MusicLog.leave()
        if (ep == null) return
        saveCover(ep)
        val id = ep.key + ep.track
        if (n.playing && ep.track == n.track && ep.trackNo == 0 && lookedUp != id && Spotify.connected) {
            lookedUp = id
            Store.scope.launch { Player.enrich(ep) }
        }
    }

    private fun saveCover(e: Episode) {
        if (e.cover != null || coverFor == e.key) return
        val m = controller?.metadata ?: return
        val b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: return
        coverFor = e.key
        Store.scope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(filesDir, "covers").apply { mkdirs() }
                val f = File(dir, "${Integer.toHexString(e.key.hashCode())}.jpg")
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                Store.updateEpisode(e.key) { it.copy(cover = it.cover ?: f.path) }
            }
        }
    }

    /** Die genaue Stelle festhalten, bevor etwas anderes startet. */
    fun remember() = observe()

    fun pauseNow() { observe(); controller?.transportControls?.pause() }
}
