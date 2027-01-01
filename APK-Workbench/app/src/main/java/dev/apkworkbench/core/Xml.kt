package dev.apkworkbench.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

class XmlNode(val name: String, val attrs: MutableMap<String, String> = LinkedHashMap(), val children: MutableList<XmlNode> = ArrayList()) {
    fun walk(): Sequence<XmlNode> = sequence { yield(this@XmlNode); children.forEach { yieldAll(it.walk()) } }

    fun render(indent: Int = 0, out: StringBuilder = StringBuilder()): String {
        val pad = "  ".repeat(indent)
        out.append(pad).append('<').append(name)
        attrs.forEach { (k, v) ->
            out.append(' ').append(k).append("=\"").append(Html.escape(v)).append('"')
        }
        if (children.isEmpty()) out.append("/>\n") else {
            out.append(">\n")
            children.forEach { it.render(indent + 1, out) }
            out.append(pad).append("</").append(name).append(">\n")
        }
        return out.toString()
    }
}

/** Android framework attribute ids, used when a packer strips attribute names. */
private val ATTR_IDS = mapOf(
    0x01010003 to "name", 0x01010006 to "permission", 0x0101000f to "debuggable", 0x01010010 to "exported",
    0x01010018 to "authorities", 0x0101020c to "minSdkVersion", 0x0101021b to "versionCode",
    0x0101021c to "versionName", 0x01010270 to "targetSdkVersion", 0x01010280 to "allowBackup",
    0x010104ec to "usesCleartextTraffic", 0x01010527 to "networkSecurityConfig", 0x01010001 to "label",
    0x01010025 to "resource", 0x01010024 to "value", 0x01010027 to "scheme", 0x01010028 to "host"
)

/** Decoder for compiled (binary) Android XML. Every read is bounds-checked by ByteBuffer. */
object BinaryXml {
    private const val MAX_NODES = 50_000

    fun isBinary(b: ByteArray) = b.size > 8 && b[0] == 3.toByte() && b[1] == 0.toByte() && b[2] == 8.toByte()

    fun parse(bytes: ByteArray): XmlNode {
        require(isBinary(bytes)) { "不是二进制 XML" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var strings = emptyList<String>()
        var resIds = IntArray(0)
        var root: XmlNode? = null
        val stack = ArrayList<XmlNode>()
        var pos = 8
        var count = 0
        while (pos + 8 <= bytes.size) {
            val type = buf.getShort(pos).toInt() and 0xffff
            val header = buf.getShort(pos + 2).toInt() and 0xffff
            val size = buf.getInt(pos + 4)
            if (size < 8 || size > bytes.size - pos) break
            when (type) {
                0x0001 -> strings = stringPool(buf, pos, size)
                0x0180 -> resIds = IntArray((size - header) / 4) { buf.getInt(pos + header + it * 4) }
                0x0102 -> {
                    require(++count <= MAX_NODES) { "XML 节点过多" }
                    val ext = pos + header
                    val node = XmlNode(strings.getOrElse(buf.getInt(ext + 4)) { "?" })
                    val attrStart = buf.getShort(ext + 8).toInt() and 0xffff
                    val attrSize = buf.getShort(ext + 10).toInt() and 0xffff
                    val attrCount = buf.getShort(ext + 12).toInt() and 0xffff
                    for (i in 0 until attrCount) {
                        val a = ext + attrStart + i * attrSize
                        if (a + 20 > pos + size) break
                        val nameIdx = buf.getInt(a + 4)
                        val key = resIds.getOrNull(nameIdx)?.let { ATTR_IDS[it] }
                            ?: strings.getOrElse(nameIdx) { "attr$nameIdx" }
                        val raw = buf.getInt(a + 8)
                        val dataType = bytes[a + 15].toInt() and 0xff
                        val data = buf.getInt(a + 16)
                        node.attrs[key] = when {
                            raw >= 0 -> strings.getOrElse(raw) { "" }
                            dataType == 0x03 -> strings.getOrElse(data) { "" }
                            dataType == 0x12 -> (data != 0).toString()
                            dataType == 0x01 -> "@0x%08x".format(data)
                            dataType == 0x11 -> "0x%x".format(data)
                            else -> data.toString()
                        }
                    }
                    stack.lastOrNull()?.children?.add(node) ?: run { if (root == null) root = node }
                    stack.add(node)
                    require(stack.size <= 100) { "XML 嵌套过深" }
                }
                0x0103 -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
            }
            pos += size
        }
        return root ?: throw IllegalArgumentException("XML 没有根节点")
    }

    private fun stringPool(buf: ByteBuffer, start: Int, size: Int): List<String> {
        val count = buf.getInt(start + 8)
        val utf8 = buf.getInt(start + 16) and 0x100 != 0
        val base = start + buf.getInt(start + 20)
        val headerSize = buf.getShort(start + 2).toInt() and 0xffff
        require(count in 0..(size / 4)) { "字符串池损坏" }
        val data = buf.array()
        val end = start + size
        return List(count) { i ->
            runCatching {
                var p = base + buf.getInt(start + headerSize + i * 4)
                if (utf8) {
                    p += if (data[p].toInt() and 0x80 != 0) 2 else 1
                    var len = data[p++].toInt() and 0xff
                    if (len and 0x80 != 0) len = ((len and 0x7f) shl 8) or (data[p++].toInt() and 0xff)
                    String(data, p, minOf(len, end - p), Charsets.UTF_8)
                } else {
                    var len = buf.getShort(p).toInt() and 0xffff; p += 2
                    if (len and 0x8000 != 0) { len = ((len and 0x7fff) shl 16) or (buf.getShort(p).toInt() and 0xffff); p += 2 }
                    String(data, p, minOf(len * 2, end - p), Charsets.UTF_16LE)
                }
            }.getOrDefault("")
        }
    }
}

/** AAB manifests are protobuf XmlNode messages (aapt2 Resources.proto). */
object ProtoXml {
    private data class Field(val no: Int, val bytes: ByteArray?, val varint: Long)

    private fun fields(b: ByteArray): List<Field> {
        val out = ArrayList<Field>()
        var p = 0
        fun varint(): Long {
            var shift = 0
            var r = 0L
            while (true) {
                require(p < b.size && shift < 64) { "protobuf 损坏" }
                val c = b[p++].toInt()
                r = r or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return r
                shift += 7
            }
        }
        while (p < b.size) {
            val tag = varint()
            val no = (tag ushr 3).toInt()
            when ((tag and 7).toInt()) {
                0 -> out.add(Field(no, null, varint()))
                1 -> p += 8
                2 -> {
                    val n = varint()
                    require(n >= 0 && n <= b.size - p) { "protobuf 长度越界" }
                    out.add(Field(no, b.copyOfRange(p, p + n.toInt()), 0)); p += n.toInt()
                }
                5 -> p += 4
                else -> throw IllegalArgumentException("protobuf 类型不支持")
            }
        }
        return out
    }

    fun parse(bytes: ByteArray): XmlNode = node(bytes, 0) ?: throw IllegalArgumentException("AAB 清单为空")

    private fun node(bytes: ByteArray, depth: Int): XmlNode? {
        require(depth < 100) { "XML 嵌套过深" }
        val element = fields(bytes).firstOrNull { it.no == 1 }?.bytes ?: return null
        val f = fields(element)
        fun List<Field>.text(no: Int) = firstOrNull { it.no == no }?.bytes?.toString(Charsets.UTF_8) ?: ""
        val n = XmlNode(f.text(3))
        f.forEach { field ->
            val data = field.bytes ?: return@forEach
            if (field.no == 4) {
                val a = fields(data)
                var value = a.text(3)
                // Compiled primitive: Item{7: Primitive{8: boolean, 6/7: int}}
                if (value.isEmpty()) a.firstOrNull { it.no == 6 }?.bytes?.let { item ->
                    fields(item).firstOrNull { it.no == 7 }?.bytes?.let { prim ->
                        fields(prim).firstOrNull()?.let { value = if (it.no == 8) (it.varint != 0L).toString() else it.varint.toString() }
                    }
                }
                n.attrs[a.text(2)] = value
            } else if (field.no == 5) node(data, depth + 1)?.let { n.children.add(it) }
        }
        return n
    }
}
