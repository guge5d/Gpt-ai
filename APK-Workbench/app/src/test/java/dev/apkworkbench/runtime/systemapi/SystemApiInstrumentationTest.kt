package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxTarget
import dev.apkworkbench.runtime.model.RuntimeEvent
import org.junit.Assert.*
import org.junit.Test

class SystemApiInstrumentationTest {
    private class FakeBackend(
        private val available: Boolean = true
    ) : SystemApiInstrumentationBackend {
        override val backendId = "test-backend"
        var installed = false
        var listener: SystemApiObservationListener? = null

        override fun capabilities() = if (available) listOf(
            SandboxCapability("java-method-hooks", "Java hooks", Availability.PARTIAL)
        ) else emptyList()

        override fun install(
            config: SandboxSessionConfig,
            listener: SystemApiObservationListener
        ): Result<Unit> {
            installed = true
            this.listener = listener
            return Result.success(Unit)
        }

        override fun uninstall(): Result<Unit> {
            installed = false
            listener = null
            return Result.success(Unit)
        }
    }

    private fun config() = SandboxSessionConfig(
        sessionId = "session-1",
        target = SandboxTarget(
            sourceUri = "content://test/apk",
            packageName = "sample.target",
            apkSha256 = "abc",
            versionName = "1",
            versionCode = 1
        )
    )

    private fun sampleRecord() = SystemApiCallRecord(
        className = "android.os.Build",
        methodName = "getSerial",
        methodDescriptor = "()Ljava/lang/String;",
        provider = ApiProvider(ApiProviderKind.ANDROID_FRAMEWORK, "Android"),
        arguments = emptyList(),
        returnType = "java.lang.String",
        returnValue = "<redacted>",
        durationNanos = 10,
        thrownType = null,
        thrownMessage = null,
        stackTrace = null,
        processId = 11,
        threadId = 12,
        timestampEpochMs = 100,
        captureMode = "java-hook"
    )

    @Test fun installsBackendAndForwardsObservedCalls() {
        val backend = FakeBackend()
        val events = mutableListOf<RuntimeEvent>()
        val sink = object : RuntimeEventSink {
            override fun emit(event: RuntimeEvent) { events += event }
        }
        val collector = SystemApiTracingCollector(backend)

        assertTrue(collector.start(config(), sink).isSuccess)
        assertTrue(backend.installed)
        backend.listener!!.onObserved(sampleRecord())

        assertEquals(1, events.size)
        assertEquals("session-1", events.single().sessionId)
        assertEquals("sample.target", events.single().packageName)
        assertEquals("system_api_call", events.single().action)
        assertTrue(collector.stop().isSuccess)
        assertFalse(backend.installed)
    }

    @Test fun refusesBackendWithoutAnyHookCapability() {
        val collector = SystemApiTracingCollector(FakeBackend(available = false))
        val sink = object : RuntimeEventSink {
            override fun emit(event: RuntimeEvent) = Unit
        }
        assertTrue(collector.start(config(), sink).isFailure)
    }
}
