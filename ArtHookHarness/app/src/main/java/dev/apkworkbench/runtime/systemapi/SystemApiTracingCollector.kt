package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.RuntimeCollector
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.RuntimeEventSink

/** Adapts hook observations into the persisted event stream. */
class SystemApiTracingCollector(
    private val backend: SystemApiInstrumentationBackend
) : RuntimeCollector {
    override val collectorId: String = "system-api-tracer"

    @Volatile private var activeSessionId: String? = null
    @Volatile private var activePackageName: String? = null

    override fun capabilities(): List<SandboxCapability> = backend.capabilities()

    @Synchronized
    override fun start(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit> {
        if (activeSessionId != null) {
            return Result.failure(IllegalStateException("System API tracer is already active"))
        }
        val available = backend.capabilities().any {
            it.availability != Availability.UNAVAILABLE &&
                (it.id == "java-method-hooks" || it.id == "native-symbol-hooks")
        }
        if (!available) {
            return Result.failure(IllegalStateException("Instrumentation backend exposes no usable call hooks"))
        }

        // Set the routing context before install: a newly installed hook may be
        // invoked by another thread before install() returns.
        activeSessionId = config.sessionId
        activePackageName = config.target.packageName
        val installed = runCatching {
            backend.install(config, SystemApiObservationListener { record ->
                val sessionId = activeSessionId
                val packageName = activePackageName
                if (sessionId != null && packageName != null) {
                    runCatching {
                        eventSink.emit(SystemApiEventMapper.toRuntimeEvent(sessionId, packageName, record))
                    }
                }
            })
        }.getOrElse { Result.failure(it) }

        if (installed.isFailure && !backend.hasActiveHooks()) {
            // A failed install can still leave hooks behind when rollback itself
            // fails. Keep routing context until uninstall succeeds.
            activeSessionId = null
            activePackageName = null
        }
        return installed
    }

    @Synchronized
    override fun stop(): Result<Unit> {
        val result = runCatching { backend.uninstall() }
            .getOrElse { Result.failure(it) }
        // Preserve the session association after a failed/partial uninstall.
        // This keeps retry possible and avoids silently orphaning live hooks.
        if (result.isSuccess) {
            activeSessionId = null
            activePackageName = null
        }
        return result
    }
}
