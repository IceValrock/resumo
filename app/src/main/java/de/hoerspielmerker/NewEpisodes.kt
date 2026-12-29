package de.hoerspielmerker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Sieht einmal am Tag nach, ob in den geladenen Reihen etwas Neues erschienen ist. */
object NewEpisodes {
    private const val JOB = 7
    private const val CHANNEL = "neu"
    const val EXTRA_SERIES = "series"

    fun allowed(c: Context) = Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (!Store.data.value.notifyNew) { js.cancel(JOB); return }
        if (js.getPendingJob(JOB) != null) return
        js.schedule(JobInfo.Builder(JOB, ComponentName(c, NewEpisodesJob::class.java))
            .setPeriodic(24 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }

    suspend fun check(c: Context) {
        if (!Spotify.connected) return
        for (s in Store.data.value.series.filter { it.artistId != null && it.resume == null && it.catalog.isNotEmpty() }) {
            val items = try { Player.newest(s) } catch (e: CancellationException) { throw e } catch (e: Exception) { return } // morgen wieder
            var fresh = emptyList<CatalogItem>()
            Store.update { d -> Core.mergeNew(d, s.id, items, LocalDate.now()).also { fresh = it.second }.first }
            if (fresh.isNotEmpty()) show(c, s, fresh)
            delay(3_000)
        }
    }

    fun show(c: Context, s: Series, new: List<CatalogItem>) {
        if (!allowed(c)) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Neue Folgen", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, s.id.hashCode(), Intent(c, MainActivity::class.java).putExtra(EXTRA_SERIES, s.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = new.joinToString("\n") { Core.pretty(it.name).let { (no, t) -> if (no != null) "$no: $t" else t } }
        nm.notify(s.id.hashCode(), Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_note).setColor(0xFFF2B84B.toInt())
            .setContentTitle(if (new.size == 1) "Neue Folge: ${s.name}" else "${new.size} neue Folgen: ${s.name}")
            .setContentText(text.replace("\n", ", ")).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build())
    }
}

class NewEpisodesJob : JobService() {
    private var job: Job? = null
    override fun onStartJob(p: JobParameters): Boolean {
        job = Store.scope.launch { try { NewEpisodes.check(applicationContext) } finally { jobFinished(p, false) } }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { job?.cancel(); return false }
}
