package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeCollector
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.RuntimeEventSink
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Implemented by a concrete virtualization engine integration (for example,
 * an ART/LSPlant-backed guest hook module). This interface deliberately has
 * no fake/default implementation: reporting a capability requires a working
 * hook at the stated boundary.
 */
interface SystemApiInstrumentationBackend {
    val backendId: String
    fun capabilities(): List<SandboxCapability>
    fun install(
        config: SandboxSessionConfig,
        listener: SystemApiObservationListener
    ): Result<Unit>
    fun uninstall(): Result<Unit>
}

fun interface SystemApiObservationListener {
    fun onObserved(record: SystemApiCallRecord)
}

/**
 * Adapts concrete engine callbacks into the existing persisted event stream.
 * Lifecycle transitions are serialized. Failed unhook operations retain the
 * original session route until the backend confirms that hooks are removed.
 */
class SystemApiTracingCollector(
    private val backend: SystemApiInstrumentationBackend
) : RuntimeCollector {
    override val collectorId: String = "system-api-tracer"

    @Volatile private var activeSessionId: String? = null
    @Volatile private var activeRouting: AtomicBoolean? = null

    override fun capabilities(): List<SandboxCapability> = backend.capabilities()

    @Synchronized
    override fun start(
        config: SandboxSessionConfig,
        eventSink: RuntimeEventSink
    ): Result<Unit> {
        if (activeSessionId != null) {
            return Result.failure(IllegalStateException("System API tracer is already active"))
        }
        val javaAvailable = backend.capabilities().any {
            it.id == "java-method-hooks" && it.availability != Availability.UNAVAILABLE
        }
        val nativeAvailable = backend.capabilities().any {
            it.id == "native-symbol-hooks" && it.availability != Availability.UNAVAILABLE
        }
        if (!javaAvailable && !nativeAvailable) {
            return Result.failure(
                IllegalStateException("Instrumentation backend exposes no Java or Native call hooks")
            )
        }

        // Each listener closes over immutable session data. The atomic gate
        // prevents callbacks arriving after a successful unhook from leaking
        // into a later session.
        val routingActive = AtomicBoolean(true)
        activeSessionId = config.sessionId
        activeRouting = routingActive
        val sessionId = config.sessionId
        val packageName = config.target.packageName
        val installed = try {
            backend.install(config, SystemApiObservationListener { record ->
                if (routingActive.get()) {
                    runCatching {
                        eventSink.emit(
                            SystemApiEventMapper.toRuntimeEvent(sessionId, packageName, record)
                        )
                    }
                }
            })
        } catch (error: Throwable) {
            Result.failure(error)
        }

        if (installed.isFailure) {
            // A backend may fail after installing only part of its hook plan.
            // Roll back immediately. If rollback also fails, preserve routing
            // and require stop() to retry cleanup before another session starts.
            val rollback = try {
                backend.uninstall()
            } catch (error: Throwable) {
                Result.failure(error)
            }
            if (rollback.isSuccess) clearActiveRouting(routingActive)
        }
        return installed
    }

    @Synchronized
    override fun stop(): Result<Unit> {
        if (activeSessionId == null) return Result.success(Unit)

        val result = try {
            backend.uninstall()
        } catch (error: Throwable) {
            Result.failure(error)
        }

        // Do not clear the route on failure: residual hooks must continue to
        // report against the session that installed them, and start() must
        // continue rejecting a new session.
        if (result.isSuccess) clearActiveRouting(activeRouting)
        return result
    }

    private fun clearActiveRouting(routing: AtomicBoolean?) {
        routing?.set(false)
        activeRouting = null
        activeSessionId = null
    }
}
