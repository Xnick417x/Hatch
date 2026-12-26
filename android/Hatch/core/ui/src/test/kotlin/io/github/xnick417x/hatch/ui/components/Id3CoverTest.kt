package io.github.xnick417x.hatch.ui.components

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Id3CoverTest {
    private val art = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0, 5, 0xFF.toByte(), 0, 0, 9)
    private val stuffed = byteArrayOf(0xFF.toByte(), 0, 0xD8.toByte(), 0xFF.toByte(), 0, 0, 5, 0xFF.toByte(), 0, 0, 0, 9)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun size(n: Int, bits: Int) = bytes(n shr 3 * bits, (n shr 2 * bits) and (1 shl bits) - 1, (n shr bits) and (1 shl bits) - 1, n and (1 shl bits) - 1)
    private fun tag(version: Int, flags: Int, body: ByteArray) = "ID3".toByteArray() + bytes(version, 0, flags) + size(body.size, 7) + body
    private fun frame(name: String, body: ByteArray, version: Int = 3, flag: Int = 0) =
        name.toByteArray() + size(body.size, if (version == 4) 7 else 8) + bytes(0, flag) + body
    private fun apic(type: Int, picture: ByteArray) = bytes(0) + "image/jpeg".toByteArray() + bytes(0, type, 0) + picture
    private fun read(tag: ByteArray) = id3Cover((tag + ByteArray(50)).inputStream())

    @Test
    fun `reads a cover after other frames and before padding`() {
        val body = frame("TIT2", bytes(0, 65)) + frame("APIC", apic(3, art)) + ByteArray(40)
        assertArrayEquals(art, read(tag(3, 0, body)))
    }

    @Test
    fun `reads a large version 4 frame and a wide description`() {
        val big = ByteArray(300) { it.toByte() }
        val body = bytes(1) + "image/png".toByteArray() + bytes(0, 3, 0xFF, 0xFE, 65, 0, 0, 0) + big
        assertArrayEquals(big, read(tag(4, 0, frame("APIC", body, 4))))
    }

    @Test
    fun `reads a version 2 picture`() {
        val body = bytes(0) + "JPG".toByteArray() + bytes(3, 0) + art
        assertArrayEquals(art, read(tag(2, 0, "PIC".toByteArray() + bytes(0, 0, body.size) + body)))
    }

    @Test
    fun `drops the zero after each 0xFF where the tag says so`() {
        val whole = frame("APIC", apic(3, art)).let { it.copyOfRange(0, it.size - art.size) + stuffed }
        assertArrayEquals(art, read(tag(3, 0x80, whole)))
        assertArrayEquals(art, read(tag(4, 0x80, frame("APIC", apic(3, stuffed), 4, 0x02))))
    }

    @Test
    fun `skips an extended header`() {
        val body = frame("APIC", apic(3, art))
        assertArrayEquals(art, read(tag(3, 0x40, size(6, 8) + ByteArray(6) + body)))
        assertArrayEquals(art, read(tag(4, 0x40, size(6, 7) + bytes(1, 0) + frame("APIC", apic(3, art), 4))))
    }

    @Test
    fun `prefers the front cover, else takes the first picture`() {
        val back = bytes(1, 2, 3)
        assertArrayEquals(art, read(tag(3, 0, frame("APIC", apic(4, back)) + frame("APIC", apic(3, art)))))
        assertArrayEquals(back, read(tag(3, 0, frame("APIC", apic(4, back)) + frame("APIC", apic(5, art)))))
    }

    @Test
    fun `gives nothing for no tag, a cut tag or broken sizes`() {
        assertNull(read(bytes(0xFF, 0xF1, 0x50, 0x80)))
        assertNull(id3Cover(tag(3, 0, frame("APIC", apic(3, art))).copyOf(30).inputStream()))
        assertNull(read(tag(3, 0, "APIC".toByteArray() + bytes(0x7F, 0xFF, 0xFF, 0xFF, 0, 0) + art)))
        assertNull(read(tag(3, 0, frame("APIC", bytes(0, 65, 66)))))
    }
}
