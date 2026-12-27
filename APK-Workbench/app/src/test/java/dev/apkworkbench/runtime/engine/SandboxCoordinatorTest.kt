package dev.apkworkbench.runtime.engine

import dev.apkworkbench.runtime.model.RuntimeEvent
import org.junit.Assert.*
import org.junit.Test

class SandboxCoordinatorTest {
    private class Sink : RuntimeEventSink {
        val events = mutableListOf<RuntimeEvent>()
        override fun emit(event: RuntimeEvent) { events += event }
    }
    private class Adapter(
        private val prepareResult: Result<Unit> = Result.success(Unit),
        private val launchResult: Result<Unit> = Result.success(Unit)
    ) : VirtualizationAdapter {
        var prepared = 0
        var launched = 0
        var stopped = 0
        override val adapterId = "fake"
        override fun capabilities() = emptyList<SandboxCapability>()
        override fun prepare(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> {
            prepared++
            return prepareResult
        }
        override fun launch(): Result<Unit> { launched++; return launchResult }
        override fun stop(): Result<Unit> { stopped++; return Result.success(Unit) }
        override fun currentState() = SandboxSessionState.CREATED
    }
    private class Collector(private val startResult: Result<Unit> = Result.success(Unit)) : RuntimeCollector {
        var starts = 0
        var stops = 0
        override val collectorId = "fake-collector"
        override fun capabilities() = emptyList<SandboxCapability>()
        override fun start(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> {
            starts++
            return startResult
        }
        override fun stop(): Result<Unit> { stops++; return Result.success(Unit) }
    }
    private fun config() = SandboxSessionConfig(
        sessionId = "00000000-0000-0000-0000-000000000001",
        target = SandboxTarget("content://test", "org.example.app", "a".repeat(64), "1", 1)
    )

    @Test fun lifecyclePreparesLaunchesAndStops() {
        val adapter = Adapter()
        val collector = Collector()
        val coordinator = SandboxCoordinator(adapter, listOf(collector), Sink())
        assertTrue(coordinator.prepare(config()).isSuccess)
        assertEquals(SandboxSessionState.READY, coordinator.currentState())
        assertTrue(coordinator.launch().isSuccess)
        assertEquals(SandboxSessionState.RUNNING, coordinator.currentState())
        assertTrue(coordinator.stop().isSuccess)
        assertEquals(SandboxSessionState.STOPPED, coordinator.currentState())
        assertEquals(1, adapter.prepared)
        assertEquals(1, adapter.launched)
        assertEquals(1, adapter.stopped)
        assertEquals(1, collector.starts)
        assertEquals(1, collector.stops)
    }

    @Test fun rejectsInvalidLifecycleTransitions() {
        val adapter = Adapter()
        val coordinator = SandboxCoordinator(adapter, emptyList(), Sink())
        assertTrue(coordinator.launch().isFailure)
        assertTrue(coordinator.prepare(config()).isSuccess)
        assertTrue(coordinator.prepare(config()).isFailure)
        assertTrue(coordinator.launch().isSuccess)
    }

    @Test fun recordsCollectorStartFailureWithoutClaimingItStarted() {
        val sink = Sink()
        val collector = Collector(Result.failure(IllegalStateException("test failure")))
        val coordinator = SandboxCoordinator(Adapter(), listOf(collector), sink)
        assertTrue(coordinator.prepare(config()).isSuccess)
        assertEquals(SandboxSessionState.READY, coordinator.currentState())
        assertTrue(sink.events.any { it.action == "collector_start_failed" })
        coordinator.stop()
        assertEquals(0, collector.stops)
    }

    @Test fun failedAdapterPrepareMovesSessionToFailed() {
        val adapter = Adapter(prepareResult = Result.failure(IllegalStateException("prepare failed")))
        val coordinator = SandboxCoordinator(adapter, emptyList(), Sink())
        assertTrue(coordinator.prepare(config()).isFailure)
        assertEquals(SandboxSessionState.FAILED, coordinator.currentState())
        assertTrue(coordinator.launch().isFailure)
    }

    @Test fun failedLaunchMovesSessionToFailed() {
        val adapter = Adapter(launchResult = Result.failure(IllegalStateException("launch failed")))
        val coordinator = SandboxCoordinator(adapter, emptyList(), Sink())
        assertTrue(coordinator.prepare(config()).isSuccess)
        assertTrue(coordinator.launch().isFailure)
        assertEquals(SandboxSessionState.FAILED, coordinator.currentState())
    }
    @Test fun catchesAdapterAndCollectorExceptionsWithoutStickingInPreparing() {
        val throwingAdapter = object : VirtualizationAdapter {
            override val adapterId = "throws"
            override fun capabilities() = emptyList<SandboxCapability>()
            override fun prepare(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> {
                throw IllegalStateException("adapter exploded")
            }
            override fun launch() = Result.success(Unit)
            override fun stop() = Result.success(Unit)
            override fun currentState() = SandboxSessionState.FAILED
        }
        val adapterCoordinator = SandboxCoordinator(throwingAdapter, emptyList(), Sink())
        assertTrue(adapterCoordinator.prepare(config()).isFailure)
        assertEquals(SandboxSessionState.FAILED, adapterCoordinator.currentState())

        val throwingCollector = object : RuntimeCollector {
            override val collectorId = "throws"
            override fun capabilities() = emptyList<SandboxCapability>()
            override fun start(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> {
                throw IllegalStateException("collector exploded")
            }
            override fun stop() = Result.success(Unit)
        }
        val sink = Sink()
        val coordinator = SandboxCoordinator(Adapter(), listOf(throwingCollector), sink)
        assertTrue(coordinator.prepare(config()).isSuccess)
        assertEquals(SandboxSessionState.READY, coordinator.currentState())
        assertTrue(sink.events.any { it.action == "collector_start_failed" })
    }

}