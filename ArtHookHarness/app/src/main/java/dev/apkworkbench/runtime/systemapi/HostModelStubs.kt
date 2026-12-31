package dev.apkworkbench.runtime.systemapi

enum class ApiProviderKind { ANDROID_FRAMEWORK, ANDROID_RUNTIME, ANDROID_NATIVE_SYSTEM, GUEST_BUNDLED, THIRD_PARTY, UNKNOWN }
data class ApiProvider(val kind: ApiProviderKind, val providerName: String, val platformVersion: String? = null, val libraryPath: String? = null, val note: String? = null)
data class CapturedArgument(val index: Int, val declaredType: String, val value: String, val redacted: Boolean, val truncated: Boolean)
data class SystemApiCallRecord(val className: String, val methodName: String, val methodDescriptor: String?, val provider: ApiProvider, val sequenceId: String? = null, val classLoaderId: String? = null, val codeSource: String? = null, val nativeSymbol: String? = null, val nativeAbi: String? = null, val elfBuildId: String? = null, val nativeErrno: Int? = null, val arguments: List<CapturedArgument>, val returnType: String?, val returnValue: String?, val durationNanos: Long?, val thrownType: String?, val thrownMessage: String?, val stackTrace: String?, val processId: Int?, val threadId: Long?, val timestampEpochMs: Long, val captureMode: String)
object ArgumentCapturePolicy {
    fun capture(index: Int, declaredType: String, parameterName: String?, safeValue: String?, maxChars: Int = 512): CapturedArgument {
        val redacted = parameterName?.contains("password", ignoreCase = true) == true || parameterName?.contains("token", ignoreCase = true) == true
        val raw = if (redacted) "<redacted>" else safeValue ?: "null"
        return CapturedArgument(index, declaredType, raw.take(maxChars), redacted, raw.length > maxChars)
    }
}
