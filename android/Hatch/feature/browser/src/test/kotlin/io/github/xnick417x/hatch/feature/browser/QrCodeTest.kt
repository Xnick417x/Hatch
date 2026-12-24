package io.github.xnick417x.hatch.feature.browser

import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.Decoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class QrCodeTest {
    @Test
    fun theCodeReadsBackAsTheAddress() {
        val url = "ftp://my%20phone:0123456789abcdef@192.168.100.200:2121/"
        val matrix = qrMatrix(url)
        // The decoder wants the squares without their empty border.
        val size = matrix.width - 8
        val inner = BitMatrix(size)
        for (y in 0 until size) for (x in 0 until size) if (matrix[x + 4, y + 4]) inner.set(x, y)
        assertEquals(url, Decoder().decode(inner).text)
        assertFalse(matrix[3, 3])
    }
}
