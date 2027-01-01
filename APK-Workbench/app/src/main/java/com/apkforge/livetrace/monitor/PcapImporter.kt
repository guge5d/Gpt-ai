package com.apkforge.livetrace.monitor

import com.apkforge.livetrace.model.RuntimeEvent
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Offline classic-PCAP metadata parser. It never executes or forwards captured traffic. */
object PcapImporter {
    data class Result(val events: List<RuntimeEvent>, val packetsRead: Int, val skippedPackets: Int, val warning: String)

    fun parse(input: InputStream, maxBytes: Long = 64L * 1024 * 1024, maxPackets: Int = 500_000): Result {
        val bytes = input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                require(total <= maxBytes) { "PCAP 文件超过 64 MiB 安全上限" }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        require(bytes.size >= 24) { "文件过短，不是有效的 PCAP" }
        val magic = u32(bytes, 0, ByteOrder.BIG_ENDIAN)
        val order = when (magic) {
            0xa1b2c3d4L, 0xa1b23c4dL -> ByteOrder.BIG_ENDIAN
            0xd4c3b2a1L, 0x4d3cb2a1L -> ByteOrder.LITTLE_ENDIAN
            else -> throw IllegalArgumentException("暂不支持该文件格式：需要经典 PCAP（PCAPNG 尚未支持）")
        }
        val nano = magic == 0xa1b23c4dL || magic == 0x4d3cb2a1L
        val linkType = u32(bytes, 20, order).toInt()
        require(linkType == 1 || linkType == 101 || linkType == 113) { "暂不支持链路类型 $linkType（支持 Ethernet / RAW IPv4 / Linux SLL）" }
        var offset = 24
        var count = 0
        var skipped = 0
        val events = LinkedHashMap<String, RuntimeEvent>()
        val seenFlows = HashSet<String>()
        while (offset + 16 <= bytes.size && count < maxPackets) {
            val sec = u32(bytes, offset, order)
            val fraction = u32(bytes, offset + 4, order)
            val incl = u32(bytes, offset + 8, order).toInt()
            offset += 16
            if (incl < 0 || incl > bytes.size - offset) break
            val packet = bytes.copyOfRange(offset, offset + incl)
            offset += incl
            count++
            val ts = sec * 1000L + if (nano) fraction / 1_000_000L else fraction / 1000L
            val ipOffset = when (linkType) { 1 -> ethernetIpv4Offset(packet); 101 -> 0; 113 -> if (packet.size >= 16 && u16(packet, 14, ByteOrder.BIG_ENDIAN) == 0x0800) 16 else -1; else -> -1 }
            if (ipOffset < 0 || ipOffset + 20 > packet.size) { skipped++; continue }
            val version = (packet[ipOffset].toInt() ushr 4) and 0x0f
            if (version != 4) { skipped++; continue }
            val ihl = (packet[ipOffset].toInt() and 0x0f) * 4
            if (ihl < 20 || ipOffset + ihl > packet.size) { skipped++; continue }
            val totalLen = u16(packet, ipOffset + 2, ByteOrder.BIG_ENDIAN)
            if (totalLen < ihl || ipOffset + totalLen > packet.size) { skipped++; continue }
            val ipEnd = ipOffset + totalLen
            val fragment = u16(packet, ipOffset + 6, ByteOrder.BIG_ENDIAN)
            if ((fragment and 0x1fff) != 0) { skipped++; continue } // non-first IPv4 fragments have no transport header
            val proto = packet[ipOffset + 9].toInt() and 0xff
            if (proto != 6 && proto != 17) { skipped++; continue }
            val src = ipv4(packet, ipOffset + 12)
            val dst = ipv4(packet, ipOffset + 16)
            val transport = ipOffset + ihl
            if (transport + 4 > ipEnd) { skipped++; continue }
            val srcPort = u16(packet, transport, ByteOrder.BIG_ENDIAN)
            val dstPort = u16(packet, transport + 2, ByteOrder.BIG_ENDIAN)
            val protocol = if (proto == 6) "TCP" else "UDP"
            val flowKey = listOf(protocol, src, srcPort, dst, dstPort).joinToString("|")
            if (seenFlows.add(flowKey)) {
                val detail = "$src:$srcPort → $dst:$dstPort · $protocol · 离线抓包首次观察"
                events["flow:$flowKey"] = event(ts, "network_flow", "网络连接元数据（抓包）", detail)
            }
            if (proto == 17 && (srcPort == 53 || dstPort == 53) && transport + 8 <= ipEnd) {
                val udpLen = u16(packet, transport + 4, ByteOrder.BIG_ENDIAN)
                val dnsStart = transport + 8
                if (udpLen >= 20 && transport + udpLen <= ipEnd && dnsStart + 12 <= ipEnd) {
                    val dns = parseDnsQuestion(packet, dnsStart, minOf(ipEnd, transport + udpLen))
                    if (dns != null) {
                        val key = "dns:${ts / 1000}:${dns.first}:${src}:$dst"
                        events[key] = event(ts, "dns_query", "DNS 查询（抓包）", "${dns.first} · 类型 ${dns.second} · $src → $dst")
                    }
                }
            }
        }
        val warning = buildString {
            append("离线解析经典 PCAP；仅解析 IPv4 TCP/UDP 元数据与 DNS 查询。")
            if (linkType == 101 || linkType == 113) append(" 文件链路类型：$linkType。")
            if (count >= maxPackets && offset < bytes.size) append(" 已达到数据包数量上限 $maxPackets，后续数据未解析。")
            append(" 不含进程 UID 归属、TLS 明文、IPv6、PCAPNG 或完整会话重组。")
        }
        return Result(events.values.toList(), count, skipped, warning)
    }

    private fun event(ts: Long, category: String, title: String, detail: String) = RuntimeEvent(
        UUID.randomUUID().toString(), ts, category, null, title, detail,
        "PCAP 离线导入", "observed_from_capture",
        "这是抓包文件中的观察记录；无法仅凭 PCAP 将流量可靠归属到 Android 包名。"
    )

    private fun ethernetIpv4Offset(p: ByteArray): Int {
        if (p.size < 14) return -1
        var type = u16(p, 12, ByteOrder.BIG_ENDIAN)
        var off = 14
        var depth = 0
        while ((type == 0x8100 || type == 0x88a8 || type == 0x9100) && depth++ < 2) {
            if (off + 4 > p.size) return -1
            type = u16(p, off + 2, ByteOrder.BIG_ENDIAN); off += 4
        }
        return if (type == 0x0800) off else -1
    }

    private fun parseDnsQuestion(p: ByteArray, start: Int, end: Int): Pair<String, Int>? {
        if (start + 17 > end) return null
        val flags = u16(p, start + 2, ByteOrder.BIG_ENDIAN)
        if ((flags and 0x8000) != 0 || u16(p, start + 4, ByteOrder.BIG_ENDIAN) == 0) return null
        var i = start + 12
        val labels = ArrayList<String>()
        var guard = 0
        while (i < end && guard++ < 128) {
            val n = p[i++].toInt() and 0xff
            if (n == 0) break
            if ((n and 0xc0) != 0 || n > 63 || i + n > end) return null // compressed names are not valid in a question
            labels += String(p, i, n, Charsets.US_ASCII)
            i += n
        }
        if (labels.isEmpty() || i + 4 > end) return null
        return labels.joinToString(".") to u16(p, i, ByteOrder.BIG_ENDIAN)
    }
    private fun ipv4(p: ByteArray, i: Int) = (0..3).joinToString(".") { (p[i + it].toInt() and 0xff).toString() }
    private fun u16(p: ByteArray, i: Int, order: ByteOrder): Int = ByteBuffer.wrap(p, i, 2).order(order).short.toInt() and 0xffff
    private fun u32(p: ByteArray, i: Int, order: ByteOrder): Long = ByteBuffer.wrap(p, i, 4).order(order).int.toLong() and 0xffffffffL
}
