package de.hoerspielmerker

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest

/** Farbe eines Covers für den Verlauf hinter dem Bildschirm. */
object Tint {
    private val known = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private const val PLAIN = 0xFF2A3050.toInt()

    /** Kräftige Farben zählen mehr als graue. Das Ergebnis ist immer dunkel genug für helle Schrift. */
    fun of(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 16, 16, true); val px = IntArray(256); s.getPixels(px, 0, 16, 0, 0, 16, 16)
        val hsv = FloatArray(3); val sum = DoubleArray(12); val rgb = Array(12) { DoubleArray(3) }
        for (p in px) {
            Color.colorToHSV(p, hsv); val w = hsv[1] * hsv[2] * 1.0 + 0.01; val i = (hsv[0] / 30).toInt().coerceIn(0, 11)
            sum[i] += w; rgb[i][0] += w * Color.red(p); rgb[i][1] += w * Color.green(p); rgb[i][2] += w * Color.blue(p)
        }
        val i = sum.indices.maxByOrNull { sum[it] }!!
        Color.RGBToHSV((rgb[i][0] / sum[i]).toInt(), (rgb[i][1] / sum[i]).toInt(), (rgb[i][2] / sum[i]).toInt(), hsv)
        hsv[1] = hsv[1].coerceAtMost(0.7f); hsv[2] = hsv[2].coerceIn(0.25f, 0.42f)
        return Color.HSVToColor(hsv)
    }

    fun forName(name: String): Int = Color.HSVToColor(floatArrayOf(((name.hashCode() % 360) + 360) % 360f, 0.45f, 0.38f))

    suspend fun load(c: android.content.Context, cover: String?): Int {
        cover ?: return PLAIN
        known[cover]?.let { return it }
        val r = c.imageLoader.execute(ImageRequest.Builder(c).data(if (cover.startsWith("/")) java.io.File(cover) else cover).size(64).allowHardware(false).build())
        return (r.drawable as? BitmapDrawable)?.bitmap?.let { of(it) }?.also { known[cover] = it } ?: PLAIN
    }
}
