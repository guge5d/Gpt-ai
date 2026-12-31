// Stand-in for the APK-Workbench event model. Do NOT copy into the real project.
package dev.apkworkbench.runtime.model

data class RuntimeEvent(val sessionId: String, val packageName: String, val summary: String)
