package dev.apkworkbench.runtime.probe

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxTarget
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
