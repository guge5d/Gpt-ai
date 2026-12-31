package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.model.ObservationConfidence
import dev.apkworkbench.runtime.model.ObservationCoverage
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Converts a hook observation into the existing session event stream. */
object SystemApiEventMapper {
    fun toRuntimeEvent(sessionId: String, packageName: String, record: SystemApiCallRecord): RuntimeEvent {
        val args = JSONArray()
        record.arguments.forEach { arg ->
            args.put(
                JSONObject()
                    .put("index", arg.index)
                    .put("declaredType", arg.declaredType)
                    .put("value", arg.value)
                    .put("redacted", arg.redacted)
                    .put("truncated", arg.truncated)
            )
        }
        val attributes = linkedMapOf(
            "sequenceId" to (record.sequenceId ?: ""),
            "classLoaderId" to (record.classLoaderId ?: ""),
            "codeSource" to (record.codeSource ?: ""),
            "nativeSymbol" to (record.nativeSymbol ?: ""),
            "nativeAbi" to (record.nativeAbi ?: ""),
            "elfBuildId" to (record.elfBuildId ?: ""),
            "nativeErrno" to (record.nativeErrno?.toString() ?: ""),
            "providerKind" to record.provider.kind.name,
            "providerName" to record.provider.providerName,
            "className" to record.className,
            "methodName" to record.methodName,
            "methodDescriptor" to (record.methodDescriptor ?: ""),
            "arguments" to args.toString(),
            "returnType" to (record.returnType ?: ""),
            "returnValue" to (record.returnValue ?: ""),
            "durationNanos" to (record.durationNanos?.toString() ?: ""),
            "thrownType" to (record.thrownType ?: ""),
            "thrownMessage" to (record.thrownMessage ?: ""),
            "stackTrace" to (record.stackTrace ?: ""),
            "captureMode" to record.captureMode,
            "platformVersion" to (record.provider.platformVersion ?: ""),
            "libraryPath" to (record.provider.libraryPath ?: "")
        )
        return RuntimeEvent(
            id = "system-api-${UUID.randomUUID()}",
            sessionId = sessionId,
            timestampEpochMs = record.timestampEpochMs,
            category = when (record.provider.kind) {
                ApiProviderKind.ANDROID_NATIVE_SYSTEM -> RuntimeEventCategory.NATIVE_LIBRARY
                else -> RuntimeEventCategory.JAVA_METHOD
            },
            action = "system_api_call",
            packageName = packageName,
            processId = record.processId,
            threadId = record.threadId,
            subject = "${record.className}#${record.methodName}",
            attributes = attributes,
            collector = "system-api-tracer",
            coverage = ObservationCoverage.PARTIAL,
            confidence = ObservationConfidence.MEDIUM,
            note = record.provider.note
        )
    }
}
