package dev.apkworkbench.runtime.probe

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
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

    @Test
    fun zBehaviourHooksInstallAndRestore() {
        val lines = StringBuilder()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ok = SelfTest.runBehavior(context.cacheDir, context.packageCodePath) { line ->
            lines.appendLine(line)
            Log.i("ArtHookSelfTest", line)
        }
        assertTrue(lines.toString(), ok)
    }
}
