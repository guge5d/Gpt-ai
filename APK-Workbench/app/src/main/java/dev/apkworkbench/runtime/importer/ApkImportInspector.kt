package dev.apkworkbench.runtime.importer

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.apkworkbench.runtime.engine.SandboxTarget
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

data class ApkImportResult(
    val target: SandboxTarget,
    val localApk: File,
    val fileSizeBytes: Long,
    val signerCertificatesSha256: List<String>,
    val capabilityProfile: ApkCapabilityProfile
)

/** Copies a user-selected APK into app-private staging and inspects identity. Never executes it. */
class ApkImportInspector(private val context: Context) {
    fun import(uri: Uri, maxBytes: Long = 512L * 1024L * 1024L): Result<ApkImportResult> = runCatching {
        require(maxBytes in 1L..(2L * 1024L * 1024L * 1024L)) { "Invalid APK import limit" }
        require(uri.scheme == "content" || uri.scheme == "file") { "Unsupported APK URI scheme" }
        val staging = File(context.noBackupFilesDir, "apk-staging").apply { mkdirs() }
        val destination = File.createTempFile("import-", ".apk", staging)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Unable to open selected APK")
            input.use { source ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= maxBytes) { "APK exceeds import limit" }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(destination.length() > 0L) { "Selected APK is empty" }
            val info = readPackageInfo(destination) ?: error("Selected file is not a readable APK")
            val packageName = info.packageName ?: error("APK package name is missing")
            val appInfo = info.applicationInfo ?: error("APK application info is missing")
            val versionCode = if (Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            val target = SandboxTarget(
                sourceUri = uri.toString(),
                packageName = packageName,
                apkSha256 = sha256(destination),
                versionName = info.versionName,
                versionCode = versionCode,
                supportedAbis = readSupportedAbis(destination),
                privateApkPath = destination.absolutePath
            )
            val profile = capabilityProfile(destination, info)
            ApkImportResult(target, destination, destination.length(), signerDigests(info), profile)
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun readPackageInfo(apk: File): PackageInfo? {
        val signingFlag = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
            PackageManager.GET_META_DATA or signingFlag
        return context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
    }

    @Suppress("DEPRECATION")
    private fun signerDigests(info: PackageInfo): List<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures?.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        } ?: emptyList()
    }

    private fun capabilityProfile(apk: File, info: PackageInfo): ApkCapabilityProfile {
        val dexCount: Int
        val nativeLibraries: List<String>
        ZipFile(apk).use { zip ->
            val names = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
            dexCount = names.count { it.matches(Regex("classes(\\\\d*)?\\\\.dex")) }
            nativeLibraries = names.filter { it.startsWith("lib/") && it.endsWith(".so", true) }.sorted()
        }
        val appInfo = info.applicationInfo
        return ApkCapabilityProfile(
            fileSizeBytes = apk.length(),
            minSdkVersion = appInfo?.minSdkVersion,
            targetSdkVersion = appInfo?.targetSdkVersion,
            requestedPermissions = info.requestedPermissions?.toList().orEmpty(),
            activityCount = info.activities?.size ?: 0,
            serviceCount = info.services?.size ?: 0,
            receiverCount = info.receivers?.size ?: 0,
            providerCount = info.providers?.size ?: 0,
            dexCount = dexCount,
            nativeLibraries = nativeLibraries
        )
    }

    private fun readSupportedAbis(apk: File): List<String> {
        val abis = linkedSetOf<String>()
        ZipFile(apk).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (name.startsWith("lib/")) {
                    val parts = name.split('/')
                    if (parts.size >= 3 && parts[2].endsWith(".so")) abis += parts[1]
                }
            }
        }
        return abis.toList()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}