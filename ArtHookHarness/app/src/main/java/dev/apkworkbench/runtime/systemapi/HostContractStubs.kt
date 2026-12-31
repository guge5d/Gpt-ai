// Stand-ins for APK-Workbench instrumentation contracts. Do NOT copy into the real project.
package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig

fun interface SystemApiObservationListener {
    fun onObserved(record: SystemApiCallRecord)
}

interface SystemApiInstrumentationBackend {
    val backendId: String
    fun hasActiveHooks(): Boolean = false
    fun capabilities(): List<SandboxCapability>
    fun install(config: SandboxSessionConfig, listener: SystemApiObservationListener): Result<Unit>
    fun uninstall(): Result<Unit>
}

object SystemApiClassifier {
    fun classifyJavaClass(className: String, codeSource: String? = null): ApiProvider =
        if (className.startsWith("android.") || className.startsWith("java."))
            ApiProvider(ApiProviderKind.ANDROID_FRAMEWORK, "Android", codeSource)
        else ApiProvider(ApiProviderKind.GUEST_BUNDLED, "App")
}

object SystemApiEventMapper {
    fun toRuntimeEvent(sessionId: String, packageName: String, record: SystemApiCallRecord) =
        dev.apkworkbench.runtime.model.RuntimeEvent(sessionId, packageName, "${record.className}#${record.methodName}")
}
