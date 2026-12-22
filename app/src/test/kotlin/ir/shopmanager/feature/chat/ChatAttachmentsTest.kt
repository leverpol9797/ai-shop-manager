package ir.shopmanager.feature.chat

import ir.shopmanager.data.local.AttachmentRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests of the attachment helpers (no Compose): the vision hint applies exactly when
 * an image is queued, and its text stays the agreed Persian warning.
 */
class ChatAttachmentsTest {

    private fun ref(kind: AttachmentRef.Kind, name: String = "file") = AttachmentRef(
        id = name,
        fileName = name,
        mimeType = when (kind) {
            AttachmentRef.Kind.Image -> "image/png"
            AttachmentRef.Kind.Text -> "text/plain"
            AttachmentRef.Kind.Other -> "application/octet-stream"
        },
        sizeBytes = 10L,
        localPath = "/tmp/$name",
        kind = kind,
    )

    private val image = ref(AttachmentRef.Kind.Image, "photo.png")
    private val text = ref(AttachmentRef.Kind.Text, "notes.txt")
    private val other = ref(AttachmentRef.Kind.Other, "archive.bin")

    @Test
    fun `hasImageAttachment is true only when an image is queued`() {
        assertTrue(hasImageAttachment(listOf(image)))
        assertTrue(hasImageAttachment(listOf(text, image)))
        assertFalse(hasImageAttachment(listOf(text, other)))
        assertFalse(hasImageAttachment(emptyList()))
    }

    @Test
    fun `image kind is decided by the store kind, not the file name`() {
        assertTrue(image.isImageAttachment())
        assertFalse(text.isImageAttachment())
        // A text-looking name does not make a binary an image.
        assertFalse(other.copy(fileName = "fake.png").isImageAttachment())
    }

    @Test
    fun `vision hint text warns about the model capability`() {
        assertEquals(
            "عکس فقط به مدل‌های دارای قابلیت بینایی ارسال می‌شود؛ اگر مدل تصویر را نبیند، نام مدل را بررسی کنید.",
            IMAGE_VISION_HINT_FA,
        )
    }
}
