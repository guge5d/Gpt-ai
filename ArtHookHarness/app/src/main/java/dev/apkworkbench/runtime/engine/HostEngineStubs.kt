// Stand-ins for APK-Workbench host types so this harness builds on its own.
// Do NOT copy this file into the real project.
package dev.apkworkbench.runtime.engine

enum class Availability { AVAILABLE, PARTIAL, UNAVAILABLE }

data class SandboxCapability(
    val id: String,
    val title: String,
    val availability: Availability,
    val limitation: String? = null
)

data class SandboxTarget(
    val sourceUri: String,
    val packageName: String,
    val apkSha256: String,
    val versionName: String?,
    val versionCode: Long
)

data class SandboxSessionConfig(val sessionId: String, val target: SandboxTarget)
