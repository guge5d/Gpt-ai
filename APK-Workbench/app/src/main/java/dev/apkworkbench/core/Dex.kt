package dev.apkworkbench.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A code location that references a target (API method or string). */
data class Xref(val target: String, val caller: String)

/**
 * Read-only DEX parser: string pool, method table and a linear walk of every
 * code item collecting invoke-* and const-string references. Nothing is executed.
 */
class Dex(private val bytes: ByteArray) {
    private val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val strings: List<String>
    private val typeIds: IntArray
    val classNames: List<String>
    private val methodCount: Int
    private val methodOff: Int
    var skippedMethods = 0
        private set

    init {
        require(bytes.size >= 112 && bytes[0] == 'd'.code.toByte() && bytes[1] == 'e'.code.toByte() && bytes[2] == 'x'.code.toByte()) { "无效 DEX" }
        val stringCount = table(0x38, 0x3c, 4)
        val stringOff = buf.getInt(0x3c)
        strings = List(stringCount) { readString(buf.getInt(stringOff + it * 4)) }
        val typeCount = table(0x40, 0x44, 4)
        val typeOff = buf.getInt(0x44)
        typeIds = IntArray(typeCount) { buf.getInt(typeOff + it * 4) }
        methodCount = table(0x58, 0x5c, 8)
        methodOff = buf.getInt(0x5c)
        val classCount = table(0x60, 0x64, 32)
        val classOff = buf.getInt(0x64)
        classNames = List(classCount) { javaName(typeName(buf.getInt(classOff + it * 32))) }
    }

    private fun table(countAt: Int, offAt: Int, width: Int): Int {
        val count = buf.getInt(countAt)
        val off = buf.getInt(offAt)
        require(count >= 0 && off >= 0 && off.toLong() + count.toLong() * width <= bytes.size) { "DEX 索引表越界" }
        return count
    }

    private class Cursor(val b: ByteArray, var p: Int) {
        fun uleb(): Int {
            var r = 0
            var shift = 0
            while (shift < 35) {
                val c = b[p++].toInt()
                r = r or ((c and 0x7f) shl shift)
                if (c and 0x80 == 0) break
                shift += 7
            }
            return r
        }
    }

    private fun readString(off: Int): String = runCatching {
        val c = Cursor(bytes, off)
        val len = c.uleb()
        val out = StringBuilder(minOf(len, 4096))
        var p = c.p
        while (p < bytes.size && bytes[p] != 0.toByte()) {
            val a = bytes[p++].toInt() and 0xff
            out.append(
                when {
                    a < 0x80 -> a.toChar()
                    a and 0xe0 == 0xc0 -> (((a and 0x1f) shl 6) or (bytes[p++].toInt() and 0x3f)).toChar()
                    else -> {
                        val x = bytes[p++].toInt() and 0x3f
                        val y = bytes[p++].toInt() and 0x3f
                        (((a and 0x0f) shl 12) or (x shl 6) or y).toChar()
                    }
                }
            )
        }
        out.toString()
    }.getOrDefault("")

    private fun typeName(i: Int) = typeIds.getOrNull(i)?.let { strings.getOrNull(it) } ?: "?"
    private fun javaName(d: String) = d.trimStart('[').removePrefix("L").removeSuffix(";").replace('/', '.')

    /** "java.class.name.method" */
    private fun methodName(i: Int): String {
        if (i < 0 || i >= methodCount) return "?"
        val at = methodOff + i * 8
        val cls = buf.getShort(at).toInt() and 0xffff
        return javaName(typeName(cls)) + "." + (strings.getOrNull(buf.getInt(at + 4)) ?: "?")
    }

    /**
     * Walks all methods. [wantMethod] filters invoke targets; [wantString] filters const-strings.
     * The callbacks receive (target, caller).
     */
    fun scan(wantMethod: (String) -> Boolean, wantString: (String) -> Boolean, onCall: (Xref) -> Unit, onString: (Xref) -> Unit) {
        val classCount = buf.getInt(0x60)
        val classOff = buf.getInt(0x64)
        val methodCache = arrayOfNulls<String>(methodCount)
        val methodWanted = ByteArray(methodCount)
        val stringWanted = ByteArray(strings.size)
        val seenCode = HashSet<Int>()
        for (i in 0 until classCount) {
            val dataOff = buf.getInt(classOff + i * 32 + 24)
            if (dataOff <= 0 || dataOff >= bytes.size) continue
            try {
                val c = Cursor(bytes, dataOff)
                val staticFields = c.uleb(); val instanceFields = c.uleb()
                val direct = c.uleb(); val virtual = c.uleb()
                repeat(staticFields + instanceFields) { c.uleb(); c.uleb() }
                var idx = 0
                for (m in 0 until direct + virtual) {
                    if (m == direct) idx = 0
                    idx += c.uleb()
                    c.uleb()
                    val code = c.uleb()
                    if (code <= 0 || !seenCode.add(code)) continue
                    val size = buf.getInt(code + 12)
                    val start = code + 16
                    if (size < 0 || start.toLong() + size.toLong() * 2 > bytes.size) { skippedMethods++; continue }
                    val caller by lazy { methodName(idx) }
                    var pc = 0
                    while (pc < size) {
                        val unit = buf.getShort(start + pc * 2).toInt() and 0xffff
                        val op = unit and 0xff
                        var width = WIDTH[op].toInt()
                        if (op == 0 && unit != 0) width = payloadWidth(unit, start + pc * 2)
                        if (width <= 0 || pc + width > size) { skippedMethods++; break }
                        if (op == 0x1a || op == 0x1b) {
                            val s = if (op == 0x1a) buf.getShort(start + pc * 2 + 2).toInt() and 0xffff else buf.getInt(start + pc * 2 + 2)
                            if (s >= 0 && s < strings.size) {
                                if (stringWanted[s] == 0.toByte()) stringWanted[s] = if (wantString(strings[s])) 2 else 1
                                if (stringWanted[s] == 2.toByte()) onString(Xref(strings[s], caller))
                            }
                        } else if (op in 0x6e..0x72 || op in 0x74..0x78) {
                            val t = buf.getShort(start + pc * 2 + 2).toInt() and 0xffff
                            if (t < methodCount) {
                                val name = methodCache[t] ?: methodName(t).also { methodCache[t] = it }
                                if (methodWanted[t] == 0.toByte()) methodWanted[t] = if (wantMethod(name)) 2 else 1
                                if (methodWanted[t] == 2.toByte()) onCall(Xref(name, caller))
                            }
                        }
                        pc += width
                    }
                }
            } catch (e: IndexOutOfBoundsException) {
                skippedMethods++
            }
        }
    }

    private fun payloadWidth(ident: Int, at: Int): Int {
        val n = buf.getShort(at + 2).toInt() and 0xffff
        return when (ident) {
            0x0100 -> n * 2 + 4
            0x0200 -> n * 4 + 2
            0x0300 -> {
                val elements = buf.getInt(at + 4).toLong()
                val units = (elements * n + 1) / 2 + 4
                if (elements < 0 || units > bytes.size) -1 else units.toInt()
            }
            else -> 1
        }
    }

    private companion object {
        /** Instruction widths in 16-bit code units, indexed by opcode. */
        val WIDTH: ByteArray = ByteArray(256) { 1 }.also { w ->
            fun set(r: IntRange, v: Int) { for (i in r) w[i] = v.toByte() }
            set(0x02..0x02, 2); set(0x03..0x03, 3); set(0x05..0x05, 2); set(0x06..0x06, 3)
            set(0x08..0x08, 2); set(0x09..0x09, 3); set(0x13..0x13, 2); set(0x14..0x14, 3)
            set(0x15..0x16, 2); set(0x17..0x17, 3); set(0x18..0x18, 5); set(0x19..0x1a, 2)
            set(0x1b..0x1b, 3); set(0x1c..0x1c, 2); set(0x1f..0x20, 2); set(0x22..0x23, 2)
            set(0x24..0x26, 3); set(0x29..0x29, 2); set(0x2a..0x2c, 3); set(0x2d..0x3d, 2)
            set(0x44..0x6d, 2); set(0x6e..0x72, 3); set(0x74..0x78, 3); set(0x90..0xaf, 2)
            set(0xd0..0xe2, 2); set(0xfa..0xfb, 4); set(0xfc..0xfd, 3); set(0xfe..0xff, 2)
        }
    }
}
