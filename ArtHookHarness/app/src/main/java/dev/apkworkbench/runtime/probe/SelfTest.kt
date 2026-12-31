package dev.apkworkbench.runtime.probe

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxTarget
import dev.apkworkbench.runtime.systemapi.BehaviorCatalog
import dev.apkworkbench.runtime.systemapi.LsPlantArtHookBackend
import dev.apkworkbench.runtime.systemapi.SystemApiCallRecord
import dev.apkworkbench.runtime.systemapi.SystemApiObservationListener
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * In-process ART hook verification shared by the on-screen button and the device test.
 * [log] is called BEFORE each risky step so a native crash still shows where it happened.
 */
object SelfTest {
    private val int = Int::class.javaPrimitiveType!!
    private val config = SandboxSessionConfig(
        "selftest", SandboxTarget("probe://self", "dev.apkworkbench", "0".repeat(64), "probe", 1L)
    )

    /**
     * Separate from [run] so a crash here cannot hide the core result.
     * [apkPath] is this app's own APK, used as a harmless dex source for the class loaders.
     * Network use is loopback only.
     */
    fun runBehavior(workDir: File, apkPath: String, log: (String) -> Unit): Boolean {
        return try {
            log("STEP behaviour hooks: install")
            val targets = BehaviorCatalog.resolve()
            val backend = LsPlantArtHookBackend(bestEffort = true) { targets.map { it.member } }
            val events = CopyOnWriteArrayList<SystemApiCallRecord>()
            val installed = backend.install(config, SystemApiObservationListener { events.add(it) })
            if (installed.isFailure) {
                log("FAIL behaviour install: ${installed.exceptionOrNull()}")
                return false
            }
            log("INFO hooked ${targets.size - backend.skipped.size}/${targets.size}")
            backend.skipped.forEach { log("INFO skipped $it") }
            var restored = false
            try {
                triggerAll(workDir, apkPath, log)
            } finally {
                restored = backend.uninstall().isSuccess
            }
            var seen = 0
            targets.forEach { target ->
                val member = target.member
                val method = if (member is java.lang.reflect.Method) member.name else "<init>"
                val hits = events.filter { it.className == member.declaringClass.name && it.methodName == method }
                if (hits.isNotEmpty()) seen++
                val name = "${target.category} ${member.declaringClass.simpleName}#$method"
                log(
                    if (hits.isEmpty()) "MISS $name"
                    else "EVENT $name x${hits.size} " + hits.first().arguments.joinToString { it.value }.take(160)
                )
            }
            // Which callers are interceptable depends on AOT inlining, so a MISS is not a failure.
            log(
                if (restored) "RESULT: BEHAVIOR OK ($seen/${targets.size} entry points observed, ${events.size} events)"
                else "RESULT: unhook FAILED"
            )
            restored
        } catch (error: Throwable) {
            log("FAIL behaviour crashed: ${error.stackTraceToString()}")
            false
        }
    }

    /** Each trigger is isolated: one that is refused by the OS does not hide the others. */
    private fun triggerAll(workDir: File, apkPath: String, log: (String) -> Unit) {
        fun attempt(name: String, block: () -> Unit) {
            log("STEP trigger $name")
            runCatching(block).onFailure { log("INFO trigger $name threw $it") }
        }
        val dir = File(workDir, "behaviour-dir")
        val probe = File(workDir, "behaviour-probe.txt")
        val renamed = File(workDir, "behaviour-renamed.txt")
        val parent = javaClass.classLoader
        attempt("file") {
            dir.mkdir()
            java.io.FileOutputStream(probe, false).use { it.write(1) }
            java.io.RandomAccessFile(probe, "r").use { it.read() }
            java.io.FileInputStream(probe).use { check(it.read() == 1) { "file content changed" } }
            probe.renameTo(renamed)
            renamed.delete()
        }
        attempt("socket") {
            val loopback = java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            java.net.ServerSocket(0, 1, loopback).use { server ->
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(loopback, server.localPort), 2000) }
            }
        }
        // openConnection only builds the object; nothing is sent.
        attempt("url") { java.net.URL("http://127.0.0.1:9/probe?token=redact-me").openConnection() }
        attempt("dns") { java.net.InetAddress.getAllByName("localhost") }
        attempt("process") { ProcessBuilder("/system/bin/true").start().waitFor() }
        attempt("DexClassLoader") { dalvik.system.DexClassLoader(apkPath, workDir.path, null, parent) }
        attempt("PathClassLoader") { dalvik.system.PathClassLoader(apkPath, parent) }
        attempt("InMemoryDexClassLoader") {
            val dex = java.util.zip.ZipFile(apkPath).use { zip ->
                zip.getInputStream(zip.getEntry("classes.dex")).use { it.readBytes() }
            }
            dalvik.system.InMemoryDexClassLoader(java.nio.ByteBuffer.wrap(dex), parent)
        }
        dir.delete()
    }

    fun run(log: (String) -> Unit): Boolean {
        var failures = 0
        fun check(name: String, ok: Boolean) {
            if (!ok) failures++
            log((if (ok) "PASS " else "FAIL ") + name)
        }
        try {
            log("STEP load libarttrace.so / LSPlant init")
            val add = ArtHookStaticProbe::class.java.getDeclaredMethod("add", int, int)
            val echo = ArtHookStaticProbe::class.java.getDeclaredMethod("echo", String::class.java)
            val fail = ArtHookStaticProbe::class.java.getDeclaredMethod("throwIfNegative", int)
            val format = ArtHookInstanceProbe::class.java.getDeclaredMethod("format", int)
            val backend = LsPlantArtHookBackend { listOf(add, echo, fail, format) }
            val ready = backend.capabilities().single().availability != Availability.UNAVAILABLE
            check("LSPlant initialized", ready)
            if (!ready) return false

            val events = CopyOnWriteArrayList<SystemApiCallRecord>()
            val listener = SystemApiObservationListener { events.add(it) }

            log("STEP install 4 hooks")
            val installed = backend.install(config, listener)
            check("install ${installed.exceptionOrNull() ?: ""}", installed.isSuccess)
            if (installed.isFailure) return false

            log("STEP call hooked methods")
            check("static int result", ArtHookStaticProbe.add(3, 4) == 7)
            check("static String result", ArtHookStaticProbe.echo("v") == "probe:v")
            check("instance result", ArtHookInstanceProbe("t").format(9) == "t-9")
            val thrown = runCatching { ArtHookStaticProbe.throwIfNegative(-2) }.exceptionOrNull()
            check("original exception preserved", thrown is IllegalArgumentException && thrown.message == "probe-negative--2")
            check("4 events captured (got ${events.size})", events.size == 4)
            check("return value captured", events.any { it.methodName == "add" && it.returnValue == "7" })

            log("STEP 4 threads x 200 calls")
            events.clear()
            val wrong = java.util.concurrent.atomic.AtomicInteger()
            List(4) { thread { repeat(200) { i -> if (ArtHookStaticProbe.add(i, 1) != i + 1) wrong.incrementAndGet() } } }
                .forEach { it.join() }
            check("concurrent results (wrong=${wrong.get()}, events=${events.size})", wrong.get() == 0 && events.size == 800)

            log("STEP uninstall")
            check("uninstall", backend.uninstall().isSuccess)
            val count = events.size
            check("original restored", ArtHookStaticProbe.add(5, 6) == 11 && events.size == count)

            log("STEP 20 install/uninstall cycles")
            var cycles = 0
            repeat(20) {
                if (backend.install(config, listener).isSuccess && ArtHookStaticProbe.add(1, 1) == 2 &&
                    backend.uninstall().isSuccess) cycles++
            }
            check("cycles $cycles/20", cycles == 20)

            // Informational: AOT code may inline framework callers, so zero events is not a failure.
            log("STEP hook framework method java.io.File.exists")
            events.clear()
            val framework = LsPlantArtHookBackend { listOf(File::class.java.getDeclaredMethod("exists")) }
            val hooked = framework.install(config, listener)
            if (hooked.isSuccess) {
                File("/system").exists()
                log("INFO File.exists events=${events.size}")
                check("framework unhook", framework.uninstall().isSuccess)
            } else {
                log("INFO File.exists not hooked: ${hooked.exceptionOrNull()}")
            }
        } catch (error: Throwable) {
            failures++
            log("FAIL crashed: ${error.stackTraceToString()}")
        }
        log(if (failures == 0) "RESULT: ALL PASS" else "RESULT: $failures FAILED")
        return failures == 0
    }
}
