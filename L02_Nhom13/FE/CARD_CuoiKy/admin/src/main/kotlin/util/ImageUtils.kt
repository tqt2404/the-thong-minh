package utils

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

fun encodeAvatarToByteArray(avatarPath: String, maxSize: Int = 8192): ByteArray {
    val bytes = java.io.File(avatarPath).readBytes()
    val skiaImage = Image.makeFromEncoded(bytes)

    // Thử từ độ phân giải & chất lượng cao xuống thấp để lấy ảnh nét nhất vẫn vừa maxSize (8 KB)
    val sizes = intArrayOf(192, 160, 128, 96)
    val qualities = intArrayOf(88, 82, 76, 70, 64, 58, 52, 46, 40)

    for (dim in sizes) {
        val resized = skiaImage.centerCropAndResize(dim, dim)
        for (q in qualities) {
            val encoded = resized.encodeToData(EncodedImageFormat.JPEG, q)?.bytes ?: continue
            if (encoded.size <= maxSize) {
                return encoded
            }
        }
    }

    throw IllegalArgumentException("Ảnh quá lớn (không thể nén xuống <= $maxSize bytes), vui lòng chọn ảnh khác.")
}

private fun Image.centerCropAndResize(newWidth: Int, newHeight: Int): Image {
    val surface = Surface.makeRasterN32Premul(newWidth, newHeight)
    val canvas = surface.canvas
    val paint = Paint().apply { isAntiAlias = true }

    // Center-crop hình vuông để không bị méo tỷ lệ
    val side = minOf(width, height).toFloat()
    val left = (width - side) / 2f
    val top = (height - side) / 2f
    val srcRect = Rect.makeXYWH(left, top, side, side)
    val dstRect = Rect.makeXYWH(0f, 0f, newWidth.toFloat(), newHeight.toFloat())

    canvas.drawImageRect(this, srcRect, dstRect, SamplingMode.MITCHELL, paint, false)
    return surface.makeImageSnapshot()
}