package ir.shopmanager.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for [AttachmentInputRules]: no Android, no runtime, no network. */
class AttachmentInputRulesTest {

    @Test
    fun `gif only attachment without text reports the unsupported format`() {
        val message = AttachmentInputRules.unmappableAttachmentMessage(listOf("image/gif"), hasText = false)

        assertEquals(
            "پیوست انتخاب‌شده پشتیبانی نمی‌شود؛ فرمت‌های مجاز: " +
                "image/png، image/jpeg، image/webp، text/plain، application/json، text/markdown، text/csv، application/xml",
            message,
        )
    }

    @Test
    fun `mime types are matched case-insensitively`() {
        assertTrue(AttachmentInputRules.isMappable("IMAGE/PNG"))
        assertTrue(AttachmentInputRules.isMappable("Text/Plain"))
        assertFalse(AttachmentInputRules.isMappable("image/gif"))
    }

    @Test
    fun `mime parameters and whitespace do not hide a mappable type`() {
        assertTrue(AttachmentInputRules.isMappable("image/png; charset=binary"))
        assertTrue(AttachmentInputRules.isMappable("  image/jpeg  "))
    }

    @Test
    fun `jpg alias is canonicalized to jpeg`() {
        assertEquals("image/jpeg", AttachmentInputRules.canonicalMime("image/jpg"))
        assertEquals("image/jpeg", AttachmentInputRules.canonicalMime("IMAGE/JPG"))
        assertEquals("image/jpeg", AttachmentInputRules.canonicalMime("image/pjpeg"))
        assertEquals("image/png", AttachmentInputRules.canonicalMime("image/x-png"))
        assertTrue(AttachmentInputRules.isMappable("image/jpg"))
        assertEquals("image/jpeg", AttachmentInputRules.imageMimeOrNull("image/jpg"))
    }

    @Test
    fun `imageMimeOrNull keeps only images the runtime can carry`() {
        assertEquals("image/png", AttachmentInputRules.imageMimeOrNull("IMAGE/PNG"))
        assertEquals("image/webp", AttachmentInputRules.imageMimeOrNull("image/webp"))
        assertNull(AttachmentInputRules.imageMimeOrNull("image/gif"))
        assertNull(AttachmentInputRules.imageMimeOrNull("text/plain"))
        assertNull(AttachmentInputRules.imageMimeOrNull(""))
    }

    @Test
    fun `image rejection names the allowed formats for an unsupported mime`() {
        val message = AttachmentInputRules.imageRejectionMessage("image/gif", 100)

        assertTrue(message!!.contains("image/gif"))
        assertTrue(message.contains("image/png"))
        assertTrue(message.contains("image/jpeg"))
        assertTrue(message.contains("image/webp"))
    }

    @Test
    fun `image rejection covers empty and oversized images`() {
        assertTrue(AttachmentInputRules.imageRejectionMessage("image/png", 0)!!.contains("خالی"))
        assertNull(AttachmentInputRules.imageRejectionMessage("image/png", 1))
        assertNull(AttachmentInputRules.imageRejectionMessage("image/jpeg", AttachmentInputRules.MAX_MODEL_IMAGE_BYTES))
        val oversized = AttachmentInputRules.imageRejectionMessage("image/jpeg", AttachmentInputRules.MAX_MODEL_IMAGE_BYTES + 1)
        assertTrue(oversized!!.contains("۴ مگابایت"))
    }

    @Test
    fun `the runtime image cap matches the downscale target`() {
        // The compressor targets the model cap minus a margin, so a downscaled image is never
        // rejected here; if the runtime cap changes, this pins the mismatch.
        assertEquals(4 * 1024 * 1024, AttachmentInputRules.MAX_MODEL_IMAGE_BYTES)
        assertNull(
            AttachmentInputRules.imageRejectionMessage(
                "image/png",
                (ir.shopmanager.data.local.ImageCompressionPolicy.DEFAULT_TARGET_BYTES).toInt(),
            ),
        )
    }

    @Test
    fun `one mappable attachment is enough to send the message`() {
        assertNull(AttachmentInputRules.unmappableAttachmentMessage(listOf("image/gif", "image/png"), hasText = false))
    }

    @Test
    fun `text keeps the message sendable even when every attachment is unmappable`() {
        assertNull(AttachmentInputRules.unmappableAttachmentMessage(listOf("image/gif"), hasText = true))
    }

    @Test
    fun `a message without attachments has nothing to report`() {
        assertNull(AttachmentInputRules.unmappableAttachmentMessage(emptyList(), hasText = false))
        assertNull(AttachmentInputRules.unmappableAttachmentMessage(emptyList(), hasText = true))
    }

    @Test
    fun `vision capability mirrors the runtime heuristic`() {
        // Unknown or modern ids are treated as capable, like the runtime does.
        assertTrue(AttachmentInputRules.isModelKnownToAcceptImages("gpt-4o"))
        assertTrue(AttachmentInputRules.isModelKnownToAcceptImages("gemini-2.0-flash"))
        assertTrue(AttachmentInputRules.isModelKnownToAcceptImages(""))
        // Text-only ids are ruled out.
        assertFalse(AttachmentInputRules.isModelKnownToAcceptImages("gpt-3.5-turbo"))
        assertFalse(AttachmentInputRules.isModelKnownToAcceptImages("GPT-4"))
        assertFalse(AttachmentInputRules.isModelKnownToAcceptImages("gpt-4-0613"))
        assertFalse(AttachmentInputRules.isModelKnownToAcceptImages("gpt-4-0314"))
        // DeepSeek only on the vision-capable families.
        assertTrue(AttachmentInputRules.isModelKnownToAcceptImages("deepseek-v4"))
        assertTrue(AttachmentInputRules.isModelKnownToAcceptImages("deepseek-flash"))
        assertFalse(AttachmentInputRules.isModelKnownToAcceptImages("deepseek-reasoner"))
        assertFalse(AttachmentInputRules.isModelKnownToAcceptImages("deepseek-chat"))
    }

    @Test
    fun `text documents map like images`() {
        for (mime in listOf("text/plain", "application/json", "text/markdown", "text/csv", "application/xml")) {
            assertTrue(mime, AttachmentInputRules.isMappable(mime))
        }
    }
}
