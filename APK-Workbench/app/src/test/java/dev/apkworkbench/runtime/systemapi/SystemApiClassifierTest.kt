package dev.apkworkbench.runtime.systemapi

import org.junit.Assert.*
import org.junit.Test

class SystemApiClassifierTest {
    @Test fun classifiesAndroidFrameworkNamespaces() {
        assertEquals(ApiProviderKind.ANDROID_FRAMEWORK,
            SystemApiClassifier.classifyJavaClass("android.location.LocationManager").kind)
        assertEquals(ApiProviderKind.UNKNOWN,
            SystemApiClassifier.classifyJavaClass("com.example.shadow.android.Fake").kind)
    }

    @Test fun doesNotTreatGeneralJavaxOrOrgJsonNamespacesAsSystem() {
        assertEquals(ApiProviderKind.UNKNOWN,
            SystemApiClassifier.classifyJavaClass("org.json.JSONObject").kind)
        assertEquals(ApiProviderKind.UNKNOWN,
            SystemApiClassifier.classifyJavaClass("javax.inject.Provider").kind)
    }

    @Test fun recognizesPlatformCodeSource() {
        assertEquals(ApiProviderKind.ANDROID_FRAMEWORK,
            SystemApiClassifier.classifyJavaClass(
                "com.example.InternalApi", codeSource = "/system/framework/framework.jar"
            ).kind)
    }

    @Test fun prefersBootClassPathEvidence() {
        val provider = SystemApiClassifier.classifyJavaClass(
            "com.android.internal.SomeClass", setOf("com.android.internal.SomeClass")
        )
        assertEquals(ApiProviderKind.ANDROID_RUNTIME, provider.kind)
    }

    @Test fun classifiesKnownNativePlatformLibraries() {
        assertEquals(ApiProviderKind.ANDROID_NATIVE_SYSTEM,
            SystemApiClassifier.classifyNativeLibrary("/system/lib64/libc.so", true).kind)
    }

    @Test fun doesNotTrustSonameWithoutResolvedPath() {
        assertEquals(ApiProviderKind.UNKNOWN,
            SystemApiClassifier.classifyNativeLibrary("libc.so").kind)
    }

    @Test fun distinguishesPrivateNativeMapping() {
        assertEquals(ApiProviderKind.GUEST_BUNDLED,
            SystemApiClassifier.classifyNativeLibrary("/data/user/0/x/lib/libfoo.so", false).kind)
    }

    @Test fun redactsCredentialLikeArguments() {
        val arg = ArgumentCapturePolicy.capture(0, "java.lang.String", "accessToken", "secret-value")
        assertTrue(arg.redacted)
        assertEquals("<redacted>", arg.value)
    }

    @Test fun truncatesLargeArguments() {
        val arg = ArgumentCapturePolicy.capture(1, "java.lang.String", "payload", "x".repeat(1000), 32)
        assertTrue(arg.truncated)
        assertTrue(arg.value.length < 64)
    }
}
