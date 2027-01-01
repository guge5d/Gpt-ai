package dev.webforge.studio

/** Thread-safe cooperative controls for a blocking archive worker. */
class ArchiveTaskControl {
    private val monitor = Object()
    @Volatile private var cancelled = false
    @Volatile private var paused = false
    @Volatile private var workDirectory: java.io.File? = null
    @Volatile private var activeCancel: (() -> Unit)? = null

    fun pause() = synchronized(monitor) { if (!cancelled) { paused = true; monitor.notifyAll() } }
    fun resume() = synchronized(monitor) { paused = false; monitor.notifyAll() }
    fun cancel() {
        val cancelAction = synchronized(monitor) {
            cancelled = true
            paused = false
            monitor.notifyAll()
            activeCancel
        }
        cancelAction?.invoke()
    }
    fun isPaused(): Boolean = paused
    fun isCancelled(): Boolean = cancelled
    internal fun registerWorkDirectory(directory: java.io.File) { workDirectory = directory }
    internal fun registerActiveCancel(action: (() -> Unit)?) { activeCancel = action }
    internal fun cleanupWorkDirectory() { workDirectory?.deleteRecursively(); workDirectory = null }
    internal fun clearWorkDirectory() { workDirectory = null }

    @Throws(InterruptedException::class)
    fun awaitIfPaused() {
        synchronized(monitor) {
            while (paused && !cancelled) monitor.wait()
            if (cancelled) throw InterruptedException("归档任务已取消")
        }
    }
}
