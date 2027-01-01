package dev.apkworkbench.runtime.importer

/** Static capability hints extracted from the imported APK; these are not runtime observations. */
data class ApkCapabilityProfile(
    val fileSizeBytes: Long,
    val minSdkVersion: Int?,
    val targetSdkVersion: Int?,
    val requestedPermissions: List<String>,
    val activityCount: Int,
    val serviceCount: Int,
    val receiverCount: Int,
    val providerCount: Int,
    val dexCount: Int,
    val nativeLibraries: List<String>
) {
    val hasInternetPermission: Boolean
        get() = "android.permission.INTERNET" in requestedPermissions

    val hasLocationPermission: Boolean
        get() = requestedPermissions.any {
            it == "android.permission.ACCESS_FINE_LOCATION" ||
                it == "android.permission.ACCESS_COARSE_LOCATION" ||
                it == "android.permission.ACCESS_BACKGROUND_LOCATION"
        }

    val hasCameraPermission: Boolean
        get() = "android.permission.CAMERA" in requestedPermissions

    val hasMicrophonePermission: Boolean
        get() = "android.permission.RECORD_AUDIO" in requestedPermissions

    val hasOverlayPermission: Boolean
        get() = "android.permission.SYSTEM_ALERT_WINDOW" in requestedPermissions

    fun summary(): String = buildString {
        appendLine("APK 体积：${fileSizeBytes / (1024.0 * 1024.0)} MiB")
        appendLine("SDK：min ${minSdkVersion ?: "未知"} · target ${targetSdkVersion ?: "未知"}")
        appendLine("组件：Activity $activityCount · Service $serviceCount · Receiver $receiverCount · Provider $providerCount")
        appendLine("DEX：$dexCount · Native ABI：${nativeLibraries.distinct().joinToString().ifBlank { "未发现 .so" }}")
        appendLine("静态权限提示：网络 ${yesNo(hasInternetPermission)} · 定位 ${yesNo(hasLocationPermission)} · 相机 ${yesNo(hasCameraPermission)} · 麦克风 ${yesNo(hasMicrophonePermission)} · 悬浮窗 ${yesNo(hasOverlayPermission)}")
        append("以上为安装包静态声明，不代表运行时实际调用或授权状态。")
    }

    private fun yesNo(value: Boolean) = if (value) "声明" else "未声明"
}
