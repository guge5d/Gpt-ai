package dev.apkworkbench.runtime.probe

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArtHookDeviceTest {
    @Test
    fun inProcessArtHookSelfTest() {
        val lines = StringBuilder()
        val ok = SelfTest.run { line ->
            lines.appendLine(line)
            Log.i("ArtHookSelfTest", line)
        }
        assertTrue(lines.toString(), ok)
    }
}
