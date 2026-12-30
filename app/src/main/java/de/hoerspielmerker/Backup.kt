package de.hoerspielmerker

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class BackupError(m: String) : Exception(m)

/** Alle Serien, Hörstände, Musik und Einstellungen als Datei. Die Spotify-Anmeldung gehört ausdrücklich nicht dazu. */
object Backup {
    private const val MAX = 30_000_000
    data class Found(val data: Data, val at: Long)

    private fun strip(d: Data, cover: (String, String?) -> String?) = d.copy(
        series = d.series.map { s -> s.copy(catalog = s.catalog.map { it.copy(cover = cover("", it.cover)) }) },
        episodes = d.episodes.mapValues { (k, e) -> e.copy(cover = cover(k, e.cover)) },
        music = d.music.map { it.copy(cover = cover(it.key, it.cover)) })

    private fun web(c: String?) = c?.takeIf { it.startsWith("https://") }

    /** Auf diesem Gerät gespeicherte Cover wären anderswo nur tote Pfade. */
    fun write(d: Data, now: Long): String = JSONObject(Core.toJson(strip(d) { _, c -> web(c) })).put("app", "Resumo").put("savedAt", now).toString()

    fun read(text: String): Found {
        val o = runCatching { JSONObject(text) }.getOrNull()
        if (o?.optString("app") != "Resumo") throw BackupError("Das ist keine Sicherung von Resumo.")
        if (o.optInt("version") > 1) throw BackupError("Die Sicherung stammt aus einer neueren Version. Aktualisiere zuerst die App.")
        // Fremde Dateien dürfen nie auf Dateien dieses Geräts zeigen.
        val d = runCatching { strip(Core.fromJson(text)) { _, c -> web(c) } }.getOrNull() ?: throw BackupError("Die Sicherung ist beschädigt.")
        return Found(d, o.optLong("savedAt"))
    }

    /** Ersetzt alles, lässt sich aber gleich danach zurücknehmen. Eigene Cover auf dem Gerät bleiben. */
    fun restore(f: Found) {
        val old = Store.data.value
        val mine = old.episodes.mapValues { it.value.cover } + old.music.associate { it.key to it.cover }
        Store.guard = null; MusicLog.reset()
        Store.update { strip(f.data) { k, c -> c ?: mine[k] } }
        Store.undo.value = "Sicherung wiederhergestellt" to { Store.update { old } }
    }

    suspend fun save(uri: Uri) = withContext(Dispatchers.IO) {
        val bytes = write(Store.data.value, System.currentTimeMillis()).toByteArray()
        (Store.app.contentResolver.openOutputStream(uri, "wt") ?: throw BackupError("Die Datei ließ sich nicht anlegen.")).use { it.write(bytes) }
    }

    suspend fun load(uri: Uri): Found = withContext(Dispatchers.IO) {
        val bytes = (Store.app.contentResolver.openInputStream(uri) ?: throw BackupError("Die Datei ließ sich nicht öffnen.")).use { i ->
            val out = java.io.ByteArrayOutputStream(); val b = ByteArray(65_536)
            while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); if (out.size() > MAX) throw BackupError("Das ist keine Sicherung von Resumo.") }
            out.toByteArray()
        }
        read(String(bytes))
    }
}
