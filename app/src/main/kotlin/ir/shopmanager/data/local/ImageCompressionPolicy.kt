package ir.shopmanager.data.local

/** Output format of a downscaled image, kept Android-free so the policy is JVM-testable. */
enum class CompressedImageFormat { Png, Jpeg }

/**
 * Pure decisions of the image downscaler, split from the Bitmap code so they are unit-testable on
 * the JVM. The actual sampling and encode loop needs Android types and is verified by CI.
 */
object ImageCompressionPolicy {
    /** Largest image the runtime's `ModelImage` accepts (4 MiB). */
    const val MODEL_IMAGE_MAX_BYTES: Long = 4L * 1024 * 1024

    /** Headroom kept below [MODEL_IMAGE_MAX_BYTES] for the runtime's own wrapping of the bytes. */
    const val SAFETY_MARGIN_BYTES: Long = 64L * 1024

    /** Default target of the downscaler: the model cap minus [SAFETY_MARGIN_BYTES]. */
    const val DEFAULT_TARGET_BYTES: Long = MODEL_IMAGE_MAX_BYTES - SAFETY_MARGIN_BYTES

    /** Mimes the compressor can re-encode; anything else cannot be sent as an image. */
    val compressibleMimes: Set<String> = setOf("image/png", "image/jpeg", "image/webp")

    /** Persian error shown when an image cannot be brought under the target limit. */
    const val CANNOT_COMPRESS_FA: String =
        "تصویر قابل ارسال نیست؛ حتی بعد از فشرده‌سازی از سقف مدل بزرگ‌تر است."

    /**
     * True when [byteCount] is over [limit]. An image exactly at the limit fits: the runtime
     * rejects only what is strictly larger.
     */
    fun needsDownscale(byteCount: Int, limit: Long = DEFAULT_TARGET_BYTES): Boolean =
        byteCount.toLong() > limit

    /**
     * Output format for a downscaled image: PNG when the source may have transparency (JPEG would
     * turn it black), JPEG otherwise because it compresses far better for photos.
     *
     * A JPEG source is always re-encoded as JPEG: `Bitmap.hasAlpha()` can report true for an
     * opaque bitmap decoded into `ARGB_8888`, and a PNG of a photo would never shrink enough.
     */
    fun outputFormat(hasAlpha: Boolean, sourceMime: String): CompressedImageFormat = when {
        AttachmentPolicy.normalize(sourceMime) == "image/jpeg" -> CompressedImageFormat.Jpeg
        hasAlpha -> CompressedImageFormat.Png
        else -> CompressedImageFormat.Jpeg
    }

    /**
     * `BitmapFactory.Options.inSampleSize` for the decode: the smallest power of two that brings
     * both dimensions under [targetSide]. Never below 1, so the image is never upscaled.
     */
    fun sampleSize(width: Int, height: Int, targetSide: Int): Int {
        if (width <= 0 || height <= 0 || targetSide <= 0) return 1
        var sample = 1
        while (width / sample > targetSide || height / sample > targetSide) {
            if (sample > Int.MAX_VALUE / 2) break
            sample *= 2
        }
        return sample
    }

    /**
     * Quality of the next encode attempt: drops by [step] until [minQuality] is reached, so the
     * quality loop always terminates.
     */
    fun nextQuality(current: Int, step: Int = 10, minQuality: Int = 40): Int =
        (current - step).coerceAtLeast(minQuality)
}
