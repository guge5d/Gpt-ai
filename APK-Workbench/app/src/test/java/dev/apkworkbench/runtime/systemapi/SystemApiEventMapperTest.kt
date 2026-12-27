package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.model.RuntimeEventCategory
import org.junit.Assert.*
import org.junit.Test

class SystemApiEventMapperTest {
    @Test fun mapsMethodSignatureAndOrderedArgumentsIntoEvent() {
        val record = SystemApiCallRecord(
            className = "android.location.LocationManager",
            methodName = "getLastKnownLocation",
            methodDescriptor = "(Ljava/lang/String;)Landroid/location/Location;",
            provider = ApiProvider(ApiProviderKind.ANDROID_FRAMEWORK, "Android platform"),
            arguments = listOf(ArgumentCapturePolicy.capture(0, "java.lang.String", "provider", "gps")),
            returnType = "android.location.Location",
            returnValue = "Location{lat=...,lon=...}",
            durationNanos = 1200,
            thrownType = null,
            thrownMessage = null,
            stackTrace = "at sample.Main.run(Main.kt:1)",
            processId = 123,
            threadId = 456,
            timestampEpochMs = 1000,
            captureMode = "java-hook"
        )
        val event = SystemApiEventMapper.toRuntimeEvent("session", "sample.app", record)
        assertEquals(RuntimeEventCategory.JAVA_METHOD, event.category)
        assertEquals("android.location.LocationManager#getLastKnownLocation", event.subject)
        assertTrue(event.attributes.getValue("methodDescriptor").contains("Location"))
        assertTrue(event.attributes.getValue("arguments").contains("\"gps\""))
    }
}
