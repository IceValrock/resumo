package de.hoerspielmerker

import android.graphics.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = App::class)
class TintTest {
    private fun of(vararg c: Int) = Tint.of(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { b -> val k = Canvas(b); c.forEachIndexed { i, x -> k.drawRect(0f, i * 64f / c.size, 64f, 64f, Paint().apply { color = x }) } })
    private fun hsv(c: Int) = FloatArray(3).also { Color.colorToHSV(c, it) }
    @Test fun farbeBleibtErkennbarUndDunkel() {
        assertEquals(0f, hsv(of(Color.RED))[0], 8f); assertEquals(240f, hsv(of(Color.LTGRAY, Color.BLUE))[0], 8f)
        for (c in listOf(Color.WHITE, Color.YELLOW, Color.CYAN, Color.BLACK)) assertTrue(hsv(of(c))[2] <= 0.43f)
        assertTrue(hsv(of(Color.WHITE))[1] < 0.1f)
    }
}
