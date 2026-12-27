package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeCollector
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.RuntimeEventSink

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
 * A failed backend install is surfaced as collector startup failure.
 */
class SystemApiTracingCollector(
    private val backend: SystemApiInstrumentationBackend
) : RuntimeCollector {
    override val collectorId: String = "system-api-tracer"

    @Volatile private var activeSessionId: String? = null
    @Volatile private var activePackageName: String? = null

    override fun capabilities(): List<SandboxCapability> = backend.capabilities()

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

        activeSessionId = config.sessionId
        activePackageName = config.target.packageName
        val installed = try {
            backend.install(config, SystemApiObservationListener { record ->
                val sessionId = activeSessionId
                val packageName = activePackageName
                if (sessionId != null && packageName != null) {
                    runCatching {
                        eventSink.emit(SystemApiEventMapper.toRuntimeEvent(sessionId, packageName, record))
                    }
                }
            })
        } catch (error: Throwable) {
            Result.failure(error)
        }

        if (installed.isFailure) {
            activeSessionId = null
            activePackageName = null
        }
        return installed
    }

    override fun stop(): Result<Unit> {
        val result = runCatching { backend.uninstall() }
            .getOrElse { Result.failure(it) }
        activeSessionId = null
        activePackageName = null
        return result
    }
}
