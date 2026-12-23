package ir.shopmanager.data.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android-side image downscaler: takes the bytes of a stored attachment and returns bytes that
 * fit [ImageCompressionPolicy.DEFAULT_TARGET_BYTES] (the runtime's 4 MiB `ModelImage` limit minus
 * a safety margin), or null when the image cannot be reduced below it.
 *
 * An image that already fits is returned untouched (a PNG stays a PNG). Otherwise the bounds are
 * decoded first, an [BitmapFactory.Options.inSampleSize] halves the dimensions until they fit
 * [MAX_SIDE], and the result is encoded with a quality loop, shrinking the pixels further between
 * attempts. Transparency is kept as PNG, everything else becomes JPEG, and the image is never
 * upscaled. Runs on [Dispatchers.Default] because this is CPU work, not IO.
 */
class ImageCompressor(
    private val targetBytes: Long = ImageCompressionPolicy.DEFAULT_TARGET_BYTES,
    private val maxSide: Int = MAX_SIDE,
) {
    /**
     * Downscaled bytes of [bytes] (an image of type [mime]), the input itself when it already
     * fits, or null when it cannot be brought under [targetBytes].
     */
    suspend fun compress(bytes: ByteArray, mime: String): ByteArray? =
        withContext(Dispatchers.Default) { compressBlocking(bytes, mime) }

    private fun compressBlocking(bytes: ByteArray, mime: String): ByteArray? {
        val canonical = AttachmentPolicy.normalize(mime)
        if (canonical !in ImageCompressionPolicy.compressibleMimes) return null
        if (!ImageCompressionPolicy.needsDownscale(bytes.size, targetBytes)) return bytes

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sample = ImageCompressionPolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions) ?: return null
        try {
            val format = ImageCompressionPolicy.outputFormat(decoded.hasAlpha(), canonical)
            var side = maxSide
            while (side >= MIN_SIDE) {
                val scaled = scaleToFit(decoded, side)
                try {
                    var quality = 90
                    while (true) {
                        val encoded = encode(scaled, format, quality)
                        if (encoded != null && encoded.size <= targetBytes) return encoded
                        val next = ImageCompressionPolicy.nextQuality(quality)
                        if (next >= quality) break
                        quality = next
                    }
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
                side /= 2
            }
            return null
        } finally {
            decoded.recycle()
        }
    }

    /** Keeps the aspect ratio and caps the longest side at [side]; never enlarges. */
    private fun scaleToFit(source: Bitmap, side: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= side) return source
        val ratio = side.toFloat() / longest
        val width = (source.width * ratio).toInt().coerceAtLeast(1)
        val height = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, width, height, true)
    }

    private fun encode(bitmap: Bitmap, format: CompressedImageFormat, quality: Int): ByteArray? {
        val androidFormat = when (format) {
            CompressedImageFormat.Png -> Bitmap.CompressFormat.PNG
            CompressedImageFormat.Jpeg -> Bitmap.CompressFormat.JPEG
        }
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(androidFormat, quality, out)) return null
        return out.toByteArray()
    }

    companion object {
        /** Longest side kept when downscaling; enough for a model's vision input. */
        const val MAX_SIDE: Int = 2048

        /** Smallest side tried before giving up. */
        const val MIN_SIDE: Int = 256

        /** Persian error for a null result of [compress]. */
        fun cannotCompressMessage(): String = ImageCompressionPolicy.CANNOT_COMPRESS_FA
    }
}
