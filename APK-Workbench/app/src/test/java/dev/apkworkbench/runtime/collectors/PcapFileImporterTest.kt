package dev.apkworkbench.runtime.collectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcapFileImporterTest {
    private fun header(vararg magic: Int): ByteArray =
        ByteArray(24).also { out -> magic.forEachIndexed { index, value -> out[index] = value.toByte() } }

    @Test fun detectsLittleEndianMicrosecondPcap() {
        val format = PcapFileImporter.detectFormat(header(0xd4, 0xc3, 0xb2, 0xa1))
        assertTrue(format.littleEndian)
        assertFalse(format.nanoSeconds)
    }

    @Test fun detectsBigEndianMicrosecondPcap() {
        val format = PcapFileImporter.detectFormat(header(0xa1, 0xb2, 0xc3, 0xd4))
        assertFalse(format.littleEndian)
        assertFalse(format.nanoSeconds)
    }

    @Test fun detectsNanosecondPcapVariants() {
        val little = PcapFileImporter.detectFormat(header(0x4d, 0x3c, 0xb2, 0xa1))
        val big = PcapFileImporter.detectFormat(header(0xa1, 0xb2, 0x3c, 0x4d))
        assertTrue(little.littleEndian && little.nanoSeconds)
        assertFalse(big.littleEndian)
        assertTrue(big.nanoSeconds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownCaptureFormat() {
        PcapFileImporter.detectFormat(header(0, 0, 0, 0))
    }
}
