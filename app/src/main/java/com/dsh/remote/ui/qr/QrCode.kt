package com.dsh.remote.ui.qr

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** ZXing 生成的二维码默认静区（模块数）。4 是扫码识别最稳的传统取值。 */
const val QR_QUIET_ZONE_MODULES: Int = 4

/**
 * 把一个文本内容渲染成二维码位图（Compose 版）。
 *
 * - 编码：ZXing `QRCodeWriter` → `BitMatrix` → `IntArray` → `Bitmap`；
 * - 静区：由 `EncodeHintType.MARGIN` 控制，默认 4 个模块，避免贴边导致扫不出；
 * - 颜色：默认黑码白底（扫码识别率最高），深色主题下也建议保持白底，
 *   如需与主题融合可只改前景色；背景必须足够亮以维持对比度。
 */
@Composable
fun QrCodeImage(
    content: String,
    modifier: Modifier = Modifier,
    /** 生成位图的边长（像素）；越大越清晰，内存也越大。 */
    size: Int = 720,
    foreground: Color = Color.Black,
    background: Color = Color.White,
    errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.M,
) {
    val bitmap = remember(content, size, foreground, background, errorCorrectionLevel) {
        if (content.isBlank()) {
            null
        } else {
            runCatching {
                encodeQrBitmap(
                    content = content,
                    size = size,
                    foregroundArgb = foreground.toArgb(),
                    backgroundArgb = background.toArgb(),
                    errorCorrectionLevel = errorCorrectionLevel,
                )
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "二维码",
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    }
}

/** 纯编码逻辑（可被预览 / 调试复用）：返回可直接绘制或保存的位图。 */
fun encodeQrBitmap(
    content: String,
    size: Int = 720,
    foregroundArgb: Int = 0xFF000000.toInt(),
    backgroundArgb: Int = 0xFFFFFFFF.toInt(),
    errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.M,
): Bitmap {
    val side = size.coerceAtLeast(64)
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        side,
        side,
        mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to errorCorrectionLevel,
            EncodeHintType.MARGIN to QR_QUIET_ZONE_MODULES,
        ),
    )
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) {
        val rowOffset = y * matrix.width
        for (x in 0 until matrix.width) {
            pixels[rowOffset + x] = if (matrix.get(x, y)) foregroundArgb else backgroundArgb
        }
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}