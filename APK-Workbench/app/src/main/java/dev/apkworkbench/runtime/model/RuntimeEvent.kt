package dev.apkworkbench.runtime.model

/**
 * A normalized observation emitted by a runtime collector.
 * Events are evidence, not conclusions. Coverage and confidence describe the
 * collector's actual observation boundary, not a claim of complete visibility.
 */
data class RuntimeEvent(
    val id: String,
    val sessionId: String,
    val timestampEpochMs: Long,
    val category: RuntimeEventCategory,
    val action: String,
    val packageName: String?,
    val processId: Int?,
    val threadId: Long?,
    val subject: String?,
    val attributes: Map<String, String> = emptyMap(),
    val collector: String,
    val coverage: ObservationCoverage,
    val confidence: ObservationConfidence,
    val note: String? = null
)

enum class RuntimeEventCategory {
    PROCESS, THREAD, JAVA_METHOD, REFLECTION, CLASS_LOADING, DEX_LOADING,
    NATIVE_LIBRARY, JNI, FILE, DNS, NETWORK, WEBVIEW, ANDROID_COMPONENT,
    PERMISSION, RESOURCE, EXCEPTION, SECURITY_POLICY, COLLECTOR_DIAGNOSTIC
}

enum class ObservationCoverage {
    DIRECT, PARTIAL, DERIVED, UNAVAILABLE
}

enum class ObservationConfidence {
    HIGH, MEDIUM, LOW, UNKNOWN
}
