package dev.apkworkbench.runtime.systemapi

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.lang.reflect.Executable
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.URL
import java.nio.ByteBuffer

enum class BehaviorCategory { FILE, NETWORK, DNS, PROCESS, DYNAMIC_DEX }

data class BehaviorTarget(val category: BehaviorCategory, val member: Executable)

/**
 * A small, explicit list of Java entry points per behaviour. NOT complete coverage:
 * native syscalls, NIO channels, android.system.Os and native library loading are
 * not seen. System.loadLibrary is left out on purpose because it is caller-sensitive
 * and calling it through a reflective backup would change which loader is used.
 */
object BehaviorCatalog {
    /** Entries whose class or signature does not exist on this runtime are left out. */
    fun resolve(wanted: Set<BehaviorCategory> = BehaviorCategory.entries.toSet()): List<BehaviorTarget> {
        val out = mutableListOf<BehaviorTarget>()
        fun add(category: BehaviorCategory, lookup: () -> Executable) {
            if (category in wanted) runCatching(lookup).onSuccess { out += BehaviorTarget(category, it) }
        }
        val string = String::class.java
        val loader = ClassLoader::class.java

        add(BehaviorCategory.FILE) { FileInputStream::class.java.getDeclaredConstructor(File::class.java) }
        add(BehaviorCategory.FILE) {
            FileOutputStream::class.java.getDeclaredConstructor(File::class.java, Boolean::class.javaPrimitiveType)
        }
        add(BehaviorCategory.FILE) { RandomAccessFile::class.java.getDeclaredConstructor(File::class.java, string) }
        add(BehaviorCategory.FILE) { File::class.java.getDeclaredMethod("delete") }
        add(BehaviorCategory.FILE) { File::class.java.getDeclaredMethod("renameTo", File::class.java) }
        add(BehaviorCategory.FILE) { File::class.java.getDeclaredMethod("mkdir") }
        add(BehaviorCategory.NETWORK) {
            Socket::class.java.getDeclaredMethod("connect", SocketAddress::class.java, Int::class.javaPrimitiveType)
        }
        add(BehaviorCategory.NETWORK) { URL::class.java.getDeclaredMethod("openConnection") }
        add(BehaviorCategory.DNS) { InetAddress::class.java.getDeclaredMethod("getAllByName", string) }
        add(BehaviorCategory.PROCESS) { ProcessBuilder::class.java.getDeclaredMethod("start") }
        add(BehaviorCategory.DYNAMIC_DEX) {
            Class.forName("dalvik.system.DexClassLoader").getDeclaredConstructor(string, string, string, loader)
        }
        add(BehaviorCategory.DYNAMIC_DEX) {
            Class.forName("dalvik.system.PathClassLoader").getDeclaredConstructor(string, loader)
        }
        add(BehaviorCategory.DYNAMIC_DEX) {
            Class.forName("dalvik.system.InMemoryDexClassLoader")
                .getDeclaredConstructor(ByteBuffer::class.java, loader)
        }
        return out
    }
}
