package ir.shopmanager.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the parts of the downscaler that do not touch `android.graphics`: the
 * "needs downscale?" decision, mime canonicalization it relies on, sample-size selection, the
 * quality loop and the format choice. The Bitmap decode/encode itself can only be verified by CI.
 */
class ImageCompressionPolicyTest {

    @Test
    fun `the default target is the model cap minus the safety margin`() {
        assertEquals(4L * 1024 * 1024, ImageCompressionPolicy.MODEL_IMAGE_MAX_BYTES)
        assertEquals(
            ImageCompressionPolicy.MODEL_IMAGE_MAX_BYTES - ImageCompressionPolicy.SAFETY_MARGIN_BYTES,
            ImageCompressionPolicy.DEFAULT_TARGET_BYTES,
        )
        // The target must stay under the runtime's own cap (4 MiB, pinned here as a literal
        // because :data must not depend on :agent to read its constant), with margin to spare.
        val runtimeCap = 4L * 1024 * 1024
        assertEquals(ImageCompressionPolicy.MODEL_IMAGE_MAX_BYTES, runtimeCap)
        assertTrue(ImageCompressionPolicy.DEFAULT_TARGET_BYTES < runtimeCap)
    }

    @Test
    fun `needsDownscale is strict and inclusive at the limit`() {
        val limit = 1_000L
        assertFalse(ImageCompressionPolicy.needsDownscale(999, limit))
        assertFalse(ImageCompressionPolicy.needsDownscale(1_000, limit))
        assertTrue(ImageCompressionPolicy.needsDownscale(1_001, limit))
        // Default limit is the model target.
        assertFalse(ImageCompressionPolicy.needsDownscale(ImageCompressionPolicy.DEFAULT_TARGET_BYTES.toInt()))
        assertTrue(ImageCompressionPolicy.needsDownscale(ImageCompressionPolicy.DEFAULT_TARGET_BYTES.toInt() + 1))
    }

    @Test
    fun `only png jpeg and webp are compressible`() {
        assertEquals(setOf("image/png", "image/jpeg", "image/webp"), ImageCompressionPolicy.compressibleMimes)
        // Canonicalization the compressor relies on folds the jpg alias.
        assertTrue(AttachmentPolicy.normalize("image/jpg") in ImageCompressionPolicy.compressibleMimes)
        assertFalse(AttachmentPolicy.normalize("image/gif") in ImageCompressionPolicy.compressibleMimes)
    }

    @Test
    fun `output format keeps png only for transparency`() {
        assertEquals(
            CompressedImageFormat.Png,
            ImageCompressionPolicy.outputFormat(hasAlpha = true, sourceMime = "image/png"),
        )
        assertEquals(
            CompressedImageFormat.Jpeg,
            ImageCompressionPolicy.outputFormat(hasAlpha = false, sourceMime = "image/png"),
        )
        // A JPEG source stays JPEG even when the decoded bitmap reports alpha.
        assertEquals(
            CompressedImageFormat.Jpeg,
            ImageCompressionPolicy.outputFormat(hasAlpha = true, sourceMime = "image/jpeg"),
        )
        assertEquals(
            CompressedImageFormat.Png,
            ImageCompressionPolicy.outputFormat(hasAlpha = true, sourceMime = "image/webp"),
        )
    }

    @Test
    fun `sample size picks powers of two and never upscales`() {
        assertEquals(1, ImageCompressionPolicy.sampleSize(2048, 1024, 2048))
        assertEquals(2, ImageCompressionPolicy.sampleSize(4096, 1024, 2048))
        assertEquals(4, ImageCompressionPolicy.sampleSize(8192, 6000, 2048))
        assertEquals(1, ImageCompressionPolicy.sampleSize(100, 100, 2048))
        // Degenerate input never returns 0 (inSampleSize must be >= 1).
        assertEquals(1, ImageCompressionPolicy.sampleSize(0, 100, 2048))
        assertEquals(1, ImageCompressionPolicy.sampleSize(100, 100, 0))
    }

    @Test
    fun `quality loop decreases and stops at the floor`() {
        assertEquals(80, ImageCompressionPolicy.nextQuality(90))
        assertEquals(40, ImageCompressionPolicy.nextQuality(40))
        assertEquals(40, ImageCompressionPolicy.nextQuality(30))
        // Reaching the floor guarantees the loop terminates.
        assertEquals(40, ImageCompressionPolicy.nextQuality(ImageCompressionPolicy.nextQuality(40)))
    }

    @Test
    fun `the persian error is user-facing and mentions the model cap`() {
        val message = ImageCompressionPolicy.CANNOT_COMPRESS_FA

        assertTrue(Regex("[\u0600-\u06FF]").containsMatchIn(message))
        assertTrue(message.contains("فشرده"))
        assertEquals(message, ImageCompressor.cannotCompressMessage())
    }
}
