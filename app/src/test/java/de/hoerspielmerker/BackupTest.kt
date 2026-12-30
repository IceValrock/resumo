package de.hoerspielmerker

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = App::class)
class BackupTest {
    private val sid = DEFAULT_SERIES.first().id
    private val web = "https://i.scdn.co/a"
    private val a = Episode(sid, "Folge 1", "X", "Teil 2", "spotify:track:1", 65_000, 200_000, 5, "spotify:album:1", 2, 20, web, history = listOf(Spot("Teil 1", null, 3, 4, 1, "vor einer Pause")))
    private val b = Episode(sid, "Folge 2", "X", "Teil 1", null, 1, 2, 3, cover = "/data/covers/b.jpg", done = true, plays = 2, heardAt = 9)
    private val m = Music("spotify:playlist:p", "Rock", web, "Lied", "Band", null, 7, 8, true)
    private val d = Data(episodes = listOf(a, b).associateBy { it.key }, rewindSec = 30, music = listOf(m), chime = false, autoNext = false)
    private fun fails(t: String) = assertThrows(BackupError::class.java) { Backup.read(t) }.message!!

    @Before fun start() { Store.update { d }; Store.undo.value = null }

    @Test fun allesKommtZurueck() {
        val f = Backup.read(Backup.write(d, 77)); assertEquals(77, f.at)
        Store.update { Data(episodes = mapOf(b.key to b.copy(done = false))) }; Backup.restore(f)
        assertEquals("samt Cover vom Gerät", d, Store.data.value)
        Store.undo.value!!.second(); assertEquals(setOf(b.key), Store.data.value.episodes.keys)
    }
    @Test fun ueberEineDatei() = runBlocking {
        val u = Uri.fromFile(File.createTempFile("sicherung", ".json")); Backup.save(u); assertEquals(d.copy(episodes = d.episodes + (b.key to b.copy(cover = null))), Backup.load(u).data)
    }
    @Test fun keineGeraetepfadeUndKeineAnmeldung() {
        val t = Backup.write(d, 1); assertFalse("covers" in t); assertFalse("refresh" in t || "token" in t)
        val böse = t.replace(web.replace("/", "\\/"), "\\/data\\/geheim"); assertTrue("geheim" in böse); assertNull(Backup.read(böse).data.episodes[a.key]!!.cover)
    }
    @Test fun falscheDateien() {
        assertTrue("keine Sicherung" in fails("Hallo")); assertTrue("keine Sicherung" in fails("{}")); assertTrue("beschädigt" in fails("{\"app\":\"Resumo\",\"version\":1}"))
        assertTrue("neueren" in fails("{\"app\":\"Resumo\",\"version\":2}")); assertEquals(d, Store.data.value)
    }
}
