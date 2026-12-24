package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

// One cell per square, with the empty border scanners need.
internal fun qrMatrix(text: String): BitMatrix = QRCodeWriter().encode(
    text, BarcodeFormat.QR_CODE, 0, 0,
    mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4),
)

// Always black on white: many cameras can't read it the other way round.
@Composable
internal fun QrCode(text: String, description: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { qrMatrix(text) }
    Canvas(modifier.semantics { contentDescription = description }) {
        drawRect(Color.White)
        // Whole pixels, so no thin lines show between the squares.
        val cell = (size.minDimension / matrix.width).toInt().coerceAtLeast(1)
        val left = ((size.width - cell * matrix.width) / 2).toInt()
        val top = ((size.height - cell * matrix.height) / 2).toInt()
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) {
                drawRect(Color.Black, Offset((left + x * cell).toFloat(), (top + y * cell).toFloat()), Size(cell.toFloat(), cell.toFloat()))
            }
        }
    }
}
