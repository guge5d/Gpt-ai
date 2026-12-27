package dev.apkworkbench.runtime.systemapi

/**
 * Identifies APIs that are supplied by the Android platform rather than
 * copied from the target APK. Classification is intentionally evidence-based:
 * package prefixes alone are not enough to claim that a library is a system
 * component.
 */
enum class ApiProviderKind {
    ANDROID_FRAMEWORK,
    ANDROID_RUNTIME,
    ANDROID_NATIVE_SYSTEM,
    GUEST_BUNDLED,
    THIRD_PARTY,
    UNKNOWN
}

data class ApiProvider(
    val kind: ApiProviderKind,
    val providerName: String,
    val platformVersion: String? = null,
    val libraryPath: String? = null,
    val note: String? = null
)

object SystemApiClassifier {
    private val frameworkPrefixes = listOf(
        "android.", "java.", "jdk.", "sun.", "dalvik.", "libcore."
    )
    private val nativeSystemNames = setOf(
        "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
        "libbinder.so", "libutils.so", "libbase.so", "libc++.so",
        "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libvulkan.so",
        "libOpenSLES.so", "libmediandk.so", "libjnigraphics.so"
    )

    fun classifyJavaClass(
        className: String,
        bootClassPath: Set<String> = emptySet(),
        codeSource: String? = null
    ): ApiProvider {
        val normalized = className.removeSuffix(";").replace('/', '.')
        if (normalized in bootClassPath) {
            return ApiProvider(ApiProviderKind.ANDROID_RUNTIME, "Android Boot Class Path",
                libraryPath = codeSource,
                note = "Class is present in the runtime boot class path supplied by the active engine.")
        }
        val source = codeSource?.lowercase().orEmpty()
        val systemCodeSource = listOf(
            "/system/framework/", "/system_ext/framework/", "/apex/",
            "/product/framework/", "/vendor/framework/"
        ).any { source.contains(it) }
        if (systemCodeSource) {
            return ApiProvider(ApiProviderKind.ANDROID_FRAMEWORK, "Android platform / runtime",
                libraryPath = codeSource,
                note = "Defining code source resolves to an Android platform location.")
        }
        val prefix = frameworkPrefixes.firstOrNull { normalized.startsWith(it) }
        return if (prefix != null) {
            ApiProvider(ApiProviderKind.ANDROID_FRAMEWORK, "Android platform / runtime",
                libraryPath = codeSource,
                note = "Platform-reserved namespace heuristic; capture defining class loader and code source.")
        } else {
            ApiProvider(ApiProviderKind.UNKNOWN, "Unresolved class provider",
                libraryPath = codeSource,
                note = "Do not assume this class is part of Android; resolve its defining class loader and code source.")
        }
    }

    fun classifyNativeLibrary(
        soname: String,
        mappedFromSystemPartition: Boolean? = null
    ): ApiProvider {
        val name = soname.substringAfterLast('/')
        if (mappedFromSystemPartition == true) {
            return ApiProvider(
                ApiProviderKind.ANDROID_NATIVE_SYSTEM,
                "Android native system library",
                libraryPath = soname,
                note = "The resolved mapping path was reported as an Android system partition path."
            )
        }
        if (mappedFromSystemPartition == false) {
            return ApiProvider(
                ApiProviderKind.GUEST_BUNDLED,
                "Guest/private native library",
                libraryPath = soname,
                note = "The resolved mapping is outside Android system partitions."
            )
        }
        return ApiProvider(
            ApiProviderKind.UNKNOWN,
            "Unresolved native library",
            libraryPath = soname,
            note = if (name in nativeSystemNames) {
                "Known platform SONAME only; do not classify as system until the resolved mapping path confirms it."
            } else {
                "Record the resolved canonical/mapped path and ELF build-id when available."
            }
        )
    }
}

/** Values are bounded and redacted before they enter the persistent event store. */
data class CapturedArgument(
    val index: Int,
    val declaredType: String,
    val value: String,
    val redacted: Boolean,
    val truncated: Boolean
)

data class SystemApiCallRecord(
    val className: String,
    val methodName: String,
    val methodDescriptor: String?,
    val provider: ApiProvider,
    val sequenceId: String? = null,
    val classLoaderId: String? = null,
    val codeSource: String? = null,
    val nativeSymbol: String? = null,
    val nativeAbi: String? = null,
    val elfBuildId: String? = null,
    val nativeErrno: Int? = null,
    val arguments: List<CapturedArgument>,
    val returnType: String?,
    val returnValue: String?,
    val durationNanos: Long?,
    val thrownType: String?,
    val thrownMessage: String?,
    val stackTrace: String?,
    val processId: Int?,
    val threadId: Long?,
    val timestampEpochMs: Long,
    val captureMode: String
)

/**
 * Generic serializer used by hook adapters. Hook adapters should pass safe
 * textual representations, never invoke arbitrary toString() on guest objects.
 */
object ArgumentCapturePolicy {
    private val sensitiveName = Regex(
        "(?i).*(password|passwd|token|secret|authorization|cookie|credential|private.?key|api.?key).*"
    )
    private val sensitiveType = setOf(
        "char[]", "byte[]:credential", "android.accounts.Account", "java.security.Key"
    )

    fun capture(
        index: Int,
        declaredType: String,
        parameterName: String?,
        safeValue: String?,
        maxChars: Int = 512
    ): CapturedArgument {
        val redacted = parameterName?.let(sensitiveName::matches) == true ||
            declaredType in sensitiveType
        val raw = when {
            redacted -> "<redacted>"
            safeValue == null -> "null"
            else -> safeValue
        }
        val limit = maxChars.coerceAtLeast(0)
        val truncated = raw.length > limit
        return CapturedArgument(
            index = index,
            declaredType = declaredType,
            value = if (truncated) raw.take(limit) + "…<truncated>" else raw,
            redacted = redacted,
            truncated = truncated
        )
    }
}
