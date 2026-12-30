package de.hoerspielmerker

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.Executors

class App : Application() {
    override fun onCreate() { super.onCreate(); Store.init(this); Night.init(this); SleepTimer.init(this); NewEpisodes.schedule(this); LockScreen.init(this) }
}

object Store {
    val data = MutableStateFlow(Data())
    val now = MutableStateFlow<NowPlaying?>(null)
    val message = MutableStateFlow<String?>(null)
    /** Hinweis mit „Rückgängig“. */
    val undo = MutableStateFlow<Pair<String, () -> Unit>?>(null)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile var guard: Guard? = null
    lateinit var app: Context
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var file: AtomicFile

    fun init(c: Context) {
        app = c.applicationContext
        val f = File(app.filesDir, "data.json")
        file = AtomicFile(f)
        // Neu installiert: noch keine Serie. Welche es sein soll, fragt die Startseite.
        data.value = Data(series = emptyList())
        if (!f.exists()) return
        try { data.value = Core.fromJson(String(file.readFully())) }
        catch (e: Exception) {
            f.copyTo(File(app.filesDir, "data-defekt-${System.currentTimeMillis()}.json"), true)
            message.value = "Gespeicherte Daten waren nicht lesbar. Eine Kopie wurde aufgehoben."
        }
    }

    @Synchronized fun update(change: (Data) -> Data) {
        val old = data.value
        val new = change(old)
        if (new == old) return
        data.value = new
        io.execute {
            val out = file.startWrite()
            try { out.write(Core.toJson(new).toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out) }
        }
    }

    /** Ändert Folgen so, dass genau diese Folgen wiederherstellbar sind. */
    fun undoable(text: String, change: (Data) -> Data) {
        val before = data.value.episodes
        update(change)
        val after = data.value.episodes
        val keys = (before.keys + after.keys).filter { before[it] != after[it] }
        if (keys.isEmpty()) return
        undo.value = text to { update { d -> d.copy(episodes = d.episodes - keys.toSet() + before.filterKeys { it in keys }) } }
    }

    fun updateEpisode(key: String, change: (Episode) -> Episode) = update { d ->
        val e = d.episodes[key] ?: return@update d
        d.copy(episodes = d.episodes + (key to change(e)))
    }
}
