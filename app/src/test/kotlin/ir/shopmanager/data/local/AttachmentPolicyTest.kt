package ir.shopmanager.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentPolicyTest {

    private val id = "0f8fad5b-d9cb-469f-a165-70867728950e"

    @Test
    fun `kindOf classifies image text and other mimes`() {
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("image/png"))
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("image/jpeg"))
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("image/webp"))
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("image/gif"))
        assertEquals(AttachmentRef.Kind.Text, AttachmentPolicy.kindOf("text/plain"))
        assertEquals(AttachmentRef.Kind.Text, AttachmentPolicy.kindOf("application/json"))
        assertEquals(AttachmentRef.Kind.Text, AttachmentPolicy.kindOf("text/markdown"))
        assertEquals(AttachmentRef.Kind.Text, AttachmentPolicy.kindOf("text/csv"))
        assertEquals(AttachmentRef.Kind.Text, AttachmentPolicy.kindOf("application/xml"))
        assertEquals(AttachmentRef.Kind.Other, AttachmentPolicy.kindOf("application/pdf"))
        assertEquals(AttachmentRef.Kind.Other, AttachmentPolicy.kindOf("application/octet-stream"))
        assertEquals(AttachmentRef.Kind.Other, AttachmentPolicy.kindOf(""))
        // Parameters and casing do not change the classification.
        assertEquals(AttachmentRef.Kind.Text, AttachmentPolicy.kindOf("text/plain; charset=utf-8"))
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("IMAGE/PNG"))
    }

    @Test
    fun `normalize folds aliases parameters and casing`() {
        assertEquals("image/jpeg", AttachmentPolicy.normalize("image/jpg"))
        assertEquals("image/jpeg", AttachmentPolicy.normalize("IMAGE/JPEG; charset=binary"))
        assertEquals("image/png", AttachmentPolicy.normalize("image/x-png"))
        assertEquals("image/png", AttachmentPolicy.normalize("  Image/PNG  "))
        assertEquals("application/json", AttachmentPolicy.normalize("application/json"))
        assertEquals("", AttachmentPolicy.normalize(""))
    }

    @Test
    fun `jpg alias is classified as an image`() {
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("image/jpg"))
        assertEquals(AttachmentRef.Kind.Image, AttachmentPolicy.kindOf("image/pjpeg"))
        assertNull(AttachmentPolicy.validate("image/jpg", 1_000L))
    }

    @Test
    fun `validate accepts allowed mimes within their limits`() {
        assertNull(AttachmentPolicy.validate("image/png", 1_000L))
        assertNull(AttachmentPolicy.validate("text/plain", 1_000L))
    }

    @Test
    fun `validate accepts exactly the maximum size`() {
        assertNull(AttachmentPolicy.validate("image/jpeg", AttachmentPolicy.MAX_IMAGE_BYTES))
        assertNull(AttachmentPolicy.validate("application/json", AttachmentPolicy.MAX_TEXT_BYTES))
    }

    @Test
    fun `validate rejects oversized images`() {
        val error = AttachmentPolicy.validate("image/png", AttachmentPolicy.MAX_IMAGE_BYTES + 1)
        assertNotNull(error)
        assertTrue(error!!.contains("مگابایت"))
    }

    @Test
    fun `validate rejects oversized text files`() {
        val error = AttachmentPolicy.validate("text/plain", AttachmentPolicy.MAX_TEXT_BYTES + 1)
        assertNotNull(error)
        assertTrue(error!!.contains("مگابایت"))
    }

    @Test
    fun `validate rejects disallowed mimes and negative sizes`() {
        assertNotNull(AttachmentPolicy.validate("application/pdf", 10L))
        assertNotNull(AttachmentPolicy.validate("application/octet-stream", 10L))
        assertNotNull(AttachmentPolicy.validate("image/png", -1L))
    }

    @Test
    fun `safeFileName strips path traversal and control chars`() {
        val fromDots = AttachmentPolicy.safeFileName("../../etc/passwd", "text/plain", id)
        assertTrue(fromDots.contains('/').not())
        assertTrue(fromDots.startsWith("passwd"))

        val withControl = AttachmentPolicy.safeFileName("bad\u0000na\u0007me.txt", "text/plain", id)
        assertTrue(withControl.none { it.isISOControl() })
        assertTrue(withControl.contains("badname"))

        val backslash = AttachmentPolicy.safeFileName("""C:\temp\shot.png""", "image/png", id)
        assertTrue(backslash.contains('\\').not())
        assertTrue(backslash.contains(':').not())
    }

    @Test
    fun `safeFileName keeps the extension implied by the mime`() {
        assertEquals("photo.png", AttachmentPolicy.safeFileName("photo.jpg", "image/png", id))
        assertEquals("data.json", AttachmentPolicy.safeFileName("data", "application/json", id))
        assertEquals("notes.md", AttachmentPolicy.safeFileName("notes.txt", "text/markdown", id))
        assertEquals("report.xml", AttachmentPolicy.safeFileName("report.xml", "application/xml", id))
    }

    @Test
    fun `safeFileName caps the length and falls back to the id`() {
        val longName = "a".repeat(300) + ".txt"
        val capped = AttachmentPolicy.safeFileName(longName, "text/plain", id)
        assertTrue(capped.length <= 100)
        assertTrue(capped.endsWith(".txt"))

        val fallback = AttachmentPolicy.safeFileName(null, "image/png", id)
        assertEquals("$id.png", fallback)
        assertEquals("$id.txt", AttachmentPolicy.safeFileName("   ", "text/plain", id))
    }
}
