package pikto.images

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import platform.CoreImage.CIContext
import platform.CoreImage.CIImage
import platform.CoreImage.kCIFormatRf
import platform.CoreImage.kCIImageApplyOrientationProperty
import platform.CoreImage.kCIImageAuxiliaryDisparity
import platform.Foundation.NSData

/**
 * The disparity map in this image's data, as greyscale from far (black) to near (white), turned the
 * same way the photo displays. `null` for an image without depth data.
 *
 * Core Image reads the auxiliary image whichever way it was stored, depth or disparity, and hands
 * back disparity. That is already near-is-bright, so all that is left is stretching the floats it
 * holds across the 0 to 255 a greyscale image can show.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun NSData.disparityImageBitmap(): ImageBitmap? {
    val options = mapOf<Any?, Any?>(
        kCIImageAuxiliaryDisparity to true,
        kCIImageApplyOrientationProperty to true,
    )
    val disparity = CIImage.imageWithData(this, options) ?: return null
    val (width, height) = disparity.extent.useContents { size.width.toInt() to size.height.toInt() }
    if (width <= 0 || height <= 0) return null

    val values = FloatArray(width * height)
    values.usePinned { pinned ->
        CIContext.contextWithOptions(null).render(
            image = disparity,
            toBitmap = pinned.addressOf(0),
            rowBytes = width.toLong() * Float.SIZE_BYTES,
            bounds = disparity.extent,
            format = kCIFormatRf,
            colorSpace = null,
        )
    }
    val grey = values.normalizedToBytes() ?: return null
    val info = ImageInfo(width, height, ColorType.GRAY_8, ColorAlphaType.OPAQUE)
    return runCatching { Image.makeRaster(info, grey, width).toComposeImageBitmap() }.getOrNull()
}

/** Stretches the finite values across 0 to 255, or `null` if there is nothing to stretch. */
internal fun FloatArray.normalizedToBytes(): ByteArray? {
    var min = Float.POSITIVE_INFINITY
    var max = Float.NEGATIVE_INFINITY
    for (value in this) {
        if (!value.isFinite()) continue
        if (value < min) min = value
        if (value > max) max = value
    }
    if (min > max) return null
    val range = (max - min).takeIf { it > 0f } ?: 1f
    return ByteArray(size) { index ->
        val value = this[index]
        if (!value.isFinite()) 0 else (((value - min) / range) * 255f).toInt().coerceIn(0, 255).toByte()
    }
}
