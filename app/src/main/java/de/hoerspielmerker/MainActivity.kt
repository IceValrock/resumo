package de.hoerspielmerker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.animation.*
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        if (savedInstanceState == null) receive(intent)
        setContent { AppUi() }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    private fun receive(i: Intent?) {
        i?.getStringExtra(NewEpisodes.EXTRA_SERIES)?.let { openSeries.value = it }
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { incoming.value = it } }
}

private val Bg = Color(0xFF14161F); private val Panel = Color(0xFF212431); private val Amber = Color(0xFFF2B84B)
private val Track = Color(0xFF343849)
private val Ink = Color(0xFFF1EFE8); private val Soft = Color(0xFFB4B6C4)
private val Colors = darkColorScheme(primary = Amber, onPrimary = Bg, background = Bg, onBackground = Ink, surface = Bg, onSurface = Ink,
    onSurfaceVariant = Soft, surfaceVariant = Panel, secondaryContainer = Color(0xFF3A3423), onSecondaryContainer = Amber,
    surfaceContainerHigh = Panel, surfaceContainer = Panel, surfaceContainerLow = Panel, outline = Color(0xFF6C7082), outlineVariant = Color(0xFF363A4A))

/** Cover, dessen Farbe oben hinter dem Bildschirm liegt. */
private val washCover = mutableStateOf<String?>(null)
@Composable
private fun Wash(cover: String?) = DisposableEffect(cover) { washCover.value = cover ?: ""; onDispose { washCover.value = null } }

private class Notice(val text: String, val back: (() -> Unit)?, val until: Long)

/** Eigene Meldung am unteren Rand. Antippen schließt sie. */
@Composable
private fun NoticeBar(n: Notice?, modifier: Modifier, close: () -> Unit) {
    var last by remember { mutableStateOf(n) }
    if (n != null) last = n
    AnimatedVisibility(n != null, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        last?.let { x ->
            val shape = RoundedCornerShape(20.dp)
            Row(Modifier.padding(16.dp).fillMaxWidth().clip(shape).background(Color(0xFF2C3040)).border(1.dp, Color(0xFF434859), shape).clickable(onClick = close).semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).background(Amber, CircleShape), contentAlignment = Alignment.Center) { Icon(if (x.back != null) Icons.Default.Check else Icons.Default.Info, null, Modifier.size(20.dp), tint = Bg) }
                Text(x.text, Modifier.weight(1f).padding(vertical = 6.dp), color = Ink, fontSize = 15.sp, lineHeight = 20.sp)
                x.back?.let { TextButton({ it(); close() }) { Text("Rückgängig", fontWeight = FontWeight.Bold) } }
            }
        }
    }
}

/** Aus Spotify geteilter Text, der noch zugeordnet werden muss. */
val incoming = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
/** Serie, die nach dem Tippen auf eine Benachrichtigung aufgehen soll. */
val openSeries = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

fun hasAccess(c: android.content.Context) = NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

@Composable
fun AppUi(start: String = "home") {
    val data by Store.data.collectAsState()
    val message by Store.message.collectAsState()
    var screen by rememberSaveable { mutableStateOf(start) }
    val shared by incoming.collectAsState()
    val wanted by openSeries.collectAsState()
    LaunchedEffect(wanted) { wanted?.let { openSeries.value = null; screen = "series:$it" } }
    LaunchedEffect(shared) { shared?.let { incoming.value = null; screen = "share:$it" } }
    val undo by Store.undo.collectAsState()
    var notice by remember { mutableStateOf<Notice?>(null) }
    // Immer nur eine Meldung: Die neue ersetzt die alte, statt sich anzustellen.
    LaunchedEffect(message) { message?.let { Store.message.value = null; notice = Notice(it, null, SystemClock.elapsedRealtime() + 6_000) } }
    LaunchedEffect(undo) { undo?.let { (text, back) -> Store.undo.value = null; notice = Notice(text, back, SystemClock.elapsedRealtime() + 7_000) } }
    LaunchedEffect(notice) { notice?.let { delay(it.until - SystemClock.elapsedRealtime()); notice = null } }
    // Bei ausgeschaltetem Bildschirm steht delay still. Abgelaufenes deshalb beim Zurückkommen wegräumen.
    LifecycleResumeEffect(Unit) { if (notice?.let { it.until <= SystemClock.elapsedRealtime() } == true) notice = null; onPauseOrDispose { } }
    val ctx = LocalContext.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { while (true) { ListenerService.sync(ctx); delay(2_000) } } }
    var wash by remember { mutableStateOf(Bg) }
    LaunchedEffect(washCover.value) { val c = washCover.value; wash = if (c == null) Bg else Color(Tint.load(ctx, c.ifEmpty { null })) }
    val tint by androidx.compose.animation.animateColorAsState(wash, androidx.compose.animation.core.tween(600), label = "Farbe")
    MaterialTheme(colorScheme = Colors) {
        BackHandler(screen != "home") { screen = "home" }
        Scaffold(bottomBar = {
            if (screen == "home" || screen == "music") NavigationBar(containerColor = Color(0xFF191B26)) {
                val c = NavigationBarItemDefaults.colors(selectedIconColor = Amber, selectedTextColor = Amber, indicatorColor = Color.Transparent, unselectedIconColor = Soft, unselectedTextColor = Soft)
                NavigationBarItem(screen == "home", { screen = "home" }, { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_note), null, Modifier.size(24.dp)) }, label = { Text("Hörspiele") }, colors = c)
                NavigationBarItem(screen == "music", { screen = "music" }, { Icon(androidx.compose.ui.res.painterResource(R.drawable.car_music), null, Modifier.size(24.dp)) }, label = { Text("Musik") }, colors = c)
            }
        }) { pad ->
            Box(Modifier.fillMaxSize().drawBehind { val h = 460.dp.toPx(); drawRect(Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0.55f), Color.Transparent), 0f, h), size = size.copy(height = h.coerceAtMost(size.height))) }.padding(pad)) {
                val series = data.series.firstOrNull { "series:" + it.id == screen }
                when {
                    screen.startsWith("share:") -> ShareScreen(screen.removePrefix("share:"), data, { screen = "home" }) { screen = "series:$it" }
                    screen.startsWith("add:") -> PickSeries(null, screen.removePrefix("add:"), { screen = "home" }) { screen = "series:$it" }
                    screen.startsWith("edit:") -> data.series.firstOrNull { "edit:" + it.id == screen }?.let { s -> PickSeries(s, s.name, { screen = "series:" + s.id }) { screen = "series:$it" } }
                    screen == "music" -> MusicScreen(data) { screen = it }
                    screen == "setup" -> Setup(data) { screen = "home" }
                    series != null -> SeriesScreen(series, data, { screen = "edit:" + series.id }, { screen = "setup" }) { screen = "home" }
                    else -> Home(data) { screen = it }
                }
                NoticeBar(notice, Modifier.align(Alignment.BottomCenter)) { notice = null }
            }
        }
    }
}

@Composable
private fun Cover(model: Any?, title: String, size: Dp?, modifier: Modifier = Modifier) {
    val m = (if (size != null) modifier.size(size) else modifier.fillMaxWidth().aspectRatio(1f)).clip(RoundedCornerShape(8.dp)).background(if (model == null) Color(Tint.forName(title)) else Track)
    Box(m, contentAlignment = Alignment.Center) {
        if (model == null) Text(if ("???" in title) "???" else title.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, color = Ink, fontWeight = FontWeight.Bold, fontSize = if (size == null) 34.sp else if (size > 120.dp) 44.sp else 18.sp)
        else AsyncImage(if (model.toString().startsWith("/")) java.io.File(model.toString()) else model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Home(data: Data, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val now by Store.now.collectAsState()
    val login by Spotify.login.collectAsState()
    var check by remember { mutableIntStateOf(0) } // nach der Rückkehr aus den Einstellungen neu nachsehen
    val step = remember(check, login, data.series.isEmpty(), data.episodes) { Steps.next(ctx, data) }
    // Solange die Einrichtung läuft und noch nichts da ist, lenkt sonst nichts ab.
    val blank = data.series.isEmpty() && step in 1..3
    var notes by remember { mutableStateOf(NewEpisodes.allowed(ctx)) }
    LifecycleResumeEffect(Unit) { Spotify.refreshState(); check++; ListenerService.instance?.show(); notes = NewEpisodes.allowed(ctx); Night.check(); LockScreen.refresh(); onPauseOrDispose { } }
    val night by Night.hit.collectAsState()
    LaunchedEffect(data.series.size) { Player.fillCovers() }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        notes = ok; if (!ok) ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }
    val askNotes = step == 0 && data.notifyNew && !notes && data.series.any { it.artistId != null && it.catalog.isNotEmpty() }
    val matched = now?.let { n -> Core.match(data.series, n.album, n.artist, n.track) }
    val liveKey = matched?.let { it.id + "|" + now!!.album.lowercase() }
    val open = data.episodes.values.filter { !it.done && !it.fresh }.sortedByDescending { it.at }
    // Was läuft, steht oben, auch wenn die Folge schon als gehört abgehakt ist.
    val hero = open.firstOrNull { it.key == liveKey } ?: data.episodes[liveKey]?.takeIf { now?.playing == true && !it.fresh } ?: open.firstOrNull()
    val released = remember(data) { Core.recentOf(data, java.time.LocalDate.now()).take(12) }
    val others = open.filter { it.key != hero?.key }.take(12)

    Wash(hero?.cover)
    LazyColumn(Modifier.fillMaxSize().testTag("home"), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        item {
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hörspiele", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton({ go("setup") }) { Icon(Icons.Default.Settings, "Einstellungen", tint = Soft) }
            }
        }
        if (step > 0) item { Box(Modifier.padding(horizontal = 20.dp)) { StepCard(step, { Steps.later(step); check++ }, go) } }
        night?.let { h -> data.episodes[h.options.first().first]?.let { e -> item { Box(Modifier.padding(horizontal = 20.dp)) { NightCard(h, e) } } } }
        hero?.let { e -> item { Hero(e, data, now?.takeIf { e.key == liveKey }, now?.playing == true) { go("series:" + e.seriesId) } } }
        now?.takeIf { !blank && matched == null && it.track.isNotBlank() }?.let { n ->
            item {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("In Spotify: ${n.track}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${n.artist}, steht unter „Musik“", color = Soft, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton({ go("add:" + n.artist.substringBefore(",")) }) { Text("Als Serie") }
                }
            }
        }
        if (data.pending.isNotEmpty()) item {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (data.pending.size == 1) "1 Folge vorgemerkt" else "${data.pending.size} Folgen vorgemerkt")
                }
                TextButton({ go("share:" + data.pending.first()) }) { Text("Zuordnen") }
            }
        }
        if (askNotes) item {
            Box(Modifier.padding(horizontal = 20.dp)) { Panel {
                Text("Bei neuen Folgen Bescheid geben?", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Ich sehe einmal am Tag nach, ob in deinen Serien etwas erschienen ist.", color = Soft)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ permission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }) { Text("Ja, gern") }
                    TextButton({ Store.update { it.copy(notifyNew = false) }; NewEpisodes.schedule(ctx) }) { Text("Nein", color = Soft) }
                }
            } }
        }
        if (released.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Neu erschienen", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(released, { it.key }) { e ->
                        Column(Modifier.width(124.dp).clickable { Player.startFresh(e) }) {
                            Box { Cover(e.cover, seriesName(e, data), 124.dp); PlayDot(Modifier.align(Alignment.BottomEnd).padding(8.dp)) }
                            Spacer(Modifier.height(8.dp))
                            Text(Core.pretty(e.album).second, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp)
                            Text(listOfNotNull(seriesName(e, data), Core.pretty(e.album, seriesName(e, data)).first).joinToString(", "), color = Soft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (others.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Auch angefangen", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(others, { it.key }) { e ->
                        Column(Modifier.width(124.dp).clickable { Player.resume(e) }) {
                            Box { Cover(e.cover, seriesName(e, data), 124.dp); PlayDot(Modifier.align(Alignment.BottomEnd).padding(8.dp)) }
                            Spacer(Modifier.height(8.dp))
                            Text(Core.pretty(e.album).second, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp)
                            Text(where(e), color = Soft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (data.series.isNotEmpty()) item { Text("Serien", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        // Ohne Serie steht die Auswahl schon in der Karte oben.
        if (data.series.isNotEmpty()) items((data.series + null).chunked(2)) { row ->
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { s -> if (s != null) SeriesTile(s, data, Modifier.weight(1f)) { go("series:" + s.id) } else AddTile(Modifier.weight(1f)) { go("add:") } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PlayDot(modifier: Modifier) = Box(modifier.size(34.dp).clip(CircleShape).background(Amber), contentAlignment = Alignment.Center) { Icon(Icons.Default.PlayArrow, "Weiterhören", tint = Bg) }

@Composable
private fun SeriesTile(s: Series, data: Data, modifier: Modifier, open: () -> Unit) {
    val eps = data.episodes.values.filter { it.seriesId == s.id }
    val special = remember(data, s) { Core.specialsOf(data, s) }
    fun normal(e: Episode) = e.album.lowercase() !in special
    val heard = eps.count { it.done && normal(it) }
    val fresh = remember(data, s) { Core.freshOf(data, s) }
    val total = fresh.count { normal(it) } + eps.count { !it.fresh && normal(it) }
    val cover = eps.filter { !it.done && !it.fresh && it.cover != null }.maxByOrNull { it.at }?.cover ?: fresh.firstNotNullOfOrNull { it.cover } ?: eps.maxByOrNull { it.heardAt }?.cover
    Column(modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = open)) {
        Cover(cover, s.name, null)
        Spacer(Modifier.height(8.dp))
        Text(s.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(when { total == 0 -> if (Spotify.blockedUntil("list") != null) "Liste lädt später" else "Reihe auswählen"; heard == 0 -> if (total == 1) "1 Folge" else if (s.resume != null) "Über $total Folgen" else "$total Folgen"; s.resume != null -> "$heard gehört"; else -> "$heard von $total gehört" }, color = if (total == 0) Amber else Soft, fontSize = 14.sp)
        if (heard > 0) { Spacer(Modifier.height(6.dp)); LinearProgressIndicator({ heard / total.toFloat() }, Modifier.fillMaxWidth().padding(bottom = 6.dp), trackColor = Track, drawStopIndicator = {}) }
    }
}

@Composable
private fun AddTile(modifier: Modifier, add: () -> Unit) {
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF454A5E), RoundedCornerShape(8.dp)).clickable(onClick = add), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Default.Add, null, Modifier.size(36.dp), tint = Amber); Text("Serie hinzufügen", color = Soft, fontSize = 14.sp) }
    }
}

/** Die aktuelle Folge: groß, mit einem einzigen Knopf für Weiter oder Pause. */
@Composable
private fun Hero(e: Episode, data: Data, live: NowPlaying?, anything: Boolean, open: () -> Unit) {
    val playing = live?.playing == true
    val timer by SleepTimer.state.collectAsState()
    val warning by SleepTimer.warning.collectAsState()
    var choose by remember { mutableStateOf(false) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timer) { while (timer != null) { clock = System.currentTimeMillis(); delay(1_000) } }
    val (no, title) = Core.pretty(e.album, seriesName(e, data))
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(e.cover, seriesName(e, data), (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.3f).dp.coerceIn(140.dp, 280.dp), Modifier.shadow(20.dp, RoundedCornerShape(8.dp)).clickable(onClickLabel = "Serie öffnen", onClick = open))
        Spacer(Modifier.height(18.dp))
        Text(listOfNotNull(seriesName(e, data), no).joinToString(", "), color = Amber, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(title, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
        if (live != null) Scrubber(e, live, playing)
        else if (e.totalTracks > 0 && e.trackNo > 0) {
            val part = if (e.dur > 0) e.pos / e.dur.toFloat() else 0f
            LinearProgressIndicator({ (e.trackNo - 1 + part) / e.totalTracks }, Modifier.fillMaxWidth(), trackColor = Track, drawStopIndicator = {})
            Spacer(Modifier.height(8.dp))
        }
        if (live == null) Text(where(e), Modifier.fillMaxWidth(), color = Soft, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(if (live != null) 6.dp else 14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Läuft die Folge, sitzt der Knopf in der Mitte der Steuerung.
            if (live == null) Button({ Player.resume(e) }, Modifier.weight(1f).height(60.dp)) {
                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Weiterhören", fontSize = 19.sp)
            }
            val high = if (live == null) 60.dp else 48.dp
            val t = timer
            if (warning) Button({ SleepTimer.extend() }, Modifier.height(high)) { Text("+ 10 Min", fontSize = 16.sp) }
            else if (anything || t != null) OutlinedButton({ choose = true }, Modifier.height(high), border = androidx.compose.foundation.BorderStroke(1.dp, Ink.copy(alpha = 0.3f))) {
                Text(when { t == null -> "Timer"; t.episode != null -> "Folgenende"; else -> Core.time((t.at - clock).coerceAtLeast(0)) }, color = if (t == null) Ink else Amber, fontSize = 16.sp)
            }
        }
    }
    if (choose) AlertDialog({ choose = false }, confirmButton = { TextButton({ choose = false }) { Text("Schließen") } },
        dismissButton = { if (timer != null) TextButton({ SleepTimer.cancel(); choose = false }) { Text("Timer aus") } },
        title = { Text("Pause nach") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(listOf(10, 15, 20), listOf(30, 45, 60)).forEach { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        r.forEach { m -> OutlinedButton({ SleepTimer.startMinutes(m); choose = false }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("$m Min") } }
                    }
                }
                if (playing) OutlinedButton({ SleepTimer.startEpisode(e.key); choose = false }, Modifier.fillMaxWidth()) { Text("Am Ende der Folge") }
                if (timer != null && timer?.episode == null) OutlinedButton({ SleepTimer.more(); choose = false }, Modifier.fillMaxWidth()) { Text("10 Minuten länger") }
                if (data.fade) Text("Eine Minute vorher wird es leiser. Dann einmal Pause am Kopfhörer drücken oder schütteln: 10 Minuten mehr, es läuft von selbst weiter.", color = Soft, fontSize = 14.sp)
            }
        })
}

/** Morgens: von der letzten sicheren Stelle weiterhören. */
@Composable
private fun NightCard(h: NightHit, e: Episode) {
    val spot = h.options.first().second
    fun go(s: Spot?) { Night.done(); Player.resume(e, s) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Eingeschlafen?", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            IconButton({ Night.done() }, Modifier.size(32.dp)) { Icon(Icons.Default.Clear, "Ausblenden", tint = Soft) }
        }
        Text("${Core.pretty(e.album).second}: Zuletzt wach warst du um ${SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(h.awakeAt))} Uhr" + (Core.partText(spot.track, spot.no)?.let { ", $it" } ?: "") + " bei ${Core.time(spot.pos)}.", color = Soft)
        Button({ go(spot) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Ab dort hören", fontSize = 17.sp) }
        if (h.options.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            h.options.drop(1).forEach { (label, s) -> OutlinedButton({ go(s) }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text(label, maxLines = 1) } }
        }
        TextButton({ go(null) }, contentPadding = PaddingValues(0.dp)) { Text("Wo es aufgehört hat") }
    }
}

/** Zuletzt gehörte Playlists und Alben, damit man nach dem Hörspiel nicht in Spotify suchen muss. */
@Composable
private fun MusicScreen(data: Data, go: (String) -> Unit) {
    val now by Store.now.collectAsState()
    val top = data.music.firstOrNull()
    val tune = now?.takeIf { Core.match(data.series, it.album, it.artist, it.track) == null }
    // Nach dem Weiterblättern zieht der gemerkte Eintrag erst gut eine Sekunde später nach; die Knöpfe sollen so lange stehen bleiben.
    var seen by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tune, top) { if (tune == null) seen = null else if (tune.track == top?.track) seen = top.key }
    val live = tune?.takeIf { it.track == top?.track || top != null && seen == top.key }
    fun remove(m: Music) { val old = Store.data.value.music; Store.update { d -> d.copy(music = d.music.filter { it.key != m.key }) }; Store.undo.value = "Aus der Liste entfernt" to { Store.update { it.copy(music = old) } } }
    Wash(top?.cover)
    LazyColumn(Modifier.fillMaxSize().testTag("musik"), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Musik", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton({ go("setup") }) { Icon(Icons.Default.Settings, "Einstellungen", tint = Soft) }
            }
        }
        if (top == null) item { Text("Hier erscheint, was du in Spotify an Musik hörst. Unterbrichst du sie für ein Hörspiel, geht es später mit einem Tipp beim selben Lied weiter.", Modifier.padding(horizontal = 20.dp), color = Soft) }
        else item(top.key) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Cover(top.cover, top.name, (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.3f).dp.coerceIn(140.dp, 280.dp), Modifier.shadow(20.dp, RoundedCornerShape(8.dp)))
                Spacer(Modifier.height(16.dp))
                Text(top.kind, color = Amber, fontSize = 15.sp)
                Text(top.name, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${live?.track ?: top.track}, ${live?.artist ?: top.artist}", color = Soft, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))
                val on = live?.playing == true
                val mix: @Composable () -> Unit = {
                    FilledTonalIconToggleButton(top.shuffle, { Player.shuffle(top, it, live != null) }, Modifier.size(if (live != null) 52.dp else 60.dp),
                        colors = IconButtonDefaults.filledTonalIconToggleButtonColors(containerColor = Ink.copy(alpha = 0.1f), contentColor = Soft, checkedContainerColor = Color(0xFF3A3423), checkedContentColor = Amber)) {
                        Icon(painterResource(if (top.shuffle) R.drawable.ui_shuffle_on else R.drawable.ui_shuffle), "Zufallswiedergabe", Modifier.size(28.dp))
                    }
                }
                if (live != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    if (top.known) mix() else Spacer(Modifier.size(52.dp))
                    IconButton({ Player.previous() }, Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ui_previous), "Voriges Lied", Modifier.size(36.dp), tint = Ink) }
                    Box(Modifier.size(72.dp).clip(CircleShape).background(Amber).clickable(onClickLabel = if (on) "Pause" else "Weiterhören") { if (on || live.track != top.track) Player.toggle() else Player.music(top) }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(if (on) R.drawable.ui_pause else R.drawable.car_open), if (on) "Pause" else "Weiterhören", Modifier.size(38.dp), tint = Bg)
                    }
                    IconButton({ Player.next() }, Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ui_next), "Nächstes Lied", Modifier.size(36.dp), tint = Ink) }
                    Spacer(Modifier.size(52.dp))
                } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({ Player.music(top) }, Modifier.weight(1f).height(60.dp)) {
                        Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Weiterhören", fontSize = 19.sp)
                    }
                    if (top.known) mix()
                }
            }
        }
        if (data.music.size > 1) item { Text("Davor gehört", Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        items(data.music.drop(1), { it.key }) { m ->
            Row(Modifier.fillMaxWidth().clickable { Player.music(m) }.padding(start = 20.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(m.cover, m.name, 60.dp)
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${m.track}, ${m.artist}", color = Soft, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ago(m.at), color = Soft, fontSize = 13.sp)
                }
                IconButton({ remove(m) }) { Icon(Icons.Default.Clear, "Aus der Liste entfernen", tint = Soft) }
            }
        }
    }
}

/** Regler für das laufende Kapitel, dazu Sprünge und Kapitelwechsel. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun Scrubber(e: Episode, live: NowPlaying, playing: Boolean) {
    var n by remember { mutableStateOf(live) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var hold by remember { mutableLongStateOf(0L) } // kurz nach dem Loslassen nicht zurückspringen
    LaunchedEffect(live) {
        n = live
        while (true) { ListenerService.instance?.current()?.let { if (it.album == live.album) n = it }; if (drag != null && hold in 1 until System.currentTimeMillis()) { drag = null; hold = 0 }; delay(500) }
    }
    val dur = n.dur.coerceAtLeast(1)
    val shown = drag?.let { (it * dur).toLong() } ?: n.pos
    fun act(f: () -> Unit) { drag = null; hold = 0; f() }
    Column {
        if (n.dur > 0) Slider(drag ?: (n.pos / dur.toFloat()).coerceIn(0f, 1f), { drag = it; hold = 0 },
            Modifier.fillMaxWidth().semantics { contentDescription = "Stelle im Kapitel" },
            onValueChangeFinished = { drag?.let { Player.seekTo((it * dur).toLong()) }; hold = System.currentTimeMillis() + 1_200 },
            thumb = { Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(if (drag != null) 20.dp else 14.dp).background(Amber, CircleShape)) } },
            track = { SliderDefaults.Track(it, Modifier.height(4.dp), colors = SliderDefaults.colors(inactiveTrackColor = Ink.copy(alpha = 0.22f)), drawStopIndicator = null, thumbTrackGapSize = 0.dp) })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(Core.time(shown), color = if (drag != null) Amber else Soft, fontSize = 14.sp)
            Text(Core.partText(e.track, e.trackNo, e.totalTracks) ?: "", Modifier.weight(1f), color = Soft, fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 1)
            Text(Core.time(n.dur), color = Soft, fontSize = 14.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ act { Player.previous() } }, Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ui_previous), "Voriger Teil", Modifier.size(32.dp), tint = Ink) }
            Jump(R.drawable.car_back, "15", "15 Sekunden zurück") { act { Player.seekBy(-15_000) } }
            Box(Modifier.size(72.dp).clip(CircleShape).background(Amber).clickable(onClickLabel = if (playing) "Pause" else "Weiterhören") { if (playing) Player.toggle() else Player.resume(e) }, contentAlignment = Alignment.Center) {
                Icon(painterResource(if (playing) R.drawable.ui_pause else R.drawable.car_open), if (playing) "Pause" else "Weiterhören", Modifier.size(38.dp), tint = Bg)
            }
            Jump(R.drawable.car_forward, "30", "30 Sekunden vor") { act { Player.seekBy(30_000) } }
            IconButton({ act { Player.next() } }, Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ui_next), "Nächster Teil", Modifier.size(32.dp), tint = Ink) }
        }
    }
}

/** Runder Pfeil mit der Sekundenzahl darin. */
@Composable
private fun Jump(icon: Int, sec: String, label: String, act: () -> Unit) = Box(Modifier.size(52.dp).clip(CircleShape).clickable(onClick = act), contentAlignment = Alignment.Center) {
    Icon(painterResource(icon), label, Modifier.size(42.dp), tint = Ink)
    // Feste Größe, damit die Zahl auch bei großer Schrift im Pfeil bleibt.
    Text(sec, Modifier.padding(top = 5.dp), color = Ink, fontWeight = FontWeight.Bold, fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { 11.dp.toSp() })
}

private fun seriesName(e: Episode, data: Data) = data.series.firstOrNull { it.id == e.seriesId }?.name ?: ""
private fun where(e: Episode) = (Core.partText(e.track, e.trackNo, e.totalTracks)?.let { "$it, " } ?: "") + "bei " + Core.time(e.pos)

@Composable
private fun EpisodeTitle(album: String, short: Boolean = false) {
    val (no, title) = Core.pretty(album)
    if (no != null) Text(if (short) no.substringAfterLast(", ") else no, color = Amber, fontSize = 14.sp)
    Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@Composable
private fun EpisodeHead(e: Episode, data: Data, size: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(e.cover, seriesName(e, data), size)
        Column(Modifier.weight(1f)) {
            EpisodeTitle(e.album)
            Text(where(e), color = Soft, fontSize = 14.sp)
        }
    }
}

@Composable
private fun SeriesScreen(s: Series, data: Data, pick: () -> Unit, setup: () -> Unit, back: () -> Unit) {
    val eps = data.episodes.values.filter { it.seriesId == s.id }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    fun hit(e: Episode) = query.isBlank() || e.album.contains(query.trim(), true) || query.trim().toIntOrNull()?.let { it == Core.number(e.album) } == true
    var mark by remember { mutableStateOf<Episode?>(null) }
    val groups = remember(data, s) { Core.groupsOf(data, s) }
    val special = remember(groups) { groups.filterValues { it == null }.keys }
    fun groupOf(e: Episode) = groups[e.album.lowercase()]
    val (extras, fresh) = remember(data, s) { Core.freshOf(data, s).partition { it.album.lowercase() in special } }
    val started = eps.filter { !it.done && !it.fresh }.sortedByDescending { it.at }
    val done = eps.filter { it.done }.sortedByDescending { it.heardAt }
    // Mehrere Reihen unter einem Namen: Hauptserie zuerst, dann nach Größe. Vorgewählt ist, was zuletzt lief.
    val rows = remember(groups) { Core.rowsOf(groups) }
    val group = s.group?.takeIf { it in rows } ?: (started + done).maxByOrNull { it.at }?.let { groupOf(it) } ?: rows.firstOrNull()
    val row = if (rows.size > 1) fresh.filter { groupOf(it) == group } else fresh
    val heard = done.count { it.album.lowercase() !in special }
    val total = fresh.size + heard + started.count { it.album.lowercase() !in special }
    val tabs = listOfNotNull("Offen" to started.size, "Neu" to fresh.size, ("Specials" to extras.size).takeIf { special.isNotEmpty() }, "Gehört" to done.size)
    val current = tabs.getOrNull(tab)?.first ?: "Offen"
    var error by remember { mutableStateOf<String?>(null) }
    val status by Player.status.collectAsState()
    fun load(refresh: Boolean) { loading = true; error = null; Player.loadCatalog(s.id, refresh) { loading = false; error = it } }
    LaunchedEffect(s.id, s.artistId) { if ((s.catalog.isEmpty() || s.resume != null) && Spotify.connected) load(false) }
    val face = started.firstNotNullOfOrNull { it.cover } ?: (row + fresh).firstNotNullOfOrNull { it.cover } ?: done.firstNotNullOfOrNull { it.cover }
    Wash(face)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Ink) }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Mehr", tint = Soft) }
                DropdownMenu(menu, { menu = false }) {
                    @Composable fun entry(text: String, on: Boolean = true, note: String? = null, act: () -> Unit) = DropdownMenuItem({ Column { Text(text); if (!on && note != null) Text(note, fontSize = 13.sp) } }, { menu = false; act() }, enabled = on)
                    val until = Spotify.blockedUntil("list")
                    val free = Spotify.connected && until == null && !loading
                    val why = if (!Spotify.connected) "Erst Spotify verbinden" else if (until != null) "Spotify-Pause bis ${Spotify.clock(until)}" else "Lädt gerade"
                    entry("Einzelne Folge hinzufügen") { help = true }
                    entry(if (s.artistId == null) "Ganze Serie laden" else "Folgenliste aktualisieren", free, why) { load(s.resume == null) }
                    entry("Andere Reihe wählen", free, why, pick)
                    entry("Neuen Durchlauf starten", done.isNotEmpty()) { ask = "reset" }
                    HorizontalDivider()
                    entry("Serie löschen") { ask = "delete" }
                }
            }
        }
        Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(face, s.name, 104.dp, Modifier.shadow(12.dp, RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.name, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (total > 0) Text(if (s.resume != null) "$heard gehört, Liste noch unvollständig" else "$heard von $total gehört", color = Soft)
            if (total > 0) LinearProgressIndicator({ heard / total.toFloat() }, Modifier.fillMaxWidth(), trackColor = Ink.copy(alpha = 0.2f), drawStopIndicator = {})
            }
        }
        if (loading) Text(status ?: "Lädt die Folgenliste…", Modifier.padding(horizontal = 20.dp), color = Amber)
        error?.let { Column(Modifier.padding(horizontal = 20.dp)) { Text(it, color = Ink); if (Spotify.blockedUntil("list") == null) TextButton(pick, contentPadding = PaddingValues(0.dp)) { Text("Reihe bei Spotify wählen") } } }
        PrimaryScrollableTabRow(tab.coerceAtMost(tabs.lastIndex), containerColor = Color.Transparent, edgePadding = 4.dp, minTabWidth = 56.dp) {
            tabs.forEachIndexed { i, (n, count) -> Tab(tab == i, { tab = i }, selectedContentColor = Amber, unselectedContentColor = Soft, text = { Text("$n $count", maxLines = 1, softWrap = false, fontSize = 13.sp, letterSpacing = 0.sp) }) }
        }
        val long = when (current) { "Neu" -> fresh.size; "Specials" -> extras.size; "Gehört" -> done.size; else -> 0 } > 12
        if (long) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), singleLine = true,
            placeholder = { Text("Nummer oder Titel suchen", color = Soft) }, leadingIcon = { Icon(Icons.Default.Search, null, tint = Soft) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Clear, "Suche leeren", tint = Soft) } })
        // Die Suche schaut in alle Reihen, die Auswahl oben zeigt nur eine.
        fun shown(l: List<Episode>) = if (long && query.isNotBlank()) l.filter { hit(it) } else if (l === fresh) row else l
        val chips = current == "Neu" && rows.size > 1 && query.isBlank()
        if (chips) LazyRow(Modifier.fillMaxWidth().padding(top = 10.dp).testTag("reihen"), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, { it }) { g ->
                FilterChip(g == group, { Store.update { d -> d.copy(series = d.series.map { if (it.id == s.id) it.copy(group = g) else it }) } }, { Text("$g ${fresh.count { groupOf(it) == g }}") },
                    colors = FilterChipDefaults.filterChipColors(labelColor = Ink, selectedContainerColor = Amber, selectedLabelColor = Bg))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (long && query.isNotBlank() && shown(if (current == "Neu") fresh else if (current == "Specials") extras else done).isEmpty()) item { Text("Hier gibt es dazu keine Folge.", color = Soft) }
            when (current) {
                "Offen" -> {
                    if (started.isEmpty()) item { Text("Hier landet jede Folge, die du anfängst, egal ob in dieser App oder direkt in Spotify.", color = Soft) }
                    items(started, { it.key }) { EpisodeRow(it, data) }
                    (row.firstOrNull() ?: fresh.firstOrNull())?.let { n -> item { Text("Als Nächstes", fontSize = 18.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.height(10.dp)); FreshRow(n, s) { mark = n } } }
                }
                "Specials" -> {
                    if (extras.isEmpty()) item { Text("Alle Specials sind angefangen oder gehört.", color = Soft) }
                    items(shown(extras), { it.key }) { FreshRow(it, s) { mark = it } }
                }
                "Neu" -> {
                    if (!Spotify.connected) item { Column { Text("Verbinde dein Spotify-Konto, dann erscheinen hier alle Folgen.", color = Soft); TextButton(setup, contentPadding = PaddingValues(0.dp)) { Text("Jetzt verbinden") } } }
                    else if (s.artistId == null && s.catalog.isNotEmpty() && Spotify.blockedUntil("list") == null) item { Button({ load(true) }, Modifier.fillMaxWidth(), enabled = !loading) { Text("Ganze Serie laden") } }
                    if (chips) item {
                        val all = groups.count { it.value == group }; val h = done.count { groupOf(it) == group }
                        Text(if (row.isEmpty()) "Alle Folgen dieser Reihe sind angefangen oder gehört." else "$h von $all gehört", color = Soft)
                    }
                    items(shown(fresh), { it.key }) { FreshRow(it, s, chips) { mark = it } }
                }
                else -> {
                    if (done.isEmpty()) item { Text("Noch keine Folge zu Ende gehört.", color = Soft) }
                    else item { OutlinedButton({ ask = "reset" }, Modifier.fillMaxWidth()) { Text("Neuen Durchlauf starten") } }
                    items(shown(done), { it.key }) { DoneRow(it, s) }
                }
            }
        }
    }
    if (help) ShareHelp { help = false }
    mark?.let { m ->
        fun go(l: List<Episode>) { Store.undoable(if (l.size == 1) "Als gehört abgehakt" else "${l.size} Folgen abgehakt") { Core.markHeard(it, l, System.currentTimeMillis()) }; mark = null }
        AlertDialog({ mark = null }, title = { Text("Als gehört markieren") }, text = { Text(m.album) },
            confirmButton = { TextButton({ go(listOf(m)) }) { Text("Nur diese") } },
            dismissButton = { TextButton({ val from = if (m.album.lowercase() in special) extras else fresh.filter { groupOf(it) == groupOf(m) }; go(from.take(from.indexOfFirst { it.key == m.key } + 1)) }) { Text("Diese und alle davor") } })
    }
    if (ask != null) {
        val reset = ask == "reset"
        AlertDialog({ ask = null }, title = { Text(if (reset) "Neuen Durchlauf starten?" else "${s.name} löschen?") },
            text = { Text(if (reset) "Alle ${done.size} gehörten Folgen stehen danach wieder unter „Neu“. Angefangene Folgen behalten ihre Stelle." else "Alle gemerkten Stellen dieser Serie gehen verloren.") },
            confirmButton = { TextButton({
                ask = null
                if (reset) { Store.undoable("Neuer Durchlauf gestartet") { Core.resetSeries(it, s.id) }; tab = 1 }
                else { back(); Store.update { d -> d.copy(series = d.series.filter { it.id != s.id }, episodes = d.episodes.filterValues { it.seriesId != s.id }) } }
            }) { Text(if (reset) "Neu starten" else "Löschen") } },
            dismissButton = { TextButton({ ask = null }) { Text("Abbrechen") } })
    }
}

@Composable
private fun FreshRow(e: Episode, s: Series, short: Boolean = false, mark: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(e.cover, s.name, 60.dp)
        Column(Modifier.weight(1f)) {
            EpisodeTitle(e.album, short)
            if (e.plays > 0) Text("${e.plays}× gehört", color = Soft, fontSize = 14.sp)
            TextButton(mark, contentPadding = PaddingValues(end = 8.dp)) { Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = Soft); Spacer(Modifier.width(6.dp)); Text("Abhaken", color = Soft) }
        }
        FilledTonalIconButton({ Player.startFresh(e) }, Modifier.size(48.dp)) { Icon(Icons.Default.PlayArrow, "Von vorn starten", Modifier.size(28.dp)) }
    }
}

@Composable
private fun DoneRow(e: Episode, s: Series) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(e.cover, s.name, 60.dp)
        Column(Modifier.weight(1f)) {
            EpisodeTitle(e.album)
            Text("✓ ${e.plays}× gehört, " + ago(e.heardAt), color = Soft, fontSize = 14.sp)
        }
        TextButton({ reset(e) }) { Text("Nochmal") }
    }
}

private fun reset(e: Episode) = Store.undoable("Zurückgesetzt, steht wieder unter „Neu“") { d -> d.copy(episodes = d.episodes + (e.key to Core.reset(d.episodes[e.key] ?: e))) }

@Composable
private fun EpisodeRow(e: Episode, data: Data) {
    var spots by remember { mutableStateOf(false) }
    Panel {
        EpisodeHead(e, data, 84.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Button({ Player.resume(e) }, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Weiterhören") }
            TextButton({ Store.undoable("Als gehört abgehakt") { Core.markHeard(it, listOf(e), System.currentTimeMillis()) } }) { Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = Soft); Spacer(Modifier.width(6.dp)); Text("Abhaken", color = Soft, maxLines = 1) }
            Spacer(Modifier.weight(1f))
            Box {
                var more by remember { mutableStateOf(false) }
                IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "Mehr zu dieser Folge", tint = Soft) }
                DropdownMenu(more, { more = false }) {
                    if (e.history.isNotEmpty()) DropdownMenuItem({ Text("Versprungen? Frühere Stelle wählen") }, { more = false; spots = true })
                    DropdownMenuItem({ Text("Auf Anfang zurücksetzen") }, { more = false; reset(e) })
                }
            }
        }
    }
    if (spots) AlertDialog({ spots = false }, title = { Text("Frühere Stellen") }, confirmButton = { TextButton({ spots = false }) { Text("Schließen") } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Tipp auf eine Stelle, dann geht es dort weiter.", color = Soft)
            Spacer(Modifier.height(8.dp))
            e.history.forEach { h ->
                Column(Modifier.fillMaxWidth().clickable { spots = false; Player.resume(e, h) }.padding(vertical = 10.dp)) {
                    Text((Core.partText(h.track, h.no) ?: h.track) + " bei " + Core.time(h.pos), color = Ink, fontSize = 17.sp)
                    Text(listOfNotNull(h.why, ago(h.at)).joinToString(", "), color = Soft, fontSize = 14.sp)
                }
            }
        }
    })
}

/** Name eintippen, Treffer von Spotify sehen, eine oder mehrere Reihen auswählen. */
@Composable
private fun PickSeries(edit: Series?, prefill: String, back: () -> Unit, done: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(prefill) }
    var hits by remember { mutableStateOf<List<Candidate>?>(null) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    if (help) ShareHelp { help = false }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun search() {
        if (busy || name.trim().length < 3) return
        if (Core.parseLink(name) != null) { incoming.value = name; return }
        keys?.hide(); busy = true; error = null; chosen = emptySet()
        scope.launch {
            try { hits = Player.search(name.trim()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Die Suche hat nicht geklappt." } finally { busy = false }
        }
    }
    // Mit vorgegebenem Namen gleich suchen, das spart einen Tipp.
    LaunchedEffect(Unit) { if (edit == null && prefill.isNotBlank()) search() }
    fun save() {
        val picks = hits.orEmpty().filter { it.id in chosen }
        val n = name.trim(); val id = edit?.id ?: ("s" + System.currentTimeMillis())
        val words = ((edit?.keywords ?: listOf(n.lowercase()) + DEFAULT_SERIES.firstOrNull { it.name.equals(n, true) }?.keywords.orEmpty()) + picks.map { it.name.lowercase() }).distinct()
        val ids = picks.joinToString(",") { it.id }.ifEmpty { null }
        val s = Series(id, edit?.name ?: n, words, ids)
        Store.update { d -> d.copy(series = if (edit == null) d.series + s else d.series.map { if (it.id == id) s else it }) }
        done(id)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Ink) }
            Text(if (edit == null) "Serie hinzufügen" else "Reihe wählen", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Name") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { search() }))
            Button({ search() }, enabled = !busy && name.trim().length >= 3) { Text(if (busy) "Sucht…" else "Suchen") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(error ?: when { hits == null -> "Tippe den Namen ein und suche. "
                    hits!!.isEmpty() -> "Nichts gefunden. Versuche es kürzer, zum Beispiel nur „van Dusen“."
                    else -> "Welche Reihe meinst du? Du kannst mehrere wählen." }, color = Soft)
                Spacer(Modifier.height(8.dp))
                if (edit == null && hits.isNullOrEmpty()) { TextButton({ help = true }, contentPadding = PaddingValues(0.dp)) { Text("Lieber eine Folge aus Spotify teilen") } }
            }
            items(hits.orEmpty(), { it.id }) { c ->
                val on = c.id in chosen
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) Color(0xFF3A3423) else Color.Transparent)
                    .clickable { chosen = if (on) chosen - c.id else chosen + c.id }.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(c.image, c.name, 60.dp)
                    Column(Modifier.weight(1f)) {
                        Text(c.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        c.example?.let { Text("z. B. $it", color = Soft, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    Checkbox(on, null)
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Button({ save() }, Modifier.fillMaxWidth().height(52.dp), enabled = chosen.isNotEmpty()) { Text(if (edit == null) "Hinzufügen" else "Übernehmen") }
            if (edit == null) TextButton({ save() }, Modifier.fillMaxWidth(), enabled = chosen.isEmpty() && name.trim().length >= 3) { Text("Ohne Folgenliste hinzufügen") }
        }
    }
}

@Composable
private fun ShareHelp(close: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(close, title = { Text("Einzelne Folge hinzufügen") },
        text = { Text("1. Öffne in Spotify die ganze Folge, also das Album.\n2. Tippe auf Teilen, dann auf Mehr.\n3. Wähle Resumo.") },
        confirmButton = { TextButton({ close(); ctx.packageManager.getLaunchIntentForPackage(SPOTIFY)?.let { ctx.startActivity(it) } ?: run { Store.message.value = "Spotify ist nicht installiert." } }) { Text("Spotify öffnen") } },
        dismissButton = { TextButton(close) { Text("Schließen") } })
}

/** Geteilte Folge einer Serie zuordnen und wählen, ob gleich die ganze Reihe geladen wird. */
@Composable
private fun ShareScreen(link: String, data: Data, back: () -> Unit, done: (String) -> Unit) {
    var hit by remember(link) { mutableStateOf<Shared?>(null) }
    var error by remember(link) { mutableStateOf<String?>(null) }
    var target by remember(link) { mutableStateOf<String?>(null) }
    var name by remember(link) { mutableStateOf("") }
    fun drop() = Store.update { it.copy(pending = it.pending - link) }
    LaunchedEffect(link) {
        try {
            val x = Player.lookup(link); hit = x
            target = Core.match(Store.data.value.series, x.item.name, x.artist, "")?.id
            name = x.artist
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: ApiError) {
            if (e.code == 429) { Store.update { it.copy(pending = (it.pending + link).distinct()) }; error = "${e.message} Den Link habe ich auf der Startseite vorgemerkt." }
            else { error = e.message; if (e.code == 0) drop() }
        } catch (e: Exception) { error = "Die Folge ließ sich nicht laden. Besteht eine Internetverbindung?" }
    }
    fun save(whole: Boolean) {
        val x = hit ?: return
        val id = target ?: ("s" + System.currentTimeMillis())
        Store.update { Core.addShared(it, id, name.trim(), x, whole).let { d -> d.copy(pending = d.pending - link) } }
        done(id)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Ink) }
            Text("Folge hinzufügen", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val x = hit
            if (x == null) Text(error ?: "Sucht die Folge…", color = if (error == null) Soft else Ink)
            else {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(x.item.cover, x.artist, 96.dp)
                    Column(Modifier.weight(1f)) { EpisodeTitle(x.item.name); if (x.artist.isNotEmpty()) Text(x.artist, color = Soft, fontSize = 14.sp) }
                }
                if (x.artistId == null) Text(Spotify.blockedUntil("list")?.let { "Die ganze Serie kannst du ab ${Spotify.clock(it)} in der Serie unter „Neu“ laden." } ?: "Die ganze Serie kannst du später in der Serie unter „Neu“ laden.", color = Soft)
                Text("Zu welcher Serie gehört sie?", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                (data.series.map { it.id to it.name } + (null to "Neue Serie")).forEach { (id, label) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { target = id }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(target == id, null); Spacer(Modifier.width(12.dp)); Text(label)
                    }
                }
                if (target == null) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name der Serie") }, singleLine = true)
            }
        }
        if (hit != null) Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val ok = target != null || name.trim().length >= 3
            if (hit?.artistId != null) {
                Button({ save(true) }, Modifier.fillMaxWidth().height(52.dp), enabled = ok) { Text("Ganze Serie laden") }
                OutlinedButton({ save(false) }, Modifier.fillMaxWidth().height(52.dp), enabled = ok) { Text("Nur diese Folge") }
            } else Button({ save(false) }, Modifier.fillMaxWidth().height(52.dp), enabled = ok) { Text("Folge hinzufügen") }
        }
    }
}

/** Anleitung und Eingabe für die eigene Client-ID, auf der Startseite und in den Einstellungen gleich. */
@Composable
private fun ConnectSpotify(access: Boolean) {
    val ctx = LocalContext.current
    var client by rememberSaveable { mutableStateOf(Spotify.clientId) }
    Text("Damit startet eine Folge direkt an deiner Stelle. Dafür legst du bei Spotify einmal eine eigene Client-ID an, das kostet nichts:", color = Soft)
    Text("a) Dashboard öffnen, anmelden und „Create app“ tippen. Name und Beschreibung sind egal.\nb) Diese Adresse bei Redirect URIs eintragen:", color = Soft)
    SelectionContainer { Text(Spotify.REDIRECT, color = Amber) }
    Text("c) „Web API“ ankreuzen und speichern.\nd) Die Client ID kopieren und hier einfügen.", color = Soft)
    OutlinedButton({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard"))) }.onFailure { Store.message.value = "Dafür fehlt ein Browser." } }) { Text("Dashboard öffnen") }
    OutlinedTextField(client, { client = it.trim() }, label = { Text("Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button({ Spotify.startLogin(client) }, enabled = access && client.matches(Regex("[0-9a-fA-F]{32}"))) { Text("Verbinden") }
}

/** Was zum Loslegen noch fehlt. Austauschbar für Tests. */
object Steps {
    var access: (android.content.Context) -> Boolean = { hasAccess(it) }
    var battery: (android.content.Context) -> Boolean = { it.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(it.packageName) }
    var login: () -> Boolean = { Spotify.connected }
    private val prefs get() = Store.app.getSharedPreferences("start", android.content.Context.MODE_PRIVATE)
    fun later(step: Int) = prefs.edit().putBoolean("spaeter$step", true).apply()

    /** 1 Mitlesen, 2 Akku, 3 Spotify, 4 Serie, 5 erste Folge, 0 fertig. */
    fun next(c: android.content.Context, d: Data): Int = when {
        !access(c) -> 1
        !battery(c) && !prefs.getBoolean("spaeter2", false) -> 2
        !login() && !prefs.getBoolean("spaeter3", false) -> 3
        d.series.isEmpty() -> 4
        d.episodes.values.all { it.fresh } -> 5
        else -> 0
    }
}

/** Immer nur der nächste Schritt. Ist er erledigt, rückt der folgende von selbst nach. */
@Composable
private fun StepCard(step: Int, later: () -> Unit, go: (String) -> Unit) {
    val ctx = LocalContext.current
    fun open(i: Intent) { runCatching { ctx.startActivity(i) }.onFailure { Store.message.value = "Diese Einstellung ließ sich nicht öffnen." } }
    fun appInfo() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
    Panel {
        if (step < 5) Text("Schritt $step von 4", color = Amber, fontSize = 14.sp)
        Text(when (step) { 1 -> "Mitlesen erlauben"; 2 -> "Akku freigeben"; 3 -> "Mit Spotify verbinden"; 4 -> "Welche Serie hörst du?"; else -> "Such dir eine Folge aus" }, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        when (step) {
            1 -> {
                Text("Resumo muss sehen, was in Spotify läuft, sonst kann es sich keine Stelle merken. Android nennt das Benachrichtigungszugriff. Schalte dort Resumo ein und komm zurück.", color = Soft)
                Button({ open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Erlauben") }
                Text("Schalter grau? Tippe ihn einmal an, öffne dann die App-Info und wähle oben rechts unter ⋮ „Eingeschränkte Einstellungen zulassen“.", color = Soft, fontSize = 14.sp, lineHeight = 19.sp)
                TextButton({ appInfo() }, contentPadding = PaddingValues(0.dp)) { Text("App-Info öffnen") }
            }
            2 -> {
                Text("Tippe in der App-Info auf Akku und wähle „Nicht eingeschränkt“. Sonst beendet Android die App irgendwann, und die Stelle fehlt.", color = Soft)
                Button({ appInfo() }, Modifier.fillMaxWidth().height(52.dp)) { Text("App-Info öffnen") }
                TextButton(later) { Text("Später", color = Soft) }
            }
            3 -> { ConnectSpotify(true); TextButton(later) { Text("Später", color = Soft) } }
            4 -> {
                Text("Tippe auf eine Serie oder such nach einer anderen. Danach siehst du alle Folgen.", color = Soft)
                DEFAULT_SERIES.forEach { s -> OutlinedButton({ go("add:" + s.name) }, Modifier.fillMaxWidth().height(48.dp)) { Text(s.name) } }
                Button({ go("add:") }, Modifier.fillMaxWidth().height(52.dp)) { Text("Andere Serie suchen") }
            }
            else -> Text("Tippe unten auf eine Serie und starte eine Folge. Ab dann merkt sich Resumo deine Stelle von selbst.", color = Soft)
        }
    }
}

@Composable
private fun Setup(data: Data, back: () -> Unit) {
    val ctx = LocalContext.current
    var notes by remember { mutableStateOf(NewEpisodes.allowed(ctx)) }
    var access by remember { mutableStateOf(false) }; var battery by remember { mutableStateOf(false) }
    val login by Spotify.login.collectAsState()
    LifecycleResumeEffect(Unit) {
        notes = NewEpisodes.allowed(ctx); access = hasAccess(ctx); battery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName); Spotify.refreshState()
        onPauseOrDispose { }
    }
    fun open(i: Intent) { runCatching { ctx.startActivity(i) }.onFailure { Store.message.value = "Diese Einstellung ließ sich nicht öffnen." } }
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Einstellungen", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); TextButton(back) { Text("Fertig") }
        }
        val ready = access && battery && login
        var show by rememberSaveable { mutableStateOf(false) }
        if (ready) Options(data, ctx, notes) { notes = it }
        if (ready) OutlinedButton({ show = !show }, Modifier.fillMaxWidth()) { Text(if (show) "Verbindung ausblenden" else "Alles verbunden ✓  Verbindung ansehen") }
        if (!ready || show) {
        Panel {
            Text("1. Mitlesen erlauben" + if (access) " ✓" else "", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Android nennt das Benachrichtigungszugriff. Ich lese nur, was Spotify spielt. Ist der Schalter grau: App-Info öffnen, oben rechts ⋮, „Eingeschränkte Einstellungen zulassen“.", color = Soft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text(if (access) "Ansehen" else "Erlauben") }
                TextButton({ open(appInfo) }) { Text("App-Info") }
            }
        }
        Panel {
            Text("2. Akku" + if (battery) " ✓" else "", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("In der App-Info unter Akku „Nicht eingeschränkt“ wählen. Sonst beendet Android das Merken eventuell nachts.", color = Soft)
            OutlinedButton({ open(appInfo) }) { Text("App-Info öffnen") }
        }
        Panel {
            Text("3. Spotify verbinden" + if (login) " ✓" else "", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (login) {
                Text("Verbunden. Spotify verlangt alle 6 Monate eine neue Anmeldung.", color = Soft)
                OutlinedButton({ Spotify.logout() }) { Text("Trennen") }
            } else {
                ConnectSpotify(access)
                if (!access) Text("Zuerst Schritt 1 erledigen.", color = Soft)
            }
        }
        }
        if (!ready) Options(data, ctx, notes) { notes = it }
    }
}

private fun ago(at: Long): String {
    val min = (System.currentTimeMillis() - at) / 60_000
    return when { min < 2 -> "gerade eben"; min < 60 -> "vor $min Minuten"; min < 120 -> "vor 1 Stunde"; min < 720 -> "vor ${min / 60} Stunden"
        else -> SimpleDateFormat("d. MMM, HH:mm", Locale.GERMANY).format(Date(at)) }
}

@Composable
private fun Toggle(title: String, text: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { change(!on) }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title); Text(text, color = Soft, fontSize = 14.sp, lineHeight = 19.sp) }
    Switch(on, change)
}

@Composable
private fun Options(data: Data, ctx: android.content.Context, notes: Boolean, setNotes: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Panel {
            val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
                setNotes(ok)
                if (!ok) ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Neue Folgen melden", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Switch(data.notifyNew && notes, { on ->
                    Store.update { it.copy(notifyNew = on) }; NewEpisodes.schedule(ctx)
                    if (on && !NewEpisodes.allowed(ctx)) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }, Modifier.testTag("notify"))
            }
            Text("Ich sehe einmal am Tag bei allen vollständig geladenen Serien nach.", color = Soft)
        }
        Panel {
            Text("Sperrbildschirm", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            val askLock = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
                setNotes(ok)
                if (!ok) ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
            Toggle("Folge und Timer anzeigen", "Mit Restzeit und Knöpfen für Pause und 10 Minuten mehr.", data.lockScreen && notes) { on ->
                Store.update { it.copy(lockScreen = on) }
                if (on && !NewEpisodes.allowed(ctx)) askLock.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        Panel {
            Text("Am Ende einer Folge", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Toggle("Nächste Folge starten", "Danach läuft von selbst die nächste ungehörte Folge der Reihe. Beim Timer „Ende der Folge“ ist trotzdem Schluss.", data.autoNext) { on -> Store.update { it.copy(autoNext = on) } }
        }
        Panel {
            Text("Android Auto", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Einmal einrichten, weil die App nicht aus dem Play Store kommt:\n\n1. Handy-Einstellungen öffnen und nach „Android Auto“ suchen.\n2. Ganz unten zehnmal auf die Version tippen und bestätigen.\n3. Oben rechts auf ⋮, dann Entwicklereinstellungen.\n4. „Unbekannte Quellen“ einschalten.\n5. Handy neu mit dem Auto verbinden. Fehlt die App, schau in Android Auto unter „Launcher anpassen“.", color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
        }
        Panel {
            Text("Einschlafen", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Toggle("Timer verlängern", "In der letzten Minute wird es leiser. Dann einmal Pause am Kopfhörer drücken oder schütteln: 10 Minuten mehr, es läuft von selbst weiter.", data.fade) { on -> Store.update { it.copy(fade = on) } }
            Toggle("Ton beim Verlängern", "Zwei leise Töne bestätigen die 10 Minuten.", data.chime) { on -> Store.update { it.copy(chime = on) }; if (on) SleepTimer.chime() }
            Toggle("Morgens nachfragen", "Zeigt die Stelle, an der du zuletzt sicher wach warst.", data.sleepAsk) { on -> Store.update { it.copy(sleepAsk = on) } }
        }
        Panel {
            Text("Beim Weiterhören zurückspringen", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 10, 30, 60).forEach { s -> FilterChip(data.rewindSec == s, { Store.update { it.copy(rewindSec = s) } }, { Text(if (s == 0) "Aus" else "$s s") }) }
            }
        }
        BackupPanel()
    }
}

@Composable
private fun BackupPanel() {
    var found by remember { mutableStateOf<Backup.Found?>(null) }
    fun work(fail: String, f: suspend () -> Unit) { Store.scope.launch { try { f() } catch (e: BackupError) { Store.message.value = e.message } catch (e: Exception) { Store.message.value = fail } } }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) work("Sichern hat nicht geklappt.") { Backup.save(u); Store.message.value = "Sicherung gespeichert." }
    }
    val load = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) work("Die Datei ließ sich nicht lesen.") { found = Backup.load(u) }
    }
    fun start(f: () -> Unit) { runCatching(f).onFailure { Store.message.value = "Auf diesem Gerät fehlt eine Dateiauswahl." } }
    Panel {
        Text("Sichern und Wiederherstellen", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Speichert Serien, Hörstände, Musik und Einstellungen in einer Datei. Die Spotify-Anmeldung ist nicht dabei.", color = Soft, fontSize = 14.sp, lineHeight = 19.sp)
        Button({ start { save.launch("Resumo-Sicherung-${java.time.LocalDate.now()}.json") } }, Modifier.fillMaxWidth().height(48.dp)) { Text("Jetzt sichern") }
        OutlinedButton({ start { load.launch(arrayOf("*/*")) } }, Modifier.fillMaxWidth().height(48.dp)) { Text("Wiederherstellen") }
    }
    found?.let { f -> RestoreDialog(f, { found = null }) { found = null; Backup.restore(f) } }
}

@Composable
internal fun RestoreDialog(f: Backup.Found, close: () -> Unit, ok: () -> Unit) {
    val e = f.data.episodes.values; val open = e.count { !it.done && !it.fresh }; val done = e.count { it.done }
    val day = if (f.at > 0) "vom " + java.time.Instant.ofEpochMilli(f.at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm")) + " Uhr" else "ohne Datum"
    AlertDialog(close, title = { Text("Sicherung wiederherstellen?") },
        text = { Text("Sicherung $day\n${f.data.series.size} Serien, $open angefangene und $done gehörte Folgen.\n\nSie ersetzt alles, was gerade in der App steht.") },
        confirmButton = { TextButton(ok) { Text("Wiederherstellen") } }, dismissButton = { TextButton(close) { Text("Abbrechen") } })
}
