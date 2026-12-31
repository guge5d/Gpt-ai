package dev.apkworkbench.runtime.collectors

import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.model.ObservationConfidence
import dev.apkworkbench.runtime.model.ObservationCoverage
import dev.apkworkbench.runtime.model.RuntimeEvent
import dev.apkworkbench.runtime.model.RuntimeEventCategory
import java.io.InputStream
import java.net.InetAddress
import java.util.UUID

data class PcapImportSummary(
    val packetsRead: Int,
    val networkEvents: Int,
    val dnsEvents: Int,
    val unsupportedPackets: Int
)

/**
 * Imports classic PCAP v2.x Ethernet captures as packet-metadata evidence.
 * It deliberately does not retain payload bytes or attribute packets to the
 * selected APK merely because the capture was attached to that session.
 */
object PcapFileImporter {
    private const val MAX_CAPTURE_BYTES = 128L * 1024L * 1024L
    private const val MAX_PACKET_BYTES = 4 * 1024 * 1024
    private const val MAX_PACKETS = 50_000

    fun import(
        input: InputStream,
        session: SandboxSessionConfig,
        sink: RuntimeEventSink
    ): PcapImportSummary {
        var consumed = 0L
        fun readExact(size: Int, allowEof: Boolean = false): ByteArray? {
            val bytes = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val count = input.read(bytes, offset, size - offset)
                if (count < 0) {
                    if (allowEof && offset == 0) return null
                    throw IllegalArgumentException("Truncated PCAP file")
                }
                offset += count
                consumed += count
                require(consumed <= MAX_CAPTURE_BYTES) { "PCAP exceeds 128 MiB import limit" }
            }
            return bytes
        }

        val global = readExact(24)!!
        val format = detectFormat(global)
        val versionMajor = u16(global, 4, format.littleEndian)
        val versionMinor = u16(global, 6, format.littleEndian)
        require(versionMajor == 2 && versionMinor >= 4) { "Unsupported PCAP version $versionMajor.$versionMinor" }
        val linkType = u32(global, 20, format.littleEndian).toInt()
        require(linkType == 1) { "Only classic Ethernet PCAP (LINKTYPE_ETHERNET=1) is supported; got $linkType" }

        var packets = 0
        var network = 0
        var dns = 0
        var unsupported = 0
        while (true) {
            val record = readExact(16, allowEof = true) ?: break
            require(packets < MAX_PACKETS) { "PCAP exceeds $MAX_PACKETS packet limit" }
            val seconds = u32(record, 0, format.littleEndian)
            val fraction = u32(record, 4, format.littleEndian)
            val includedLength = u32(record, 8, format.littleEndian).toInt()
            val originalLength = u32(record, 12, format.littleEndian)
            require(includedLength in 0..MAX_PACKET_BYTES) { "Invalid PCAP packet length: $includedLength" }
            val packet = readExact(includedLength)!!
            packets++
            val decoded = decodeEthernet(packet)
            if (decoded == null) {
                unsupported++
                continue
            }
            val timestamp = seconds * 1000L + if (format.nanoSeconds) fraction / 1_000_000L else fraction / 1_000L
            val category = if (decoded.dnsName != null) RuntimeEventCategory.DNS else RuntimeEventCategory.NETWORK
            val action = if (decoded.dnsName != null) "pcap_dns_query_observed" else "pcap_packet_metadata_observed"
            val attributes = linkedMapOf(
                "captureSource" to "user_imported_pcap",
                "linkType" to "ETHERNET",
                "ipVersion" to decoded.ipVersion.toString(),
                "protocol" to decoded.protocol,
                "sourceIp" to decoded.sourceIp,
                "destinationIp" to decoded.destinationIp,
                "sourcePort" to (decoded.sourcePort?.toString() ?: ""),
                "destinationPort" to (decoded.destinationPort?.toString() ?: ""),
                "capturedLength" to includedLength.toString(),
                "originalLength" to originalLength.toString(),
                "captureTimestampEpochMs" to timestamp.toString()
            )
            decoded.dnsName?.let { attributes["dnsQueryName"] = it }
            sink.emit(
                RuntimeEvent(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.sessionId,
                    timestampEpochMs = timestamp,
                    category = category,
                    action = action,
                    packageName = null,
                    processId = null,
                    threadId = null,
                    subject = decoded.dnsName ?: "${decoded.sourceIp}:${decoded.sourcePort ?: 0} -> ${decoded.destinationIp}:${decoded.destinationPort ?: 0}",
                    attributes = attributes,
                    collector = "pcap-file-import",
                    coverage = ObservationCoverage.DIRECT,
                    confidence = ObservationConfidence.HIGH,
                    note = "Packet metadata was read from a user-selected capture file. Session association does not prove this packet belongs to the selected APK; payload bytes were not retained."
                )
            )
            if (category == RuntimeEventCategory.DNS) dns++ else network++
        }
        return PcapImportSummary(packets, network, dns, unsupported)
    }

    internal data class Format(val littleEndian: Boolean, val nanoSeconds: Boolean)

    internal fun detectFormat(header: ByteArray): Format {
        require(header.size >= 24) { "PCAP global header is truncated" }
        val magic = header.copyOfRange(0, 4).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return when (magic) {
            "d4c3b2a1" -> Format(littleEndian = true, nanoSeconds = false)
            "a1b2c3d4" -> Format(littleEndian = false, nanoSeconds = false)
            "4d3cb2a1" -> Format(littleEndian = true, nanoSeconds = true)
            "a1b23c4d" -> Format(littleEndian = false, nanoSeconds = true)
            else -> throw IllegalArgumentException("Unsupported PCAP magic number: $magic")
        }
    }

    private data class PacketMetadata(
        val ipVersion: Int,
        val protocol: String,
        val sourceIp: String,
        val destinationIp: String,
        val sourcePort: Int?,
        val destinationPort: Int?,
        val dnsName: String?
    )

    private fun decodeEthernet(packet: ByteArray): PacketMetadata? {
        if (packet.size < 14) return null
        var offset = 14
        var etherType = u16(packet, 12, false)
        while (etherType == 0x8100 || etherType == 0x88a8 || etherType == 0x9100) {
            if (packet.size < offset + 4) return null
            etherType = u16(packet, offset + 2, false)
            offset += 4
        }
        return when (etherType) {
            0x0800 -> decodeIpv4(packet, offset)
            0x86dd -> decodeIpv6(packet, offset)
            else -> null
        }
    }

    private fun decodeIpv4(packet: ByteArray, offset: Int): PacketMetadata? {
        if (packet.size < offset + 20) return null
        val versionIhl = packet[offset].toInt() and 0xff
        if ((versionIhl ushr 4) != 4) return null
        val headerLength = (versionIhl and 0x0f) * 4
        if (headerLength < 20 || packet.size < offset + headerLength) return null
        val fragment = u16(packet, offset + 6, false)
        val protocol = packet[offset + 9].toInt() and 0xff
        val source = ipString(packet.copyOfRange(offset + 12, offset + 16))
        val destination = ipString(packet.copyOfRange(offset + 16, offset + 20))
        val transportOffset = offset + headerLength
        val ports = if ((fragment and 0x1fff) == 0) readPorts(packet, transportOffset, protocol) else null
        val dns = if (protocol == 17 && ports != null &&
            (ports.first == 53 || ports.second == 53)) decodeDnsName(packet, transportOffset + 8) else null
        return PacketMetadata(4, protocolName(protocol), source, destination, ports?.first, ports?.second, dns)
    }

    private fun decodeIpv6(packet: ByteArray, offset: Int): PacketMetadata? {
        if (packet.size < offset + 40 || (packet[offset].toInt() ushr 4 and 0x0f) != 6) return null
        val nextHeader = packet[offset + 6].toInt() and 0xff
        val source = ipString(packet.copyOfRange(offset + 8, offset + 24))
        val destination = ipString(packet.copyOfRange(offset + 24, offset + 40))
        val transportOffset = offset + 40
        val ports = readPorts(packet, transportOffset, nextHeader)
        val dns = if (nextHeader == 17 && ports != null &&
            (ports.first == 53 || ports.second == 53)) decodeDnsName(packet, transportOffset + 8) else null
        return PacketMetadata(6, protocolName(nextHeader), source, destination, ports?.first, ports?.second, dns)
    }

    private fun readPorts(packet: ByteArray, offset: Int, protocol: Int): Pair<Int, Int>? {
        if ((protocol != 6 && protocol != 17) || packet.size < offset + 4) return null
        return u16(packet, offset, false) to u16(packet, offset + 2, false)
    }

    private fun decodeDnsName(packet: ByteArray, dnsOffset: Int): String? {
        if (packet.size < dnsOffset + 12) return null
        val flags = u16(packet, dnsOffset + 2, false)
        if ((flags and 0x8000) != 0 || u16(packet, dnsOffset + 4, false) == 0) return null
        var cursor = dnsOffset + 12
        val labels = mutableListOf<String>()
        val visited = mutableSetOf<Int>()
        var jumps = 0
        while (cursor < packet.size && jumps++ < 128) {
            val length = packet[cursor].toInt() and 0xff
            if (length == 0) break
            if ((length and 0xc0) == 0xc0) {
                if (cursor + 1 >= packet.size) return null
                val pointer = ((length and 0x3f) shl 8) or (packet[cursor + 1].toInt() and 0xff)
                if (pointer >= packet.size || !visited.add(pointer)) return null
                cursor = pointer
                continue
            }
            if (length > 63 || cursor + 1 + length > packet.size) return null
            labels += String(packet, cursor + 1, length, Charsets.US_ASCII)
            cursor += length + 1
        }
        return labels.takeIf { it.isNotEmpty() }?.joinToString(".")
    }

    private fun protocolName(protocol: Int): String = when (protocol) {
        6 -> "TCP"
        17 -> "UDP"
        1 -> "ICMP"
        58 -> "ICMPv6"
        else -> "IP-$protocol"
    }

    private fun ipString(bytes: ByteArray): String =
        InetAddress.getByAddress(bytes).hostAddress ?: bytes.joinToString(":") { "%02x".format(it) }

    private fun u16(bytes: ByteArray, offset: Int, little: Boolean): Int {
        val a = bytes[offset].toInt() and 0xff
        val b = bytes[offset + 1].toInt() and 0xff
        return if (little) a or (b shl 8) else (a shl 8) or b
    }

    private fun u32(bytes: ByteArray, offset: Int, little: Boolean): Long {
        var value = 0L
        if (little) {
            for (i in 3 downTo 0) value = (value shl 8) or (bytes[offset + i].toLong() and 0xff)
        } else {
            for (i in 0..3) value = (value shl 8) or (bytes[offset + i].toLong() and 0xff)
        }
        return value
    }
}
