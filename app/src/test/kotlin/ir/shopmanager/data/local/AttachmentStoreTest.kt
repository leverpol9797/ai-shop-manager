package ir.shopmanager.data.local

import ir.shopmanager.core.common.Outcome
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Filesystem tests of [AttachmentStore] with a configurable image cap: the stored byte cap must
 * follow the constructor argument (the configured «سقف حجم پیوست تصویری»), not the constant.
 */
class AttachmentStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun image(size: Int) = ByteArray(size) { it.toByte() }

    private suspend fun save(store: AttachmentStore, size: Int) =
        store.save(ByteArrayInputStream(image(size)), "photo.png", "image/png")

    @Test
    fun `save accepts an image up to the configured cap`() = runTest {
        val cap = 64L * 1024
        val store = AttachmentStore(temp.newFolder("attachments"), maxImageBytes = cap)

        val result = save(store, cap.toInt())

        assertTrue(result is Outcome.Ok)
        assertEquals(cap, (result as Outcome.Ok).value.sizeBytes)
    }

    @Test
    fun `save rejects an image over the configured cap with a persian error`() = runTest {
        val cap = 64L * 1024
        val store = AttachmentStore(temp.newFolder("attachments"), maxImageBytes = cap)

        val result = save(store, cap.toInt() + 1)

        assertTrue(result is Outcome.Err)
        assertTrue((result as Outcome.Err).error.messageFa.contains("مگابایت"))
    }

    @Test
    fun `a larger configured cap accepts what the default cap rejected`() = runTest {
        val oversized = (AttachmentPolicy.MAX_IMAGE_BYTES + 1).toInt()
        val strict = AttachmentStore(temp.newFolder("strict"))
        val generous = AttachmentStore(
            temp.newFolder("generous"),
            maxImageBytes = AttachmentPolicy.maxImageBytes(20),
        )

        assertTrue(save(strict, oversized) is Outcome.Err)
        assertTrue(save(generous, oversized) is Outcome.Ok)
    }

    @Test
    fun `readBytes enforces the cap of the store that reads`() = runTest {
        val root = temp.newFolder("attachments")
        val writer = AttachmentStore(root, maxImageBytes = 64L * 1024)
        val ref = (save(writer, 32 * 1024) as Outcome.Ok).value

        assertNotNull(writer.readBytes(ref))
        // The same file read through a stricter store is refused instead of being truncated.
        assertNull(AttachmentStore(root, maxImageBytes = 16L * 1024).readBytes(ref))
    }

    @Test
    fun `a per-call cap overrides the store cap for save and read`() = runTest {
        val store = AttachmentStore(temp.newFolder("attachments"), maxImageBytes = 16L * 1024)

        // The store cap is tiny, but the call that accepted the 20 MB setting can raise it.
        val saved = store.save(
            ByteArrayInputStream(image(64 * 1024)),
            "photo.png",
            "image/png",
            maxImageBytes = 64L * 1024,
        )
        assertTrue(saved is Outcome.Ok)
        val ref = (saved as Outcome.Ok).value
        assertNull(store.readBytes(ref))
        assertNotNull(store.readBytes(ref, maxImageBytes = 64L * 1024))
    }

    @Test
    fun `default constructor keeps the constant cap`() = runTest {
        val store = AttachmentStore(temp.newFolder("attachments"))

        assertTrue(save(store, AttachmentPolicy.MAX_IMAGE_BYTES.toInt()) is Outcome.Ok)
        assertTrue(save(store, (AttachmentPolicy.MAX_IMAGE_BYTES + 1).toInt()) is Outcome.Err)
    }

    @Test
    fun `text attachments keep their own cap regardless of the image cap`() = runTest {
        val store = AttachmentStore(temp.newFolder("attachments"), maxImageBytes = 1L)

        val result = store.save(
            ByteArrayInputStream(ByteArray(1024)),
            "notes.txt",
            "text/plain",
        )

        assertTrue(result is Outcome.Ok)
    }

    @Test
    fun `saved image is listed with its metadata`() = runTest {
        val store = AttachmentStore(temp.newFolder("attachments"), maxImageBytes = 64L * 1024)
        val saved = (save(store, 1024) as Outcome.Ok).value

        val listed = store.list().single()

        assertEquals(saved.id, listed.id)
        assertEquals("image/png", listed.mimeType)
        assertEquals(AttachmentRef.Kind.Image, listed.kind)
        assertTrue(File(listed.localPath).isFile)
        assertTrue(store.metadata(listed).startsWith("عکس:"))
    }
}
