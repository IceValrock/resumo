package de.hoerspielmerker

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Zwei leise, aufsteigende Töne: Der Timer wurde verlängert. */
object Chime {
    private const val RATE = 44_100
    const val MS = 520L

    fun samples(): ShortArray {
        val out = ShortArray((RATE * MS / 1000).toInt())
        for ((start, freq) in listOf(0 to 587.33, RATE * 170 / 1000 to 880.0)) for (i in start until out.size) {
            val t = (i - start) / RATE.toDouble()
            // Weich ein- und ausklingen, damit es nicht knackt oder erschreckt.
            val env = min(1.0, t / 0.015) * Math.exp(-t * 9) * min(1.0, (out.size - i) / (RATE * 0.04))
            out[i] = (out[i] + sin(2 * PI * freq * t) * env * 0.22 * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /** Als Medienton, damit er im Kopfhörer landet. Ohne Audiofokus, sonst würde Spotify anhalten. */
    fun play() {
        runCatching {
            val pcm = samples()
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            t.write(pcm, 0, pcm.size); t.play()
            Store.scope.launch { delay(MS + 600); t.release() }
        }
    }
}
