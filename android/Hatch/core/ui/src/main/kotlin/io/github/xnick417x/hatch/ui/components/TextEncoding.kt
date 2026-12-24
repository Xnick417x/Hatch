package io.github.xnick417x.hatch.ui.components

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

// Encodings offered in the editor; ones this phone lacks are left out.
val editorCharsets: List<Charset> by lazy {
    listOf(
        "UTF-8", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252", "ISO-8859-2", "windows-1250",
        "windows-1251", "KOI8-R", "windows-1253", "windows-1254", "windows-1255", "windows-1256", "TIS-620",
        "GBK", "GB18030", "Big5", "Shift_JIS", "EUC-JP", "EUC-KR",
    ).mapNotNull { name -> runCatching { Charset.forName(name) }.getOrNull() }
}

// The byte order mark a file starts with, and its length.
fun bomOf(bytes: ByteArray, length: Int): Pair<Charset, Int>? = when {
    length >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
    length >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
    length >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
    else -> null
}

fun bomBytes(charset: Charset): ByteArray = when (charset) {
    Charsets.UTF_8 -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    Charsets.UTF_16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    Charsets.UTF_16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
    else -> ByteArray(0)
}

// Whether every byte decodes in [charset], so saving can write them all back.
fun isTextIn(charset: Charset, bytes: ByteArray, from: Int, length: Int): Boolean = runCatching {
    charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes, from, length))
}.isSuccess

// Throws CharacterCodingException when a character doesn't fit.
fun encodeText(text: String, charset: Charset, bom: Boolean): ByteArray {
    val encoder = charset.newEncoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val out = encoder.encode(CharBuffer.wrap(text))
    val body = ByteArray(out.remaining()).also { out.get(it) }
    return if (bom) bomBytes(charset) + body else body
}
