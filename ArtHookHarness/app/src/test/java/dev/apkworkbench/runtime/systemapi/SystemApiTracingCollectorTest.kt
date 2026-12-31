package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemApiTracingCollectorTest {
    @Test
    fun failedInstallWithResidualHooksRetainsSessionUntilCleanup() {
        val backend = ResidualInstallBackend()
        val collector = SystemApiTracingCollector(backend)
        val config = testConfig()
        val sink = testSink()

        assertFalse(collector.start(config, sink).isSuccess)
        assertTrue("rollback left a hook active", backend.hasActiveHooks())
        assertFalse("a second session must not steal residual hooks", collector.start(config, sink).isSuccess)
        assertTrue(collector.stop().isSuccess)
        assertFalse(backend.hasActiveHooks())
        assertTrue(collector.start(config, sink).isSuccess)
        assertTrue(collector.stop().isSuccess)
    }

    @Test
    fun failedUninstallRetainsSessionUntilRetrySucceeds() {
        val backend = RetryableUninstallBackend()
        val collector = SystemApiTracingCollector(backend)
        val config = testConfig()
        val sink = testSink()

        assertTrue(collector.start(config, sink).isSuccess)
        assertFalse("first uninstall is deliberately failed", collector.stop().isSuccess)
        assertFalse("collector must not allow a new session while old hooks may remain", collector.start(config, sink).isSuccess)
        assertTrue("retry should finish uninstall", collector.stop().isSuccess)
        assertTrue("new session can start after successful cleanup", collector.start(config, sink).isSuccess)
        assertTrue(collector.stop().isSuccess)
    }

    private fun testConfig() = SandboxSessionConfig(
        sessionId = "session-test",
        target = SandboxTarget(
            sourceUri = "content://test",
            packageName = "dev.apkworkbench.test",
            apkSha256 = "0".repeat(64),
            versionName = "test",
            versionCode = 1L
        )
    )

    private fun testSink() = object : RuntimeEventSink {
        override fun emit(event: RuntimeEvent) = Unit
    }

    private class ResidualInstallBackend : SystemApiInstrumentationBackend {
        private var active = false
        private var installAttempts = 0
        override val backendId: String = "residual-install-test"
        override fun hasActiveHooks() = active
        override fun capabilities() = listOf(
            SandboxCapability("java-method-hooks", "test", Availability.PARTIAL)
        )
        override fun install(config: SandboxSessionConfig, listener: SystemApiObservationListener): Result<Unit> {
            installAttempts++
            active = true
            return if (installAttempts == 1) {
                Result.failure(IllegalStateException("simulated install + rollback failure"))
            } else Result.success(Unit)
        }
        override fun uninstall(): Result<Unit> {
            active = false
            return Result.success(Unit)
        }
    }

    private class RetryableUninstallBackend : SystemApiInstrumentationBackend {
        private var uninstallAttempts = 0
        override val backendId: String = "collector-test"
        private var active = false
        override fun hasActiveHooks() = active
        override fun capabilities() = listOf(
            SandboxCapability("java-method-hooks", "test", Availability.PARTIAL)
        )
        override fun install(config: SandboxSessionConfig, listener: SystemApiObservationListener): Result<Unit> {
            active = true
            return Result.success(Unit)
        }
        override fun uninstall(): Result<Unit> {
            uninstallAttempts++
            return if (uninstallAttempts == 1) Result.failure(IllegalStateException("simulated partial unhook"))
            else {
                active = false
                Result.success(Unit)
            }
        }
    }
}
