package dev.apkworkbench.runtime.systemapi

import dev.apkworkbench.runtime.engine.Availability
import dev.apkworkbench.runtime.engine.SandboxCapability
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.systemapi.ApiProvider
import dev.apkworkbench.runtime.systemapi.ApiProviderKind
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPlant-backed, in-process ART hook adapter.
 *
 * This backend hooks only methods explicitly supplied by [methodPlan]. It does not
 * inject into another process or discover every framework call automatically.
 * Native capability is advertised only after JNI_OnLoad successfully initialized LSPlant.
 */
class LsPlantArtHookBackend(
    /** true: keep the hooks that install and list the rest in [skipped]; false: all or nothing. */
    private val bestEffort: Boolean = false,
    private val methodPlan: (SandboxSessionConfig) -> List<Executable>
) : SystemApiInstrumentationBackend {
    override val backendId: String = "lsplant-art-in-process"

    /** True while one or more ART hooks may still be installed. */
    override fun hasActiveHooks(): Boolean = active.isNotEmpty()

    private val initialized = AtomicBoolean(false)
    private val active = ConcurrentHashMap<Executable, HookBinding>()
    /** Targets the last best-effort install could not hook, with the reason. */
    @Volatile var skipped: List<String> = emptyList()
        private set

    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("arttrace")
        true
    }.getOrDefault(false)

    init {
        // A missing/incompatible .so must degrade to UNAVAILABLE, not poison
        // class initialization with ExceptionInInitializerError.
        initialized.set(libraryLoaded && runCatching { nativeIsInitialized() }.getOrDefault(false))
    }

    override fun capabilities(): List<SandboxCapability> = listOf(
        SandboxCapability(
            id = "java-method-hooks",
            title = "ART Java method hooks (in-process, explicit method plan)",
            availability = if (initialized.get()) Availability.PARTIAL else Availability.UNAVAILABLE,
            limitation = if (initialized.get())
                "Only explicitly planned methods in this process; guest process injection is not provided."
            else "Native LSPlant initialization is unavailable or failed."
        )
    )

    @Synchronized
    override fun install(config: SandboxSessionConfig, listener: SystemApiObservationListener): Result<Unit> = runCatching {
        check(initialized.get()) { "LSPlant native backend is not initialized" }
        check(active.isEmpty()) { "ART hooks are already installed" }
        val callback: (SystemApiCallRecord) -> Unit = { record -> listener.onObserved(record) }
        val methods = methodPlan(config).distinct()
        methods.forEach {
            require(it.declaringClass.name !in unhookableClasses) {
                "${it.declaringClass.name} is used by the hook dispatcher itself and cannot be hooked"
            }
        }
        require(methods.isNotEmpty()) { "No methods were selected for the ART hook proof of concept" }
        val failed = mutableListOf<String>()
        try {
            methods.forEach { method -> try {
                val hooker = RecordingHooker(method, callback)
                val callbackMethod = RecordingHooker::class.java
                    .getDeclaredMethod("dispatch", Array<Any?>::class.java)
                    .apply { isAccessible = true }
                val backup = nativeHook(method, hooker, callbackMethod)
                    ?: error("LSPlant Hook returned null for ${method.declaringClass.name}#${method.name}")
                backup.isAccessible = true
                hooker.setBackup(backup)
                active[method] = HookBinding(method, hooker)
            } catch (failure: Throwable) {
                if (!bestEffort) throw failure
                failed += "${method.declaringClass.name}#${method.name}: ${failure.message}"
            } }
            skipped = failed
            check(active.isNotEmpty()) { "No hook could be installed: ${failed.joinToString()}" }
        } catch (failure: Throwable) {
            val rollbackFailures = uninstallAll()
            if (rollbackFailures.isNotEmpty()) {
                failure.addSuppressed(
                    IllegalStateException("Hook rollback incomplete: ${rollbackFailures.joinToString()}")
                )
            }
            throw failure
        }
    }

    @Synchronized
    override fun uninstall(): Result<Unit> = runCatching {
        val failures = mutableListOf<String>()
        active.keys.toList().forEach { method ->
            val ok = runCatching { nativeUnhook(method) }.getOrDefault(false)
            if (!ok) failures += "${method.declaringClass.name}#${method.name}"
            else active.remove(method)
        }
        check(failures.isEmpty()) { "Failed to unhook: ${failures.joinToString()}" }
    }

    private fun uninstallAll(): List<String> {
        val failures = mutableListOf<String>()
        active.keys.toList().forEach { method ->
            val removed = runCatching { nativeUnhook(method) }.getOrDefault(false)
            if (removed) active.remove(method)
            else failures += "${method.declaringClass.name}#${method.name}"
        }
        return failures
    }

    private data class HookBinding(val method: Executable, val hooker: RecordingHooker)

    // Must not be private: the LSPHooker_ class LSPlant generates at runtime calls
    // dispatch() directly and gets IllegalAccessError on a private class.
    internal inner class RecordingHooker(
        private val target: Executable,
        private val onRecord: (SystemApiCallRecord) -> Unit
    ) {
        @Volatile private var backup: Method? = null
        private val backupReady = CountDownLatch(1)

        fun setBackup(method: Method) {
            backup = method
            backupReady.countDown()
        }

        @Suppress("unused")
        fun dispatch(args: Array<Any?>): Any? {
            // Another app thread can enter the just-installed hook before
            // nativeHook() returns to the installer. Wait for the backup method
            // rather than timing out and changing the target method's behavior.
            var interrupted = false
            while (backupReady.count > 0L) {
                try {
                    backupReady.await()
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
            val original = checkNotNull(backup) { "LSPlant backup method is not ready" }
            if (HookReentrancy.active()) return callOriginal(original, args)
            val isStatic = java.lang.reflect.Modifier.isStatic(target.modifiers)
            val (receiver, parameters, metadata) = HookReentrancy.guarded {
                Triple(
                    if (isStatic) null else args.firstOrNull(),
                    if (isStatic) args else args.copyOfRange(1, args.size),
                    resolveMetadata()
                )
            }
            // A constructor's receiver is not initialised yet, so it is never inspected.
            val observed = if (target is Method) receiver else null
            return ArtMethodInvocationRecorder(onRecord).invoke(metadata, parameters, { safeArgs ->
                invokeUnwrapped(original, receiver, safeArgs)
            }, observed)
        }

        private fun callOriginal(original: Method, args: Array<Any?>): Any? =
            if (java.lang.reflect.Modifier.isStatic(target.modifiers)) invokeUnwrapped(original, null, args)
            else invokeUnwrapped(original, args[0], args.copyOfRange(1, args.size))

        private fun invokeUnwrapped(original: Method, receiver: Any?, args: Array<Any?>): Any? = try {
            original.invoke(receiver, *args)
        } catch (wrapped: InvocationTargetException) {
            throw (wrapped.targetException ?: wrapped)
        }

        private fun resolveMetadata(): ArtMethodMetadata = runCatching {
            val source = target.declaringClass.protectionDomain?.codeSource?.location?.toString()
            ArtMethodMetadata(
                method = target,
                provider = SystemApiClassifier.classifyJavaClass(target.declaringClass.name, codeSource = source),
                classLoaderId = target.declaringClass.classLoader?.let {
                    "${it.javaClass.name}@${System.identityHashCode(it).toString(16)}"
                },
                codeSource = source
            )
        }.getOrElse {
            ArtMethodMetadata(
                method = target,
                provider = ApiProvider(ApiProviderKind.UNKNOWN, "Unresolved provider", note = "Metadata lookup failed"),
                classLoaderId = null,
                codeSource = null
            )
        }
    }

    private companion object {
        val unhookableClasses = setOf(
            "java.lang.ThreadLocal",
            "java.lang.reflect.Method",
            "java.util.concurrent.CountDownLatch"
        )
    }

    private external fun nativeIsInitialized(): Boolean
    private external fun nativeHook(target: Executable, hooker: Any, callback: Method): Method?
    private external fun nativeUnhook(target: Executable): Boolean

}
