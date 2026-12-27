package dev.apkworkbench.runtime.engine

import dev.apkworkbench.runtime.model.RuntimeEvent

data class SandboxCapability(
    val id: String,
    val title: String,
    val availability: Availability,
    val limitation: String? = null
)

enum class Availability { SUPPORTED, PARTIAL, UNAVAILABLE }

data class SandboxTarget(
    val sourceUri: String,
    val packageName: String,
    val apkSha256: String,
    val versionName: String?,
    val versionCode: Long?,
    val supportedAbis: List<String> = emptyList(),
    /** App-private staged APK path. It is not an install destination. */
    val privateApkPath: String? = null
)

data class SandboxSessionConfig(
    val sessionId: String,
    val target: SandboxTarget,
    val networkEnabled: Boolean = false,
    val maxStorageBytes: Long = 256L * 1024L * 1024L,
    val maxRuntimeMs: Long = 15L * 60L * 1000L
)

enum class SandboxSessionState {
    CREATED, PREPARING, READY, RUNNING, STOPPING, STOPPED, FAILED
}

interface RuntimeEventSink {
    fun emit(event: RuntimeEvent)
}

/** Boundary around an application-level virtualization framework. */
interface VirtualizationAdapter {
    val adapterId: String
    fun capabilities(): List<SandboxCapability>
    fun prepare(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit>
    fun launch(): Result<Unit>
    fun stop(): Result<Unit>
    fun currentState(): SandboxSessionState
}

/** Independent collectors start only when their prerequisites are satisfied. */
interface RuntimeCollector {
    val collectorId: String
    fun capabilities(): List<SandboxCapability>
    fun start(config: SandboxSessionConfig, eventSink: RuntimeEventSink): Result<Unit>
    fun stop(): Result<Unit>
}