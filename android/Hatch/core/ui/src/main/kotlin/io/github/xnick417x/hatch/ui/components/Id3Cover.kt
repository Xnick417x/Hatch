package io.github.xnick417x.hatch.ui.components

import java.io.DataInputStream
import java.io.InputStream

private const val MAX_TAG_BYTES = 16 * 1024 * 1024
private const val FRONT_COVER = 3

// The cover in an ID3v2 tag, which Android doesn't read in .aac files.
internal fun id3Cover(input: InputStream): ByteArray? = runCatching {
    val data = DataInputStream(input)
    val head = ByteArray(10).also(data::readFully)
    if (String(head, 0, 3, Charsets.ISO_8859_1) != "ID3") return@runCatching null
    val version = head[3].toInt()
    val flags = head[5].toInt()
    val size = number(head, 6, 4, 7)
    if (version !in 2..4 || size !in 1..MAX_TAG_BYTES) return@runCatching null
    var tag = ByteArray(size).also(data::readFully)
    // Version 4 marks this per frame instead.
    if (flags and 0x80 != 0 && version < 4) tag = withoutStuffing(tag)
    var at = 0
    if (flags and 0x40 != 0 && version > 2) at = if (version == 4) number(tag, 0, 4, 7) else 4 + number(tag, 0, 4, 8)
    findCover(tag, at, version)
}.getOrNull()

private fun findCover(tag: ByteArray, start: Int, version: Int): ByteArray? {
    val old = version == 2
    val headSize = if (old) 6 else 10
    var at = start
    var first: ByteArray? = null
    while (at >= 0 && at + headSize <= tag.size && tag[at] != 0.toByte()) {
        val name = String(tag, at, if (old) 3 else 4, Charsets.ISO_8859_1)
        val size = if (old) number(tag, at + 3, 3, 8) else number(tag, at + 4, 4, if (version == 4) 7 else 8)
        val body = at + headSize
        if (size <= 0 || size > tag.size - body) break
        if (name == "APIC" || name == "PIC") {
            val frame = frameBody(tag.copyOfRange(body, body + size), if (old) 0 else tag[at + 9].toInt(), version)
            val picture = frame?.let { pictureOf(it, old) }
            if (picture != null) {
                if (picture.first == FRONT_COVER) return picture.second
                if (first == null) first = picture.second
            }
        }
        at = body + size
    }
    return first
}

// Null for a compressed or encrypted frame.
private fun frameBody(raw: ByteArray, flags: Int, version: Int): ByteArray? {
    if (version != 4) {
        if (flags and 0xC0 != 0) return null
        return if (flags and 0x20 != 0) raw.copyOfRange(1, raw.size) else raw
    }
    if (flags and 0x0C != 0) return null
    val skip = (if (flags and 0x40 != 0) 1 else 0) + (if (flags and 0x01 != 0) 4 else 0)
    val body = raw.copyOfRange(skip, raw.size)
    return if (flags and 0x02 != 0) withoutStuffing(body) else body
}

// The picture's type and bytes, after its format and description.
private fun pictureOf(frame: ByteArray, old: Boolean): Pair<Int, ByteArray>? {
    var at = 1
    if (old) at += 3 else { while (frame[at] != 0.toByte()) at++; at++ }
    val type = frame[at++].toInt()
    val wide = frame[0].toInt() == 1 || frame[0].toInt() == 2
    if (wide) {
        while (frame[at] != 0.toByte() || frame[at + 1] != 0.toByte()) at += 2
        at += 2
    } else {
        while (frame[at] != 0.toByte()) at++
        at++
    }
    return if (at < frame.size) type to frame.copyOfRange(at, frame.size) else null
}

private fun number(bytes: ByteArray, at: Int, count: Int, bits: Int): Int {
    var value = 0
    for (i in at until at + count) value = (value shl bits) or (bytes[i].toInt() and 0xFF)
    return value
}

// Drops the zero byte that tags put after each 0xFF.
private fun withoutStuffing(bytes: ByteArray): ByteArray {
    val out = java.io.ByteArrayOutputStream(bytes.size)
    var i = 0
    while (i < bytes.size) {
        out.write(bytes[i].toInt())
        if (bytes[i] == 0xFF.toByte() && i + 1 < bytes.size && bytes[i + 1] == 0.toByte()) i++
        i++
    }
    return out.toByteArray()
}
