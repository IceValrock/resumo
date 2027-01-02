package de.hoerspielmerker

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h880dp-xhdpi", application = App::class)
class ScreenTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var step1 = true; private var step2 = true; private var step3 = true
    @Before fun allesBereit() { Store.update { it.copy(series = DEFAULT_SERIES) }; Steps.access = { step1 }; Steps.battery = { step2 }; Steps.login = { step3 } }
    @After fun echt() { Steps.access = { hasAccess(it) }; Steps.login = { Spotify.connected } }
    private fun bmp(): Bitmap { val v = rule.activity.window.decorView; return rule.runOnIdle { Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) } } }
    private fun shot(name: String) { rule.waitForIdle(); File("build/shots").mkdirs(); File("build/shots/$name.png").outputStream().use { bmp().compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun bedienung() {
        val t = System.currentTimeMillis()
        fun ep(s: String, al: String, tr: String, pos: Long, ago: Long, done: Boolean = false) = Episode(s, al, "x", tr, "spotify:track:1", pos, 200_000, t - ago * 60_000, trackNo = 7, totalTracks = 20, done = done, plays = if (done) 2 else 0, heardAt = if (done) t - 9_000_000_0 else 0, history = listOf(Spot("Teil 3", null, 95_000, t - 9_000_000)))
        fun art(n: Int): String { val f = File.createTempFile("cover$n", ".png"); val b = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1)
            c.drawColor(listOf(0xFF1E4D6B, 0xFF7A2E2E, 0xFF35593A, 0xFF5B4A7D)[n % 4].toInt()); p.color = 0xFFE9D8A6.toInt(); c.drawCircle(150f + n * 12, 170f, 75f, p); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; return f.path }
        val list = listOf(ep("ddf", "Folge 12: Beispiel mit einem etwas längeren Titel", "Teil 7", 143_000, 5), ep("sinclair", "Folge 3: Beispiel", "Teil 2", 61_000, 300), ep("ddf", "Folge 2: Beispiel", "Teil 20", 190_000, 5000, true))
        Store.update { it.copy(episodes = list.mapIndexed { i, e -> e.copy(cover = art(i)) }.associateBy { e -> e.key },
            series = it.series.map { s -> if (s.id == "sherlock") s.copy(catalog = listOf(CatalogItem("u", "Folge 1: X", art(3), "2000"))) else s }) }
        Store.now.value = NowPlaying("Teil 2", "John Sinclair", "Folge 3: Beispiel", 200_000, null, 61_000, true)
        rule.setContent { AppUi() }
        Thread.sleep(2500); shot("home"); rule.onNodeWithTag("home").performScrollToNode(hasText("Serie hinzufügen")); Thread.sleep(1500); shot("home2")
        rule.onNodeWithTag("home").performScrollToNode(hasText("Hörspiele"))
        rule.onNodeWithText("Timer").performClick(); rule.onNodeWithText("Am Ende der Folge").performClick()
        assertEquals("sinclair|folge 3: beispiel", SleepTimer.state.value?.episode)
        SleepTimer.onPlaying("sinclair|folge 3: beispiel"); assertNotNull(SleepTimer.state.value)
        SleepTimer.onPlaying("ddf|x"); assertNull(SleepTimer.state.value)
        rule.onNodeWithContentDescription("Einstellungen").performClick(); shot("setup")
        rule.onNodeWithText("Fertig").performClick()
        rule.onNodeWithTag("home").performScrollToNode(hasText("Die drei ???")); rule.onNodeWithText("Die drei ???").performClick(); Thread.sleep(1200)
        rule.onNodeWithContentDescription("Mehr zu dieser Folge").performClick(); rule.onNodeWithText("Versprungen? Frühere Stelle wählen").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Tipp auf eine Stelle, dann geht es dort weiter.").assertExists(); rule.onNodeWithText("Schließen").performClick(); shot("series")
rule.onNodeWithText("Gehört 1").performClick(); shot("heard")
        rule.onNodeWithText("Neuen Durchlauf starten").performClick(); rule.onNodeWithText("Neu starten").performClick(); shot("fresh")
        assertTrue(Store.data.value.episodes["ddf|folge 2: beispiel"]!!.fresh)
    }

    @Test fun serieAuswaehlen() {
        Player.search = { listOf(Candidate("a1", "Beispiel Dr. Dr. van Dusen", null, "Fall 01: Beispiel"), Candidate("a2", "Andere Reihe", null, null)) }
        rule.setContent { AppUi("add:Professor van Dusen") }
        rule.onNodeWithText("Hinzufügen").assertIsNotEnabled()
        rule.onNodeWithText("Suchen").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Beispiel Dr. Dr. van Dusen").performClick(); shot("pick")
        rule.onNodeWithText("Hinzufügen").performClick(); rule.waitForIdle()
        val s = Store.data.value.series.last()
        assertEquals("a1", s.artistId); assertEquals(listOf("professor van dusen", "beispiel dr. dr. van dusen"), s.keywords)
    }

    @Test fun sperreFragtNichtNochmalUndTrenntAbspielen() {
        Spotify.block("list", 86_000)
        val e = runCatching { kotlinx.coroutines.runBlocking { Spotify.call("GET", "/search?q=x") } }.exceptionOrNull() as ApiError
        assertEquals(429, e.code); assertTrue(e.waitSec in 85_000..86_001); assertTrue(e.message!!.contains("Uhr"))
        assertNull(Spotify.blockedUntil("play"))
        // Ohne Anmeldung kommt die Wiedergabe bis zur Token-Prüfung, also nicht in die Sperre.
        val p = runCatching { kotlinx.coroutines.runBlocking { Spotify.call("GET", "/me/player/devices") } }.exceptionOrNull() as ApiError
        assertEquals(401, p.code)
    }

    @Test fun teilenAusSpotify() {
        Player.lookup = { Shared(CatalogItem("u", "Fall 01: Beispiel", null, "2000"), "art", "Professor van Dusen") }
        rule.setContent { AppUi() }
        incoming.value = "link"; rule.waitForIdle(); shot("share")
        rule.onNodeWithText("Ganze Serie laden").performClick(); rule.waitForIdle()
        val s = Store.data.value.series.last(); assertEquals("Professor van Dusen", s.name); assertEquals("art", s.artistId); assertEquals("0:0", s.resume)
        rule.onNodeWithText("Neu 1").assertExists()
    }
    @Test fun teilenWaehrendSperreWirdVorgemerkt() {
        Player.lookup = { throw ApiError(429, "Pause.", 5000) }
        rule.setContent { AppUi() }
        incoming.value = "link"; rule.waitForIdle()
        assertEquals(listOf("link"), Store.data.value.pending)
        rule.onNodeWithContentDescription("Zurück").performClick(); rule.onNodeWithTag("home").performScrollToNode(hasText("1 Folge vorgemerkt"))
    }

    @Test fun folgeHinzufuegenTrotzSperre() {
        Spotify.block("list", 5_000)
        val x = Player.fromPreview("abc", org.json.JSONObject("""{"title":"Fall 02: Beispiel","thumbnail_url":"https://i"}"""))
        assertEquals("spotify:album:abc", x.item.uri); assertNull(x.artistId)
        Player.lookup = { x }
        rule.setContent { AppUi() }
        incoming.value = "link2"; rule.waitForIdle()
        rule.onNodeWithText("Ganze Serie laden").assertDoesNotExist()
        rule.onNodeWithText("John Sinclair").performClick()
        rule.onAllNodesWithText("Folge hinzufügen").onLast().performClick(); rule.waitForIdle()
        assertEquals("Fall 02: Beispiel", Store.data.value.series.first { it.id == "sinclair" }.catalog.single().name)
        rule.onNodeWithText("Neu 1").performClick(); rule.onNodeWithText("Abhaken").assertExists(); shot("neu")
    }

    @Test fun specialsBenachrichtigungUndNeuErschienen() {
        val app = rule.activity.application
        val new = CatalogItem("u9", "004/Beispiel neu", null, java.time.LocalDate.now().minusDays(2).toString())
        val cat = listOf("001/Beispiel A", "002/Beispiel B", "003/Beispiel C", "Sonderfolge Winter").mapIndexed { i, n -> CatalogItem("u$i", n, null, "2001-01-01") } + new
        Store.update { it.copy(series = it.series.map { s -> if (s.id == "ddf") s.copy(artistId = "a", catalog = cat) else s }) }
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val s = Store.data.value.series.first()
        NewEpisodes.show(app, s, listOf(new))
        val note = org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).allNotifications.single()
        assertEquals("Neue Folge: Die drei ???", note.extras.getString("android.title")); assertEquals("Folge 4: Beispiel neu", note.extras.getString("android.text"))
        assertNotNull(app.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(7))
        rule.setContent { AppUi() }
        rule.onNodeWithText("Neu erschienen").assertExists(); shot("released")
        openSeries.value = "ddf"; rule.waitForIdle()
        rule.onNodeWithText("0 von 4 gehört").assertExists()
        rule.onNodeWithText("Specials 1").performClick(); rule.onNodeWithText("Sonderfolge Winter").assertExists(); shot("specials")
        rule.onNodeWithText("Neu 4").performClick(); rule.onNodeWithText("Sonderfolge Winter").assertDoesNotExist()
        rule.onNodeWithContentDescription("Zurück").performClick(); rule.onNodeWithContentDescription("Einstellungen").performClick()
        rule.onNodeWithTag("notify").performScrollTo().performClick(); rule.waitForIdle(); shot("notify")
        assertFalse(Store.data.value.notifyNew); assertNull(app.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(7))
    }

    @Test @Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f) fun grosseSchriftSucheUndRueckgaengig() {
        val cat = (1..40).map { CatalogItem("u$it", "%03d/und der Fall Nummer $it".format(it), null, "2001-01-01") } + CatalogItem("x", "Winter-Fälle", null, "2001-01-01")
        val t = System.currentTimeMillis()
        val e = Episode("ddf", "001/und der Fall Nummer 1", "x", "Teil 3", null, 65_000, 200_000, t, trackNo = 3, totalTracks = 20)
        Store.update { it.copy(episodes = mapOf(e.key to e), series = it.series.map { s -> if (s.id == "ddf") s.copy(artistId = "a", catalog = cat) else s }) }
        rule.setContent { AppUi("series:ddf") }
        shot("gross1")
        rule.onAllNodesWithText("Abhaken").onFirst().performClick(); rule.waitForIdle()
        assertTrue(Store.data.value.episodes[e.key]!!.done)
        rule.onNodeWithText("Rückgängig").performClick(); rule.waitForIdle()
        assertEquals(e, Store.data.value.episodes[e.key])
        rule.onNodeWithText("Neu 39").performClick(); rule.onNode(hasSetTextAction()).performTextInput("17"); rule.waitForIdle()
        rule.onNodeWithText("und der Fall Nummer 17").assertExists(); rule.onNodeWithText("und der Fall Nummer 2").assertDoesNotExist(); shot("gross2")
        rule.onNodeWithContentDescription("Mehr").performClick(); rule.onNodeWithText("Einzelne Folge hinzufügen").performClick(); rule.onNodeWithText("Spotify öffnen").assertExists()
        rule.onNodeWithText("Schließen").performClick(); rule.onNodeWithContentDescription("Zurück").performClick(); shot("gross3")
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun fertigEingerichtet() {
        val app = rule.activity.application
        android.provider.Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", app.packageName + "/.ListenerService")
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        app.getSharedPreferences("spotify", 0).edit().putString("refresh", "x").commit(); Spotify.refreshState(); Spotify.block("list", 9_000)
        val t = System.currentTimeMillis()
        val e = Episode("ddf", "001/und der Beispielfall", "x", "Teil 3", null, 65_000, 200_000, t, trackNo = 3, totalTracks = 20)
        val done = (2..4).map { Episode("ddf", "00$it/und der Fall $it", "x", "Teil 9", null, 1, 2, t, done = true, plays = 1, heardAt = t) }
        Store.update { it.copy(episodes = (done + e).associateBy { x -> x.key }, series = it.series.map { s -> if (s.id == "ddf") s.copy(artistId = "a", catalog = (1..30).map { n -> CatalogItem("u$n", "%03d/und der Fall $n".format(n), null, "2001-01-01") } + CatalogItem("w", "Winter", null, "2001-01-01")) else s }) }
        rule.setContent { AppUi() }
        rule.onNodeWithTag("home").performScrollToNode(hasText("Bei neuen Folgen Bescheid geben?")); shot("ready1")
        rule.onNodeWithContentDescription("Einstellungen", useUnmergedTree = true).let { rule.onNodeWithTag("home").performScrollToNode(hasContentDescription("Einstellungen")); it.performClick() }
        rule.onNodeWithText("Dashboard öffnen").assertDoesNotExist(); rule.onNodeWithTag("notify").assertExists(); shot("ready2")
        rule.onNodeWithText("Fertig").performClick()
        openSeries.value = "ddf"; rule.waitForIdle()
        rule.onNodeWithText("Gehört 3").performClick(); shot("ready3")
        rule.onAllNodesWithText("Nochmal").onFirst().performClick(); rule.waitForIdle()
        assertEquals(2, Store.data.value.episodes.values.count { it.done })
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun vorspulen() {
        // Echte Medien-Steuerung mit Android-Attrappe: prüft, dass die Knöpfe beim Spieler ankommen.
        val app = rule.activity.application
        val session = android.media.session.MediaSession(app, "t")
        val c = session.controller; val sh = org.robolectric.Shadows.shadowOf(c)
        sh.setPackageName(SPOTIFY)
        sh.setMetadata(android.media.MediaMetadata.Builder().putString("android.media.metadata.TITLE", "Teil 3").putString("android.media.metadata.ARTIST", "Die drei ???").putString("android.media.metadata.ALBUM", "001/und der Beispielfall").putLong("android.media.metadata.DURATION", 200_000).build())
        sh.setPlaybackState(android.media.session.PlaybackState.Builder().setState(android.media.session.PlaybackState.STATE_PAUSED, 65_000, 1f).build())
        val svc = org.robolectric.Robolectric.setupService(ListenerService::class.java)
        ListenerService::class.java.getDeclaredField("controller").apply { isAccessible = true }.set(svc, c); ListenerService.instance = svc
        try {
            val n = svc.current()!!; assertEquals(65_000, n.pos)
            val e = Episode("ddf", n.album, n.artist, n.track, null, n.pos, n.dur, System.currentTimeMillis(), trackNo = 3, totalTracks = 20)
            Store.update { it.copy(episodes = mapOf(e.key to e)) }; Store.now.value = n
            rule.mainClock.autoAdvance = false
            rule.setContent { AppUi() }; rule.mainClock.advanceTimeBy(1_000)
            rule.onNodeWithTag("home").performScrollToNode(hasText("Teil 3 von 20")); rule.mainClock.advanceTimeBy(500)
            rule.onNodeWithText("1:05").assertExists(); rule.onNodeWithText("3:20").assertExists(); rule.onNodeWithContentDescription("15 Sekunden zurück").assertExists(); rule.onNodeWithContentDescription("30 Sekunden vor").assertExists()
            rule.onNodeWithContentDescription("Nächster Teil").assertHasClickAction()
            val v = rule.activity.window.decorView; File("build/shots").mkdirs()
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
            File("build/shots/spulen.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { ListenerService.instance = null; Store.now.value = null; session.release() }
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun frageAmMorgen() {
        val t = System.currentTimeMillis()
        val e = Episode("ddf", "001/und der Beispielfall", "x", "Teil 15", null, 65_000, 200_000, t, trackNo = 15, totalTracks = 20)
        Store.update { it.copy(episodes = mapOf(e.key to e)) }
        rule.setContent { AppUi() }; rule.waitForIdle()
        fun sp(no: Int) = Spot("Teil $no", null, 130_000, t, no)
        Night.hit.value = NightHit(t - 30_000_000, t - 28_000_000, listOf(e.key to sp(12), "10 Min später" to sp(14), "20 Min später" to sp(15)))
        rule.waitForIdle(); rule.onNodeWithText("Ab dort hören").assertExists(); shot("morgen")
        rule.onNodeWithContentDescription("Ausblenden").performClick(); rule.waitForIdle(); rule.onNodeWithText("Ab dort hören").assertDoesNotExist()
        rule.onNodeWithContentDescription("Einstellungen").performClick(); rule.onNodeWithText("Morgens nachfragen").performScrollTo().performClick(); rule.waitForIdle(); shot("schlaf")
        rule.onNodeWithText("Wiederherstellen").performScrollTo().assertHasClickAction(); rule.onNodeWithText("Jetzt sichern").assertExists(); shot("sichern")
        assertFalse(Store.data.value.sleepAsk)
    }

    @Test fun sperrbildschirm() {
        val app = rule.activity.application; val nm = app.getSystemService(android.app.NotificationManager::class.java)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val e = Episode("ddf", "001/und der Beispielfall", "Die drei ???", "Teil 3", null, 65_000, 200_000, 1, trackNo = 3, totalTracks = 20)
        val n = NowPlaying("Teil 3", "Die drei ???", e.album, 200_000, null, 65_000, true)
        Store.update { it.copy(episodes = mapOf(e.key to e)) }
        SleepTimer.cancel(); Store.now.value = NowPlaying("Lied", "Band", "Platte", 1, null, 1, true); idle(); assertEquals(0, nm.activeNotifications.size)
        Store.now.value = n; idle()
        fun note() = nm.activeNotifications.single().notification
        // Robolectric stellt Broadcasts an Empfänger ohne Filter nicht zu; das echte Android schon.
        fun view(big: Boolean = true) = (if (big) note().bigContentView else note().contentView).apply(rule.activity, android.widget.FrameLayout(rule.activity))
        fun press(id: Int) { view().findViewById<android.view.View>(id).performClick(); LockActions().onReceive(app, org.robolectric.Shadows.shadowOf(app).broadcastIntents.last().also { assertEquals(LockActions::class.java.name, it.component!!.className) }); idle() }
        fun text(id: Int) = view().findViewById<android.widget.TextView>(id).text.toString()
        fun seen(id: Int) = view().findViewById<android.view.View>(id).visibility == android.view.View.VISIBLE
        fun pic(name: String, big: Boolean, width: Int = 358) = rule.runOnUiThread {
            val d = rule.activity.resources.displayMetrics.density; val v = view(big); val w = (width * d).toInt(); val lp = v.layoutParams.height
            v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), if (lp > 0) android.view.View.MeasureSpec.makeMeasureSpec(lp, android.view.View.MeasureSpec.EXACTLY) else 0); v.layout(0, 0, w, v.measuredHeight)
            val b = Bitmap.createBitmap(w, v.measuredHeight, Bitmap.Config.ARGB_8888); b.eraseColor(0xFFB8B8C0.toInt()); v.draw(android.graphics.Canvas(b)); File("build/shots").mkdirs()
            File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals("Die drei ???, Folge 1, Teil 3 von 20", text(R.id.text)); assertEquals("Timer 30 Min", text(R.id.more)); assertFalse(seen(R.id.off)); assertFalse(seen(R.id.bar))
        assertEquals(android.app.Notification.VISIBILITY_PUBLIC, note().visibility); pic("lock1", true)
        SleepTimer.startMinutes(20); idle(); assertEquals("Folge 1, Teil 3 von 20", text(R.id.text)); assertEquals("+ 10 Min", text(R.id.more)); assertTrue(seen(R.id.off)); assertTrue(seen(R.id.bar))
        press(R.id.more); assertTrue(SleepTimer.state.value!!.at - System.currentTimeMillis() > 29 * 60_000)
        // Mit Cover und halb abgelaufen
        val art = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).apply {
            drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 300f, 300f, 0xFF0E7C86.toInt(), 0xFFE8E0D0.toInt(), android.graphics.Shader.TileMode.CLAMP) })
            drawCircle(220f, 120f, 60f, android.graphics.Paint().apply { color = 0xFFE0523A.toInt() })
        } }
        val cover = File(app.filesDir, "c.png").also { f -> f.outputStream().use { art.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val x = LockScreen.content(Store.data.value, n, TimerState(System.currentTimeMillis() + 754_000, from = System.currentTimeMillis() - 700_000), false)!!.copy(cover = cover.path)
        assertTrue(x.left in 48..54)
        nm.notify(11, LockScreen.build(app, x, LockScreen.backdrop(art))); pic("lock2", true); pic("lock4", false)
        // Android selbst darf keinen Rahmen mehr darum bauen.
        val real = android.app.Notification.Builder.recoverBuilder(app, note())
        assertEquals(R.layout.lock_big, real.createBigContentView().layoutId); assertEquals(R.layout.lock, real.createContentView().layoutId)
        nm.notify(11, LockScreen.build(app, x.copy(warning = true, playing = false), LockScreen.backdrop(art))); assertEquals("gleich Pause", text(R.id.label)); pic("lock3", true)
        press(R.id.off); assertNull(SleepTimer.state.value); assertFalse(seen(R.id.off))
        for ((name, res) in listOf("icon" to R.mipmap.ic_launcher, "note" to R.drawable.ic_note, "mono" to R.drawable.ic_mono)) {
            val i = rule.activity.getDrawable(res)!!; val b = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888); if (name != "icon") b.eraseColor(0xFF333344.toInt())
            i.setBounds(0, 0, 432, 432); i.draw(android.graphics.Canvas(b)); File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        Store.update { it.copy(lockScreen = false) }; idle(); assertEquals(0, nm.activeNotifications.size); Store.now.value = null
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun fruehereStellen() {
        val t = System.currentTimeMillis()
        val e = Episode("ddf", "Folge 5: Sturmnacht 1", "x", "Teil 3 - Folge 5: Sturmnacht 1", null, 71_000, 190_000, t, history = listOf(
            Spot("Teil 3 - Folge 5: Sturmnacht 1", null, 63_000, t, 0, "Timer gestellt"), Spot("Teil 2 - Folge 5: Sturmnacht 1", null, 107_000, t - 1_140_000, 0, "vor dem Springen"), Spot("Ohne Nummer", null, 97_000, t - 25_200_000)))
        Store.update { it.copy(episodes = mapOf(e.key to e)) }
        openSeries.value = "ddf"; rule.setContent { AppUi() }; rule.waitForIdle()
        rule.onNodeWithText("Teil 3, bei 1:11", substring = true).assertExists()
        rule.onNodeWithContentDescription("Mehr zu dieser Folge").performClick(); rule.onNodeWithText("Versprungen? Frühere Stelle wählen").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Teil 3 bei 1:03").assertExists(); rule.onNodeWithText("Ohne Nummer bei 1:37").assertExists(); rule.onNodeWithText("vor dem Springen, vor 19 Minuten").assertExists()
        rule.onNodeWithText("Schließen").performClick(); rule.onNodeWithContentDescription("Mehr").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("Erst Spotify verbinden").assertCountEquals(2)
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun eigeneMeldung() {
        val e = Episode("ddf", "Folge 5: Sturmnacht 1", "x", "Teil 3", null, 71_000, 190_000, System.currentTimeMillis())
        Store.update { it.copy(episodes = mapOf(e.key to e)) }
        openSeries.value = "ddf"; rule.setContent { AppUi() }; rule.waitForIdle()
        rule.onNodeWithText("Abhaken").performClick(); rule.waitForIdle(); rule.onNodeWithText("Als gehört abgehakt").assertExists(); shot("meldung")
        rule.onNodeWithText("Rückgängig").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Als gehört abgehakt").assertDoesNotExist(); assertFalse(Store.data.value.episodes[e.key]!!.done)
        // Neue ersetzt alte, Antippen schließt, und von selbst geht sie auch weg.
        rule.onNodeWithText("Abhaken").performClick(); rule.waitForIdle(); Store.message.value = "Zweite"; rule.waitForIdle()
        rule.onNodeWithText("Als gehört abgehakt").assertDoesNotExist(); rule.onNodeWithText("Zweite").performClick(); rule.waitForIdle(); rule.onNodeWithText("Zweite").assertDoesNotExist()
        Store.message.value = "Dritte"; rule.waitForIdle(); rule.onNodeWithText("Dritte").assertExists()
        rule.mainClock.advanceTimeBy(8_000); rule.waitForIdle(); rule.onNodeWithText("Dritte").assertDoesNotExist()
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun reihenTrennen() {
        fun l(p: String, n: Int) = (1..n).map { CatalogItem("$p$it", "${p}Folge $it: Beispiel $it", null, "2000-01-01") }
        Store.update { d -> d.copy(series = d.series.map { if (it.id == "sinclair") it.copy(catalog = l("", 20) + l("Tonstudio Braun, ", 15) + l("Classics ", 8) + l("Sinclair Academy, ", 5)) else it }) }
        openSeries.value = "sinclair"; rule.setContent { AppUi() }; rule.waitForIdle()
        rule.onNodeWithText("Neu 48").performClick(); rule.waitForIdle()
        rule.onNodeWithText("0 von 20 gehört").assertExists(); rule.onNodeWithText("Tonstudio Braun, Folge 1").assertDoesNotExist(); shot("reihen1")
        rule.onNodeWithText("Tonstudio Braun 15").performClick(); rule.waitForIdle()
        rule.onNodeWithText("0 von 15 gehört").assertExists(); shot("reihen2")
        // „Diese und alle davor“ bleibt in der Reihe.
        rule.onAllNodesWithText("Abhaken")[2].performClick(); rule.onNodeWithText("Diese und alle davor").performClick(); rule.waitForIdle()
        assertEquals(3, Store.data.value.episodes.size); assertTrue(Store.data.value.episodes.values.all { it.done && it.album.startsWith("Tonstudio Braun") })
        rule.onNodeWithText("3 von 15 gehört").assertExists(); assertEquals("Tonstudio Braun", Store.data.value.series.first { it.id == "sinclair" }.group)
        // Die Suche findet quer durch alle Reihen.
        rule.onNodeWithText("Nummer oder Titel suchen").performTextInput("5"); rule.waitForIdle(); rule.onNodeWithText("Folge 5").assertExists(); rule.onNodeWithText("Tonstudio Braun, Folge 5").assertExists()
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun musikReiter() {
        val t = System.currentTimeMillis()
        Store.update { it.copy(music = listOf("Autofahrt" to "Lied Eins", "Rock Klassiker" to "Lied Zwei", "Lieblingssongs" to "Lied Drei").mapIndexed { i, (n, l) -> Music("spotify:playlist:$i", n, null, l, "Band ${i + 1}", null, 0, t - i * 7_200_000L) }) }
        rule.setContent { AppUi() }; rule.waitForIdle(); rule.onNodeWithText("Musik").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Autofahrt").assertExists(); rule.onNodeWithText("Davor gehört").assertExists()
        rule.onNodeWithContentDescription("Zufallswiedergabe").performClick(); rule.waitForIdle(); assertTrue(Store.data.value.music.first().shuffle); shot("musik")
        rule.onNodeWithContentDescription("Nächstes Lied").assertDoesNotExist()
        fun lauf(l: String, on: Boolean) { rule.runOnUiThread { Store.now.value = NowPlaying(l, "Band 1", "Platte", 200_000, null, 5_000, on) }; rule.waitForIdle() }
        lauf("Lied Eins", true); rule.onNodeWithContentDescription("Pause").assertExists(); rule.onNodeWithContentDescription("Voriges Lied").assertExists(); shot("musik-laeuft")
        // Gleich nach dem Weiterblättern: neues Lied anzeigen, Knöpfe stehen lassen.
        lauf("Lied Neu", true); rule.onNodeWithText("Lied Neu, Band 1").assertExists(); rule.onNodeWithContentDescription("Nächstes Lied").assertExists()
        lauf("Lied Eins", false); rule.onNodeWithContentDescription("Weiterhören").assertExists(); rule.onNodeWithContentDescription("Nächstes Lied").assertExists()
        rule.runOnUiThread { Store.now.value = null }; rule.waitForIdle(); rule.onNodeWithText("Weiterhören").assertExists()
        rule.onAllNodesWithContentDescription("Aus der Liste entfernen")[0].performClick(); rule.waitForIdle(); rule.onNodeWithText("Rock Klassiker").assertDoesNotExist()
        rule.onNodeWithText("Rückgängig").performClick(); rule.waitForIdle(); rule.onNodeWithText("Rock Klassiker").assertExists()
        rule.onAllNodesWithText("Hörspiele")[0].performClick(); rule.waitForIdle(); rule.onNodeWithTag("home").assertExists()
    }

    /** Ein gemaltes Nachtbild als Platzhalter, damit in den Bildern fürs Readme keine echten Cover stecken. */
    private fun scene(n: Int): String {
        val f = File.createTempFile("bild$n", ".png"); val b = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1); val r = java.util.Random(n * 77L)
        val (a, z) = listOf(0xFF17254F to 0xFFB0567A, 0xFF4A1020 to 0xFFE07A3A, 0xFF0F3D3E to 0xFF7FB069, 0xFF2B1B4D to 0xFF8E6BD1, 0xFF0B3558 to 0xFF4FB3C8, 0xFF3A2A12 to 0xFFD9A441)[n % 6]
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, 400f, a.toInt(), z.toInt(), android.graphics.Shader.TileMode.CLAMP); c.drawRect(0f, 0f, 400f, 400f, p); p.shader = null
        p.color = 0xFFFFFFFF.toInt(); repeat(30) { c.drawCircle(r.nextFloat() * 400, r.nextFloat() * 180, 1f + r.nextFloat() * 1.5f, p) }
        p.color = 0xFFF7E7B4.toInt(); c.drawCircle(90f + r.nextInt(220), 110f, 42f, p)
        for (k in 0..2) { p.color = android.graphics.Color.argb(150 + k * 50, 10, 12, 26); val h = android.graphics.Path(); h.moveTo(0f, 400f); var x = 0f; while (x <= 420) { h.lineTo(x, 250f + k * 45 - 35 * kotlin.math.sin(x / (45 + 15 * k) + n + k)); x += 8 }; h.lineTo(420f, 400f); c.drawPath(h, p) }
        p.color = 0xFF0A0C1A.toInt(); val x = 60f + r.nextInt(220); c.drawRect(x, 200f, x + 46, 340f, p); val d = android.graphics.Path(); d.moveTo(x - 8, 200f); d.lineTo(x + 23, 150f); d.lineTo(x + 54, 200f); c.drawPath(d, p); p.color = 0xFFF2B84B.toInt(); c.drawRect(x + 16, 222f, x + 30, 244f, p)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; return f.path
    }
    @Test @Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi") fun bilderFuersReadme() {
        val app = rule.activity.application
        android.provider.Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", app.packageName + "/.ListenerService")
        app.getSharedPreferences("spotify", 0).edit().putString("refresh", "x").commit(); Spotify.refreshState()
        val t = System.currentTimeMillis(); val art = (0..11).map { scene(it) }
        fun cat(o: Int, vararg n: String) = n.mapIndexed { i, x -> CatalogItem("spotify:album:$o$i", "Folge ${i + 1}: $x", art[(o + i) % 12], "2000-01-01") }
        fun ep(s: String, al: String, no: Int, pos: Long, c: Int, ago: Long, done: Boolean = false) = Episode(s, al, "x", "Teil $no", "spotify:track:1", pos, 214_000, t - ago * 60_000, trackNo = no, totalTracks = 24, cover = art[c], done = done, plays = if (done) 1 else 0, heardAt = if (done) t - ago * 60_000 else 0)
        val l = listOf(ep("a", "Folge 3: Das Licht im Leuchtturm", 9, 83_000, 2, 1), ep("b", "Folge 2: Nebel über dem Moor", 4, 61_000, 7, 900), ep("c", "Folge 1: Der stille Gast", 14, 120_000, 3, 4000), ep("a", "Folge 1: Spuren im Sand", 24, 0, 0, 9000, true), ep("a", "Folge 2: Die rote Laterne", 24, 0, 1, 8000, true))
        Store.update { Data(series = listOf(Series("a", "Die Hafendetektive", listOf("hafen"), artistId = "hafen", catalog = cat(0, "Spuren im Sand", "Die rote Laterne", "Das Licht im Leuchtturm", "Der leere Kutter", "Die Karte des Lotsen", "Flaschenpost", "Sturmnacht", "Das Funkgerät")),
            Series("b", "Inspektor Grau", listOf("grau"), artistId = "grau", catalog = cat(6, "Der Mann am Gleis", "Nebel über dem Moor", "Tinte")), Series("c", "Nachtzug", listOf("nachtzug"), artistId = "nachtzug", catalog = cat(3, "Der stille Gast", "Halt auf freier Strecke"))),
            episodes = l.associateBy { it.key }, notifyNew = false, music = listOf("Autofahrt" to "Lange Straße", "Küche laut" to "Pfannenwender", "Lieblingssongs" to "Septemberlicht", "Regen" to "Graue Dächer").mapIndexed { i, (n, x) -> Music("spotify:playlist:$i", n, art[4 + i], x, "Beispielband", null, 0, t - i * 7_200_000L) }) }
        Store.now.value = NowPlaying("Teil 9", "Hafen", "Folge 3: Das Licht im Leuchtturm", 214_000, null, 83_000, true)
        fun pic(n: String) { rule.waitForIdle(); Thread.sleep(1200); rule.waitForIdle(); shot("readme-$n") }
        rule.setContent { AppUi() }; pic("start"); rule.onNodeWithTag("home").performScrollToNode(hasText("Serie hinzufügen")); pic("serien")
        rule.onNodeWithText("Musik").performClick(); pic("musik"); openSeries.value = "a"; rule.waitForIdle(); rule.onNodeWithText("Neu 5").performClick(); pic("folgen")
        rule.onNodeWithText("Offen 1").performClick(); pic("offen")
    }

    @Test fun rueckfrageVorDemWiederherstellen() {
        var ok = 0; var no = 0; val s = DEFAULT_SERIES.first().id
        val d = Data(episodes = listOf(Episode(s, "Folge 1", "X", "Teil 1", null, 9, 99, 1), Episode(s, "Folge 2", "X", "Teil 1", null, 9, 99, 1, done = true)).associateBy { it.key })
        rule.setContent { RestoreDialog(Backup.Found(d, 1_767_000_000_000), { no++ }) { ok++ } }; rule.waitForIdle()
        rule.onNodeWithText("1 angefangene und 1 gehörte", substring = true).assertExists(); rule.onNodeWithText("Abbrechen").performClick(); rule.onNodeWithText("Wiederherstellen").performClick()
        assertEquals(1 to 1, ok to no)
    }

    @Test @Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f) fun ersteSchritte() {
        step1 = false; step2 = false; step3 = false
        // Das Speichern aus der Vorbereitung läuft im Hintergrund noch nach.
        Thread.sleep(500); File(rule.activity.filesDir, "data.json").delete()
        Store.init(rule.activity); assertTrue("frisch installiert ist leer", Store.data.value.series.isEmpty())
        Store.now.value = NowPlaying("Lied", "Band", "Platte", 200_000, null, 5_000, true)
        val seen = ArrayList<String>(); Player.search = { seen.add(it); listOf(Candidate("a1", "Die drei ???", null, "Folge 1")) }
        fun wieder() { rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle() }
        rule.setContent { AppUi() }; rule.waitForIdle()
        rule.onNodeWithText("Schritt 1 von 4").assertExists(); rule.onNodeWithText("Serie hinzufügen").assertDoesNotExist(); rule.onNodeWithText("In Spotify", substring = true).assertDoesNotExist(); shot("start1")
        step1 = true; wieder(); rule.onNodeWithText("Akku freigeben").assertExists(); shot("start2")
        rule.onNodeWithText("Später").performClick(); rule.waitForIdle(); rule.onNodeWithText("Mit Spotify verbinden").assertExists(); shot("start3")
        step3 = true; wieder(); rule.onNodeWithText("Welche Serie hörst du?").assertExists(); shot("start4")
        rule.onNodeWithText("Die drei ???").performClick(); rule.waitForIdle(); assertEquals("sucht von selbst", listOf("Die drei ???"), seen)
        rule.onNodeWithText("z. B. Folge 1").performClick(); rule.onNodeWithText("Hinzufügen").performClick(); rule.waitForIdle()
        assertTrue("drei fragezeichen" in Store.data.value.series.single().keywords)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle(); rule.onNodeWithText("Such dir eine Folge aus").assertExists(); shot("start5")
        val id = Store.data.value.series.single().id; val e = Episode(id, "Folge 1", "x", "Teil 1", null, 5, 9, 9)
        Store.update { it.copy(episodes = mapOf(e.key to e)) }; rule.waitForIdle(); rule.onNodeWithText("Such dir eine Folge aus").assertDoesNotExist()
    }

    @Test fun laufendeFolgeStehtObenAuchWennAbgehakt() {
        val a = Episode("ddf", "Folge 1: Alt", "x", "Teil 3", null, 5_000, 200_000, 1, done = true); val b = Episode("ddf", "Folge 2: Offen", "x", "Teil 1", null, 5_000, 200_000, 9)
        Store.update { it.copy(episodes = listOf(a, b).associateBy { e -> e.key }) }
        Store.now.value = NowPlaying("Teil 3", "Die drei ???", "Folge 1: Alt", 200_000, null, 5_000, true)
        rule.setContent { AppUi() }; rule.waitForIdle()
        rule.onNodeWithContentDescription("Pause").assertExists(); rule.onNodeWithText("Weiterhören").assertDoesNotExist()
        rule.runOnUiThread { Store.now.value = null }; rule.waitForIdle(); rule.onNodeWithText("Weiterhören").assertExists()
    }
}
