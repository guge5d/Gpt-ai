package dev.apkworkbench.runtime.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs

/**
 * Facts about the host process/device that an adapter must evaluate before
 * attempting to load a guest runtime. These values are observations, not a
 * guarantee that a virtualization engine supports this device.
 */
data class RuntimeHostProfile(
    val sdkInt: Int,
    val manufacturer: String,
    val model: String,
    val supportedAbis: List<String>,
    val is64BitProcess: Boolean,
    val processorCount: Int,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val appDataTotalBytes: Long,
    val appDataFreeBytes: Long
) {
    companion object {
        fun capture(context: Context): RuntimeHostProfile {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
            val stat = StatFs(context.noBackupFilesDir.absolutePath)
            return RuntimeHostProfile(
                sdkInt = Build.VERSION.SDK_INT,
                manufacturer = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                is64BitProcess = Process.is64Bit(),
                processorCount = Runtime.getRuntime().availableProcessors(),
                totalRamBytes = memory.totalMem,
                availableRamBytes = memory.availMem,
                appDataTotalBytes = stat.totalBytes,
                appDataFreeBytes = stat.availableBytes
            )
        }
    }
}

enum class AbiCompatibility { MATCH, NO_MATCH, UNKNOWN }

data class RuntimeCompatibilityAssessment(
    val abiCompatibility: AbiCompatibility,
    val matchingAbis: List<String>,
    val warnings: List<String>
)

/**
 * Compares guest native ABIs with the ABIs advertised by Android on the host.
 * This is deliberately conservative: it does not claim that an engine can
 * execute a guest ABI merely because the OS advertises it.
 */
object RuntimeCompatibility {
    fun assess(profile: RuntimeHostProfile, guestAbis: List<String>): RuntimeCompatibilityAssessment {
        val guest = guestAbis.map(String::trim).filter(String::isNotEmpty).distinct()
        val host = profile.supportedAbis.map(String::trim).filter(String::isNotEmpty).distinct()
        val matches = guest.filter { it in host }
        val compatibility = when {
            guest.isEmpty() || host.isEmpty() -> AbiCompatibility.UNKNOWN
            matches.isNotEmpty() -> AbiCompatibility.MATCH
            else -> AbiCompatibility.NO_MATCH
        }
        val warnings = buildList {
            if (guest.isEmpty()) add("目标 APK 未声明可识别的 native ABI；不能据此推断其不含 native 代码。")
            if (host.isEmpty()) add("系统未返回 supportedAbis，无法判断 native ABI 兼容性。")
            if (compatibility == AbiCompatibility.NO_MATCH) {
                add("目标 APK 的 native ABI 与系统公开 ABI 列表无交集。")
            }
            if (!profile.is64BitProcess) {
                add("当前 Workbench 进程为 32 位；64 位虚拟化引擎或 guest 可能无法加载。")
            }
            if (profile.sdkInt < 26) {
                add("系统 API 低于当前 Workbench 最低支持版本。")
            }
            if (profile.availableRamBytes in 1 until (512L * 1024L * 1024L)) {
                add("当前可用内存低于 512 MiB，启动虚拟化 guest 可能不稳定。")
            }
        }
        return RuntimeCompatibilityAssessment(compatibility, matches, warnings)
    }
}
