package de.hoerspielmerker

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class LockColorTest {
    private fun light(c: Int) = (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) / 3
    @Test @Config(sdk = [29, 33, 35]) fun lesbarHellUndDunkel() {
        val app = RuntimeEnvironment.getApplication()
        for (night in listOf(false, true)) {
            val cfg = Configuration(app.resources.configuration).apply { uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO }
            val c = ContextThemeWrapper(app.createConfigurationContext(cfg), android.R.style.Theme_DeviceDefault_DayNight)
            val v = android.view.LayoutInflater.from(c).inflate(R.layout.lock, null)
            for (v in listOf(v, android.view.LayoutInflater.from(c).inflate(R.layout.lock_big, null))) for (id in listOf(R.id.title, R.id.text, R.id.clock, R.id.label)) {
                val col = v.findViewById<TextView>(id).currentTextColor
                assertTrue(light(col) > 140)
            }
        }
    }
}
