package dev.apkworkbench.runtime.engine

/** User-controlled capture plan. Unsupported channels remain visible but cannot be started. */
data class RuntimeCaptureSelection(
    val appLifecycle: Boolean = true,
    val uidNetworkStats: Boolean = true,
    val offlineLogcatImport: Boolean = true,
    val offlinePcapImport: Boolean = true,
    val guestScreenFrames: Boolean = false,
    val javaMethodCalls: Boolean = false,
    val nativeCalls: Boolean = false,
    val fileOperations: Boolean = false
)

data class LiveViewDecision(
    val allowedByDevicePolicy: Boolean,
    val isLargeScreen: Boolean,
    val reason: String
)

object LiveViewPolicy {
    const val LARGE_SCREEN_MIN_WIDTH_DP = 600
    const val MOBILE_APK_SIZE_LIMIT_BYTES = 100L * 1024L * 1024L

    fun evaluate(
        apkSizeBytes: Long,
        smallestScreenWidthDp: Int,
        guestDisplayAdapterAvailable: Boolean
    ): LiveViewDecision {
        val largeScreen = smallestScreenWidthDp >= LARGE_SCREEN_MIN_WIDTH_DP
        if (!largeScreen && apkSizeBytes > MOBILE_APK_SIZE_LIMIT_BYTES) {
            return LiveViewDecision(
                allowedByDevicePolicy = false,
                isLargeScreen = false,
                reason = "手机/小屏设备已拦截实时画面：APK 大于 100 MiB。日志、网络元数据等非画面采集不受此限制。"
            )
        }
        if (!guestDisplayAdapterAvailable) {
            return LiveViewDecision(
                allowedByDevicePolicy = false,
                isLargeScreen = largeScreen,
                reason = if (largeScreen) {
                    "大屏尺寸策略通过；当前版本尚未接入可执行 Guest 的虚拟显示适配器，不能显示真实运行画面。"
                } else {
                    "APK 大小策略通过；当前版本尚未接入可执行 Guest 的虚拟显示适配器，不能显示真实运行画面。"
                }
            )
        }
        return LiveViewDecision(true, largeScreen, "设备策略与 Guest 显示能力均通过。")
    }
}
