package dev.apkworkbench.runtime.engine

import dev.apkworkbench.runtime.model.ObservationConfidence
import dev.apkworkbench.runtime.model.ObservationCoverage
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/** Coordinates a virtualization adapter and independent runtime collectors. */
class SandboxCoordinator(
    private val adapter: VirtualizationAdapter,
    private val collectors: List<RuntimeCollector>,
    private val eventSink: RuntimeEventSink
) {
    private val state = AtomicReference(SandboxSessionState.CREATED)
    private val startedCollectors = CopyOnWriteArrayList<RuntimeCollector>()

    fun capabilities(): List<SandboxCapability> =
        adapter.capabilities() + collectors.flatMap { it.capabilities() }

    fun currentState(): SandboxSessionState = state.get()

    @Synchronized
    fun prepare(config: SandboxSessionConfig): Result<Unit> {
        if (!state.compareAndSet(SandboxSessionState.CREATED, SandboxSessionState.PREPARING)) {
            return Result.failure(IllegalStateException("Session is not in CREATED state"))
        }
        val prepared = safely { adapter.prepare(config, eventSink) }
        if (prepared.isFailure) {
            state.set(SandboxSessionState.FAILED)
            return prepared
        }

        collectors.forEach { collector ->
            val result = safely { collector.start(config, eventSink) }
            if (result.isSuccess) {
                startedCollectors += collector
            } else {
                // A diagnostic sink failure must not strand the coordinator in PREPARING.
                runCatching {
                    eventSink.emit(
                        RuntimeEvent(
                            id = "collector-error-${collector.collectorId}-${System.nanoTime()}",
                            sessionId = config.sessionId,
                            timestampEpochMs = System.currentTimeMillis(),
                            category = RuntimeEventCategory.COLLECTOR_DIAGNOSTIC,
                            action = "collector_start_failed",
                            packageName = config.target.packageName,
                            processId = null,
                            threadId = null,
                            subject = collector.collectorId,
                            attributes = mapOf("error" to (result.exceptionOrNull()?.message ?: "unknown")),
                            collector = "sandbox-coordinator",
                            coverage = ObservationCoverage.DIRECT,
                            confidence = ObservationConfidence.HIGH
                        )
                    )
                }
            }
        }
        state.set(SandboxSessionState.READY)
        return Result.success(Unit)
    }

    @Synchronized
    fun launch(): Result<Unit> {
        if (state.get() != SandboxSessionState.READY) {
            return Result.failure(IllegalStateException("Session is not READY"))
        }
        val result = safely { adapter.launch() }
        state.set(if (result.isSuccess) SandboxSessionState.RUNNING else SandboxSessionState.FAILED)
        return result
    }

    @Synchronized
    fun stop(): Result<Unit> {
        val current = state.get()
        if (current == SandboxSessionState.STOPPED || current == SandboxSessionState.CREATED) {
            state.set(SandboxSessionState.STOPPED)
            return Result.success(Unit)
        }
        state.set(SandboxSessionState.STOPPING)
        var firstFailure: Throwable? = null
        startedCollectors.asReversed().forEach { collector ->
            val result = safely { collector.stop() }
            if (result.isFailure && firstFailure == null) firstFailure = result.exceptionOrNull()
        }
        startedCollectors.clear()
        val adapterResult = safely { adapter.stop() }
        if (adapterResult.isFailure && firstFailure == null) firstFailure = adapterResult.exceptionOrNull()
        state.set(if (firstFailure == null) SandboxSessionState.STOPPED else SandboxSessionState.FAILED)
        return firstFailure?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    private inline fun safely(block: () -> Result<Unit>): Result<Unit> =
        try { block() } catch (error: Throwable) { Result.failure(error) }
}