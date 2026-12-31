package dev.apkworkbench.runtime.systemapi

import java.io.File
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.util.UUID

/** Metadata resolved by the ART hook installer before the target method is hooked. */
data class ArtMethodMetadata(
    val method: Executable,
    val provider: ApiProvider,
    val classLoaderId: String?,
    val codeSource: String?
)

/**
 * Marks the current thread as running telemetry code. A hooked method reached from
 * the recorder itself must go straight to the original, otherwise it recurses until
 * StackOverflowError. Guest calls made by the original method are still recorded.
 */
internal object HookReentrancy {
    private val flag = ThreadLocal<Boolean>()

    fun active(): Boolean = flag.get() == true

    inline fun <T> guarded(block: () -> T): T {
        val previous = flag.get()
        flag.set(true)
        try {
            return block()
        } finally {
            flag.set(previous)
        }
    }
}

/**
 * Host code wraps its own I/O (event database, report export, logs) in [untraced] so it
 * does not show up as guest behaviour. Applies to the calling thread only.
 */
object ArtTrace {
    fun <T> untraced(block: () -> T): T = HookReentrancy.guarded(block)
}

fun interface OriginalMethodInvoker {
    @Throws(Throwable::class)
    fun invoke(arguments: Array<Any?>): Any?
}

/**
 * Runs around an LSPlant-style callback. It records one observation and always
 * preserves the original method's return value or thrown exception.
 *
 * It intentionally never calls toString() on arbitrary guest objects.
 */
class ArtMethodInvocationRecorder(
    private val listener: (SystemApiCallRecord) -> Unit,
    private val pidProvider: () -> Int = { -1 },
    private val maxValueChars: Int = 512,
    private val maxStackFrames: Int = 64
) {
    @Throws(Throwable::class)
    fun invoke(
        metadata: ArtMethodMetadata,
        arguments: Array<Any?>,
        original: OriginalMethodInvoker,
        /** `this` of an instance method. Never pass the object a constructor is still building. */
        receiver: Any? = null
    ): Any? {
        val method = metadata.method
        val started = System.nanoTime()
        var result: Any? = null
        var failure: Throwable? = null
        try {
            result = original.invoke(arguments)
            return result
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            // The entire telemetry path is best-effort. Reflection metadata, stack capture,
            // custom providers, or event construction must never replace the guest result
            // or the original exception thrown by the hooked method.
            HookReentrancy.guarded { runCatching {
                val elapsed = (System.nanoTime() - started).coerceAtLeast(0L)
                val params = method.parameters
                val sensitiveMethod = sensitiveMethodPattern.containsMatchIn(
                    "${method.declaringClass.name}#${method.name}"
                )
                val captured = arguments.mapIndexed { index, value ->
                    val parameter = params.getOrNull(index)
                    ArgumentCapturePolicy.capture(
                        index = index,
                        declaredType = parameter?.type?.typeName ?: "<unknown>",
                        parameterName = parameter?.takeIf { it.isNamePresent }?.name
                            ?: if (sensitiveMethod) "token" else null,
                        safeValue = safeValue(value),
                        maxChars = maxValueChars
                    )
                }
                val self = receiver?.let { describeKnown(it) }?.let {
                    ArgumentCapturePolicy.capture(-1, receiver.javaClass.typeName, "this", it, maxValueChars)
                }
                val returnClass = (method as? Method)?.returnType ?: Void.TYPE
                val name = if (method is Method) method.name else "<init>"
                val stack = Throwable().stackTrace
                    .asSequence()
                    .filterNot { it.className == ArtMethodInvocationRecorder::class.java.name }
                    .take(maxStackFrames.coerceAtLeast(0))
                    .joinToString("\n") { "at $it" }
                    .take(maxValueChars.coerceAtLeast(0) * maxStackFrames.coerceAtLeast(0))
                val thrown = failure
                val record = SystemApiCallRecord(
                    className = method.declaringClass.name,
                    methodName = name,
                    methodDescriptor = method.toJvmDescriptor(),
                    provider = metadata.provider,
                    sequenceId = UUID.randomUUID().toString(),
                    classLoaderId = metadata.classLoaderId,
                    codeSource = metadata.codeSource,
                    arguments = listOfNotNull(self) + captured,
                    returnType = returnClass.typeName,
                    returnValue = if (thrown == null) {
                        if (sensitiveMethod) "<redacted>" else safeValue(result)
                    } else null,
                    durationNanos = elapsed,
                    thrownType = thrown?.javaClass?.name,
                    thrownMessage = if (sensitiveMethod) null else thrown?.message?.take(maxValueChars.coerceAtLeast(0)),
                    stackTrace = stack,
                    processId = pidProvider().takeIf { it >= 0 },
                    threadId = Thread.currentThread().id,
                    timestampEpochMs = System.currentTimeMillis(),
                    captureMode = "art-method-hook"
                )
                runCatching { listener(record) }
            } }
        }
    }

    private val sensitiveMethodPattern = Regex(
        "(?i).*(password|passwd|token|secret|authorization|cookie|credential|private.?key|api.?key).*"
    )

    /**
     * Readable form for a few JDK types. Exact class checks only, so a guest subclass can
     * never get its own code run from inside the recorder. No call here resolves DNS.
     */
    private fun describeKnown(value: Any): String? = when {
        value.javaClass == File::class.java -> (value as File).path
        // Query and user-info are dropped: they routinely carry credentials.
        value.javaClass == URL::class.java -> (value as URL).let {
            "${it.protocol}://${it.host}${if (it.port >= 0) ":${it.port}" else ""}${it.path}"
        }
        value.javaClass == InetSocketAddress::class.java ->
            (value as InetSocketAddress).let { "${it.hostString}:${it.port}" }
        value.javaClass == Inet4Address::class.java || value.javaClass == Inet6Address::class.java ->
            (value as InetAddress).hostAddress
        value.javaClass == ProcessBuilder::class.java ->
            (value as ProcessBuilder).command().take(16).joinToString(" ")
        else -> null
    }

    private fun safeValue(value: Any?): String = when (value) {
        null -> "null"
        is String -> value
        is Char -> value.toString()
        is Boolean, is Byte, is Short, is Int, is Long, is Float, is Double -> value.toString()
        is Enum<*> -> "${value.javaClass.name}.${value.name}"
        is Class<*> -> "Class<${value.name}>"
        else -> describeKnown(value) ?: run {
            val type = value.javaClass
            if (type.isArray) {
                val length = java.lang.reflect.Array.getLength(value)
                "<array:${type.componentType?.typeName ?: "unknown"};length=$length>"
            } else {
                "<object:${type.name}>"
            }
        }
    }
}

private fun Executable.toJvmDescriptor(): String = buildString {
    append('(')
    parameterTypes.forEach { append(it.toJvmTypeDescriptor()) }
    append(')')
    append((this@toJvmDescriptor as? Method)?.returnType?.toJvmTypeDescriptor() ?: "V")
}

private fun Class<*>.toJvmTypeDescriptor(): String = when {
    this == java.lang.Void.TYPE -> "V"
    this == java.lang.Boolean.TYPE -> "Z"
    this == java.lang.Byte.TYPE -> "B"
    this == java.lang.Character.TYPE -> "C"
    this == java.lang.Short.TYPE -> "S"
    this == java.lang.Integer.TYPE -> "I"
    this == java.lang.Long.TYPE -> "J"
    this == java.lang.Float.TYPE -> "F"
    this == java.lang.Double.TYPE -> "D"
    isArray -> name.replace('.', '/')
    else -> "L${name.replace('.', '/')};"
}
