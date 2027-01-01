package dev.apkworkbench.runtime.collectors

import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxTarget
import dev.apkworkbench.runtime.model.RuntimeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class LogcatFileImporterTest {
    @Test
    fun parsesThreadtimeAndContinuationWithoutAttributingPidToApk() {
        val input = """
            01-01 12:34:56.789  1234  1235 I ActivityManager: started
            continuation detail
            01-01 12:34:57.001  1234  1234 E AndroidRuntime: boom
        """.trimIndent()
        val events = mutableListOf<RuntimeEvent>()
        val config = SandboxSessionConfig(
            sessionId = "session-test",
            target = SandboxTarget(
                sourceUri = "content://test",
                packageName = "example.target",
                apkSha256 = "a".repeat(64),
                versionName = null,
                versionCode = null
            )
        )
        val summary = LogcatFileImporter.import(
            ByteArrayInputStream(input.toByteArray()),
            config,
            object : RuntimeEventSink {
                override fun emit(event: RuntimeEvent) { events += event }
            }
        )
        assertEquals(3, summary.linesRead)
        assertEquals(2, summary.eventsWritten)
        assertEquals(1, summary.continuationLines)
        assertEquals(1234, events.first().processId)
        assertEquals(1235L, events.first().threadId)
        assertNull(events.first().packageName)
        assertTrue(events.first().attributes["message"]!!.contains("continuation detail"))
        assertEquals("adb-logcat-file-import", events.first().collector)
    }
}
