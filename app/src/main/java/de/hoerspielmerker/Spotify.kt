package de.hoerspielmerker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

class ApiError(val code: Int, msg: String, val waitSec: Long = 0) : Exception(msg)

/** Spotify Web API mit PKCE. Die Anmeldung kommt über eine lokale Adresse auf dem Handy zurück. */
object Spotify {
    const val REDIRECT = "http://127.0.0.1:8898/callback"
    private const val SCOPES = "user-read-playback-state user-modify-playback-state user-read-currently-playing"
    private val prefs get() = Store.app.getSharedPreferences("spotify", Context.MODE_PRIVATE)
    val login = MutableStateFlow(false)
    private val mutex = Mutex()
    private var server: ServerSocket? = null
    private var job: Job? = null

    val connected get() = prefs.getString("refresh", null) != null
    val clientId get() = prefs.getString("client", "") ?: ""
    fun refreshState() { login.value = connected }
    fun logout() { prefs.edit().remove("refresh").remove("access").remove("expires").apply(); refreshState() }

    private fun random(n: Int) = Base64.encodeToString(ByteArray(n).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun form(vararg p: Pair<String, String>) = p.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }

    fun startLogin(client: String) {
        prefs.edit().putString("client", client).apply()
        val verifier = random(64); val state = random(16)
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        runCatching { server?.close() }; job?.cancel()
        job = Store.scope.launch {
            try {
                val s = withContext(Dispatchers.IO) { ServerSocket(8898, 5, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 300_000 } }
                server = s
                val url = "https://accounts.spotify.com/authorize?" + form("client_id" to client, "response_type" to "code", "redirect_uri" to REDIRECT,
                    "scope" to SCOPES, "state" to state, "code_challenge_method" to "S256", "code_challenge" to challenge)
                Store.app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                withContext(Dispatchers.IO) { waitForCode(s, state, client, verifier) }
                Store.message.value = "Mit Spotify verbunden"
            } catch (e: SocketTimeoutException) { Store.message.value = "Anmeldung abgelaufen. Bitte noch einmal verbinden."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { if (server?.isClosed != true) Store.message.value = "Anmeldung fehlgeschlagen: ${e.message}"
            } finally { runCatching { server?.close() }; refreshState() }
        }
    }

    private fun waitForCode(s: ServerSocket, state: String, client: String, verifier: String) {
        while (true) s.accept().use { sock ->
            sock.soTimeout = 5_000
            val line = runCatching { sock.getInputStream().bufferedReader().readLine() }.getOrNull() ?: return@use
            val uri = Uri.parse("http://127.0.0.1" + (line.split(" ").getOrNull(1) ?: "/"))
            if (uri.path != "/callback" || uri.getQueryParameter("state") != state) {
                sock.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return@use
            }
            val result = runCatching {
                val code = uri.getQueryParameter("code") ?: throw Exception("Zugriff wurde nicht erlaubt")
                saveTokens(token(form("client_id" to client, "grant_type" to "authorization_code", "code" to code, "redirect_uri" to REDIRECT, "code_verifier" to verifier)))
            }
            val text = if (result.isSuccess) "Verbunden." else "Das hat nicht geklappt."
            val body = ("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><body style='background:#14161F;color:#eee;font:20px sans-serif;padding:3em 1.5em'>" +
                "<p>$text</p><p><a style='color:#F2B84B' href='hoerspielmerker://zurueck'>Zurück zu Resumo</a>").toByteArray()
            runCatching { sock.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush() } }
            result.getOrThrow()
            return
        }
    }

    private fun saveTokens(o: JSONObject) {
        val e = prefs.edit().putString("access", o.getString("access_token")).putLong("expires", System.currentTimeMillis() + (o.optLong("expires_in", 3600) - 60) * 1000)
        o.str("refresh_token")?.let { e.putString("refresh", it) }
        e.commit()
    }

    private fun token(body: String): JSONObject {
        val (code, text) = http("POST", "https://accounts.spotify.com/api/token", body, "application/x-www-form-urlencoded", null)
        if (code != 200) throw ApiError(code, runCatching { JSONObject(text).str("error") }.getOrNull() ?: "Fehler $code")
        return JSONObject(text)
    }

    private fun http(method: String, url: String, body: String?, type: String, bearer: String?): Triple<Int, String, Long> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 10_000; c.readTimeout = 15_000
            bearer?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (method != "GET") { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use { it.write((body ?: "").toByteArray()) } }
            val code = c.responseCode
            return Triple(code, (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "", c.getHeaderField("Retry-After")?.trim()?.toLongOrNull() ?: 30)
        } finally { c.disconnect() }
    }

    private suspend fun access(force: Boolean): String = mutex.withLock {
        val a = prefs.getString("access", null)
        if (!force && a != null && System.currentTimeMillis() < prefs.getLong("expires", 0)) return@withLock a
        val r = prefs.getString("refresh", null) ?: throw ApiError(401, "Nicht mit Spotify verbunden")
        try { saveTokens(token(form("grant_type" to "refresh_token", "refresh_token" to r, "client_id" to clientId))) }
        catch (e: ApiError) {
            if (e.message == "invalid_grant") { logout(); throw ApiError(401, "Die Spotify-Anmeldung ist abgelaufen (alle 6 Monate). Bitte in den Einstellungen neu verbinden.") }
            throw e
        }
        prefs.getString("access", null)!!
    }

    /** Öffentliche Link-Vorschau (oEmbed): Titel und Cover ohne Anmeldung, aber ohne Künstler. */
    suspend fun preview(type: String, id: String): JSONObject = withContext(Dispatchers.IO) {
        val c = URL("https://open.spotify.com/oembed?url=" + URLEncoder.encode("https://open.spotify.com/$type/$id", "UTF-8")).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            if (c.responseCode != 200) throw ApiError(c.responseCode, "Spotify hat zu diesem Link nichts geliefert (${c.responseCode}).")
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }

    // Listen und Wiedergabe getrennt: eine Sperre beim Listenladen soll das Abspielen nicht verhindern.
    private fun bucket(path: String) = if (path.startsWith("/me/player")) "play" else "list"
    private const val LISTS_PER_DAY = 60 // eigene, vorsichtige Grenze; Spotify nennt keine Zahl

    fun block(bucket: String, sec: Long) = prefs.edit().putLong("block_$bucket", System.currentTimeMillis() + sec * 1000).commit()
    fun blockedUntil(bucket: String) = prefs.getLong("block_$bucket", 0).takeIf { it > System.currentTimeMillis() }
    fun clock(at: Long): String = java.text.SimpleDateFormat("EEEE, HH:mm", java.util.Locale.GERMANY).format(java.util.Date(at)) + " Uhr"
    private fun pause(until: Long) = ApiError(429, "Spotify hat eine Pause verordnet, bis ${clock(until)}.", (until - System.currentTimeMillis()) / 1000 + 1)

    /** Fragt während einer Sperre gar nicht erst an und zählt die Listenabfragen des Tages. */
    @Synchronized private fun checkBudget(b: String) {
        blockedUntil(b)?.let { throw pause(it) }
        if (b != "list") return
        val day = System.currentTimeMillis() / 86_400_000
        val used = if (prefs.getLong("day", 0) == day) prefs.getInt("used", 0) else 0
        if (used >= LISTS_PER_DAY) throw ApiError(429, "Für heute ist genug geladen, damit Spotify nicht wieder sperrt.", ((day + 1) * 86_400_000 - System.currentTimeMillis()) / 1000 + 1)
        prefs.edit().putLong("day", day).putInt("used", used + 1).commit()
    }

    suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        checkBudget(bucket(path))
        val url = "https://api.spotify.com/v1$path"
        var r = http(method, url, body?.toString(), "application/json", access(false))
        if (r.first == 401) r = http(method, url, body?.toString(), "application/json", access(true))
        if (r.first >= 400) {
            val m = runCatching { JSONObject(r.second).getJSONObject("error").getString("message") }.getOrNull()
            if (r.first == 429) { block(bucket(path), r.third); throw pause(System.currentTimeMillis() + r.third * 1000) }
            throw ApiError(r.first, "Spotify: ${m ?: "Fehler"} (${r.first})")
        }
        runCatching { JSONObject(r.second) }.getOrDefault(JSONObject())
    }
}
