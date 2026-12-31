package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxTarget
import dev.apkworkbench.runtime.model.RuntimeEvent
import org.junit.Assert.*
import org.junit.Test

class SystemApiInstrumentationLifecycleTest {
    private class FakeBackend : SystemApiInstrumentationBackend {
        override val backendId = "fake"
        var installed = false
        var listener: SystemApiObservationListener? = null
        var uninstallFailuresRemaining = 0
        var throwOnUninstall = false
        var failInstallAfterHooking = false
        var installCalls = 0
        var uninstallCalls = 0

        override fun capabilities() = listOf(
            SandboxCapability("java-method-hooks", "Java hooks", Availability.PARTIAL)
        )

        override fun install(
            config: SandboxSessionConfig,
            listener: SystemApiObservationListener
        ): Result<Unit> {
            installCalls++
            installed = true
            this.listener = listener
            return if (failInstallAfterHooking) {
                Result.failure(IllegalStateException("simulated partial install failure"))
            } else Result.success(Unit)
        }

        override fun uninstall(): Result<Unit> {
            uninstallCalls++
            if (throwOnUninstall) throw IllegalStateException("simulated thrown unhook failure")
            if (uninstallFailuresRemaining > 0) {
                uninstallFailuresRemaining--
                return Result.failure(IllegalStateException("simulated unhook failure"))
            }
            installed = false
            listener = null
            return Result.success(Unit)
        }
    }

    private fun config(id: String, packageName: String) = SandboxSessionConfig(
        sessionId = id,
        target = SandboxTarget("content://test/$id", packageName, "sha", "1", 1L)
    )

    private class RecordingSink : RuntimeEventSink {
        val events = mutableListOf<RuntimeEvent>()
        override fun emit(event: RuntimeEvent) { events += event }
    }

    private fun record() = SystemApiCallRecord(
        className = "android.os.Build",
        methodName = "getSerial",
        methodDescriptor = "()Ljava/lang/String;",
        provider = ApiProvider(ApiProviderKind.ANDROID_FRAMEWORK, "Android"),
        arguments = emptyList(),
        returnType = "java.lang.String",
        returnValue = "redacted",
        durationNanos = 1,
        thrownType = null,
        thrownMessage = null,
        stackTrace = null,
        processId = 1,
        threadId = 2,
        timestampEpochMs = 3,
        captureMode = "test"
    )

    @Test fun failedUninstallKeepsSessionRoutingAndRejectsNewSession() {
        val backend = FakeBackend().apply { uninstallFailuresRemaining = 1 }
        val collector = SystemApiTracingCollector(backend)
        val firstSink = RecordingSink()
        val secondSink = RecordingSink()

        assertTrue(collector.start(config("session-A", "pkg.a"), firstSink).isSuccess)
        val oldListener = backend.listener!!
        assertTrue(collector.stop().isFailure)
        assertTrue(backend.installed)
        assertSame(oldListener, backend.listener)
        assertTrue(collector.start(config("session-B", "pkg.b"), secondSink).isFailure)
        assertEquals(1, backend.installCalls)

        oldListener.onObserved(record())
        assertEquals("session-A", firstSink.events.single().sessionId)
        assertEquals("pkg.a", firstSink.events.single().packageName)
        assertTrue(secondSink.events.isEmpty())
    }

    @Test fun successfulRetryClearsOldRoutingAndDropsLateCallbacks() {
        val backend = FakeBackend().apply { uninstallFailuresRemaining = 1 }
        val collector = SystemApiTracingCollector(backend)
        val firstSink = RecordingSink()
        val secondSink = RecordingSink()

        assertTrue(collector.start(config("session-A", "pkg.a"), firstSink).isSuccess)
        val oldListener = backend.listener!!
        assertTrue(collector.stop().isFailure)
        assertTrue(collector.stop().isSuccess)
        assertFalse(backend.installed)
        assertTrue(collector.start(config("session-B", "pkg.b"), secondSink).isSuccess)
        val newListener = backend.listener!!

        oldListener.onObserved(record())
        newListener.onObserved(record())
        assertTrue("late callback after successful unhook must be dropped", firstSink.events.isEmpty())
        assertEquals("session-B", secondSink.events.single().sessionId)
        assertEquals("pkg.b", secondSink.events.single().packageName)
    }

    @Test fun thrownUninstallFailureAlsoPreservesRoutingForRetry() {
        val backend = FakeBackend().apply { throwOnUninstall = true }
        val collector = SystemApiTracingCollector(backend)
        val sink = RecordingSink()
        assertTrue(collector.start(config("session-A", "pkg.a"), sink).isSuccess)
        val listener = backend.listener!!
        assertTrue(collector.stop().isFailure)
        assertTrue(collector.start(config("session-B", "pkg.b"), RecordingSink()).isFailure)
        listener.onObserved(record())
        assertEquals("session-A", sink.events.single().sessionId)

        backend.throwOnUninstall = false
        assertTrue(collector.stop().isSuccess)
    }

    @Test fun failedPartialInstallWithFailedRollbackRetainsRoutingForCleanupRetry() {
        val backend = FakeBackend().apply {
            failInstallAfterHooking = true
            uninstallFailuresRemaining = 1
        }
        val collector = SystemApiTracingCollector(backend)
        val firstSink = RecordingSink()
        assertTrue(collector.start(config("session-A", "pkg.a"), firstSink).isFailure)
        val partialListener = backend.listener!!
        assertTrue(backend.installed)
        assertTrue(collector.start(config("session-B", "pkg.b"), RecordingSink()).isFailure)

        partialListener.onObserved(record())
        assertEquals("session-A", firstSink.events.single().sessionId)
        assertTrue(collector.stop().isSuccess)
        assertFalse(backend.installed)
    }

    @Test fun stopWithoutActiveSessionIsIdempotent() {
        val backend = FakeBackend()
        val collector = SystemApiTracingCollector(backend)
        assertTrue(collector.stop().isSuccess)
        assertEquals(0, backend.uninstallCalls)
    }
}
