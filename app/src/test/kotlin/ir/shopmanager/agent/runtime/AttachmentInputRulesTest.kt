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
    fun `text documents map like images`() {
        for (mime in listOf("text/plain", "application/json", "text/markdown", "text/csv", "application/xml")) {
            assertTrue(mime, AttachmentInputRules.isMappable(mime))
        }
    }
}
