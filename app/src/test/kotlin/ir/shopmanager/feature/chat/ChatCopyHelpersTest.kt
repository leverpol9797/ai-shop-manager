package ir.shopmanager.feature.chat

import ir.shopmanager.data.local.AttachmentPolicy
import ir.shopmanager.data.local.AttachmentRef
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests of the drawer/copy helpers (no Compose runtime, no Android):
 * relative time formatting and transcript-to-plain-text.
 */
class ChatCopyHelpersTest {

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val now = 1_800_000_000_000L

    // ---------------------------------------------------------------------------------------
    // relativeTimeFa
    // ---------------------------------------------------------------------------------------

    @Test
    fun `under a minute is shown as just now`() {
        assertEquals("همین الان", relativeTimeFa(now - 30_000, now))
    }

    @Test
    fun `minutes hours and days use persian digits`() {
        assertEquals("۳ دقیقه پیش", relativeTimeFa(now - 3 * minute, now))
        assertEquals("۵۹ دقیقه پیش", relativeTimeFa(now - 59 * minute, now))
        assertEquals("۲ ساعت پیش", relativeTimeFa(now - 2 * hour, now))
        assertEquals("۲۳ ساعت پیش", relativeTimeFa(now - 23 * hour, now))
        assertEquals("۳ روز پیش", relativeTimeFa(now - 3 * day, now))
        assertEquals("۲۹ روز پیش", relativeTimeFa(now - 29 * day, now))
    }

    @Test
    fun `a future timestamp clamps to just now instead of a negative age`() {
        assertEquals("همین الان", relativeTimeFa(now + 5 * minute, now))
    }

    @Test
    fun `older entries fall back to a short jalali date with persian digits`() {
        // 2024-03-20T12:00Z is 1403/01/01 in Tehran; 40 days later the age exceeds the day range.
        val timestamp = 1_710_936_000_000L
        val text = relativeTimeFa(timestamp, timestamp + 40 * day, TimeZone.of("Asia/Tehran"))
        assertEquals("۱۴۰۳/۱/۱", text)
        assertFalse(text.contains("پیش"))
    }

    // ---------------------------------------------------------------------------------------
    // transcriptToText
    // ---------------------------------------------------------------------------------------

    private fun attachment(name: String) = AttachmentRef(
        id = "a1",
        fileName = name,
        mimeType = "text/plain",
        sizeBytes = 10,
        localPath = "/tmp/$name",
        kind = AttachmentPolicy.kindOf("text/plain"),
    )

    @Test
    fun `user and assistant messages are labelled and separated by a blank line`() {
        val text = transcriptToText(
            listOf(
                ChatItem.User("موجودی کتانی چند است؟"),
                ChatItem.Assistant("۱۲ عدد."),
            ),
        )
        assertEquals("کاربر: موجودی کتانی چند است؟\n\nدستیار: ۱۲ عدد.", text)
    }

    @Test
    fun `tool cards copy one summary line and never their arguments or results`() {
        val text = transcriptToText(
            listOf(
                ChatItem.ToolCall("inventory.get_by_sku", """{"sku":"HN-1025","token":"secret"}""", ToolStatus.Ok, """{"stock":12}"""),
            ),
        )
        assertEquals("ابزار inventory.get_by_sku: موفق", text)
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("HN-1025"))
    }

    @Test
    fun `tool statuses are translated`() {
        val text = transcriptToText(
            listOf(
                ChatItem.ToolCall("a.b", "", ToolStatus.Running),
                ChatItem.ToolCall("c.d", "", ToolStatus.Error),
            ),
        )
        assertEquals("ابزار a.b: در حال اجرا\n\nابزار c.d: خطا", text)
    }

    @Test
    fun `attachments contribute only their file name`() {
        val text = transcriptToText(listOf(ChatItem.User("این را بخوان", listOf(attachment("report.txt")))))
        assertEquals("کاربر: این را بخوان\nپیوست: report.txt", text)
    }

    @Test
    fun `empty bubbles are skipped and errors keep their text`() {
        val text = transcriptToText(
            listOf(
                ChatItem.Assistant(""),
                ChatItem.Error("شبکه قطع است"),
                ChatItem.Info("جلسه تازه شروع شد"),
            ),
        )
        assertEquals("خطا: شبکه قطع است\n\nجلسه تازه شروع شد", text)
    }

    @Test
    fun `an empty transcript yields an empty string`() {
        assertTrue(transcriptToText(emptyList()).isEmpty())
        assertTrue(transcriptToText(listOf(ChatItem.Assistant(" "))).isEmpty())
    }

    @Test
    fun `full transcript keeps the conversation order`() {
        val text = transcriptToText(
            listOf(
                ChatItem.User("سلام"),
                ChatItem.Assistant("سلام!"),
                ChatItem.ToolCall("time.now", "{}", ToolStatus.Ok),
            ),
        )
        val lines = text.split("\n\n")
        assertEquals(listOf("کاربر: سلام", "دستیار: سلام!", "ابزار time.now: موفق"), lines)
    }
}
