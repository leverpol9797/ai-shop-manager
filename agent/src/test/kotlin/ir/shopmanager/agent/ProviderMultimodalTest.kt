package ir.shopmanager.agent

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/** Wire-format tests for image and text-file attachments (OpenAI content parts). */
class ProviderMultimodalTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client() = OpenAiCompatibleClient()

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    /** Sends one user message and returns the parsed JSON body of the recorded request. */
    private suspend fun sendAndReadBody(message: ChatMessage): JsonObject {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: [DONE]\n\n"),
        )
        client().chat(
            baseUrl = baseUrl(),
            apiKey = "sk_test",
            model = "test-model",
            messages = listOf(message),
            tools = emptyList(),
        ).toList()
        val request = server.takeRequest()
        return Json.parseToJsonElement(request.body.readUtf8()).jsonObject
    }

    /** The `content` field of the single message in the recorded body. */
    private fun JsonObject.singleContent() =
        this["messages"]!!.jsonArray.single().jsonObject["content"]!!

    private fun ChatMessage.userWith(vararg attachments: MessageAttachment) =
        ChatMessage(Role.User, "سلام", attachments = attachments.toList())

    @Test
    fun `image attachment becomes an image_url data part after the text part`() = runTest {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val body = sendAndReadBody(
            ChatMessage(
                Role.User,
                "این تصویر چیست؟",
                attachments = listOf(MessageAttachment("image/png", png, "shot.png")),
            ),
        )

        val parts = body.singleContent().jsonArray
        assertEquals(2, parts.size)
        assertEquals("text", parts[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("این تصویر چیست؟", parts[0].jsonObject["text"]!!.jsonPrimitive.content)

        val image = parts[1].jsonObject
        assertEquals("image_url", image["type"]!!.jsonPrimitive.content)
        val url = image["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        assertTrue(url.startsWith("data:image/png;base64,"))
        assertEquals(Base64.getEncoder().encodeToString(png), url.removePrefix("data:image/png;base64,"))
    }

    @Test
    fun `text attachment is appended as a text part with a file header`() = runTest {
        val body = sendAndReadBody(
            ChatMessage(
                Role.User,
                "این فایل را خلاصه کن",
                attachments = listOf(MessageAttachment("text/plain", "خط اول\nخط دوم".toByteArray(), "notes.txt")),
            ),
        )

        val parts = body.singleContent().jsonArray
        assertEquals(2, parts.size)
        assertEquals("text", parts[0].jsonObject["type"]!!.jsonPrimitive.content)
        val fileText = parts[1].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(fileText.startsWith("\n\n--- فایل: notes.txt ---\n"))
        assertTrue(fileText.endsWith("خط اول\nخط دوم"))
    }

    @Test
    fun `unsupported mime is skipped with a notice`() = runTest {
        val body = sendAndReadBody(
            ChatMessage(
                Role.User,
                "ببین",
                attachments = listOf(MessageAttachment("application/pdf", byteArrayOf(1, 2, 3), "doc.pdf")),
            ),
        )

        val parts = body.singleContent().jsonArray
        assertEquals(2, parts.size)
        val notice = parts[1].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(notice.contains("doc.pdf"))
        assertTrue(notice.contains("application/pdf"))
        assertTrue(notice.contains("پشتیبانی نمی‌شود"))
    }

    @Test
    fun `plain text message still serializes as a simple string`() = runTest {
        val body = sendAndReadBody(ChatMessage(Role.User, "سلام ساده"))

        val content = body.singleContent()
        assertTrue(content is kotlinx.serialization.json.JsonPrimitive)
        assertEquals("سلام ساده", content.jsonPrimitive.content)
    }

    @Test
    fun `MessageAttachment equality compares bytes by content`() {
        val first = MessageAttachment("image/png", byteArrayOf(1, 2, 3), "a.png")
        val sameContent = MessageAttachment("image/png", byteArrayOf(1, 2, 3), "a.png")
        val differentBytes = MessageAttachment("image/png", byteArrayOf(1, 2, 4), "a.png")
        val differentName = MessageAttachment("image/png", byteArrayOf(1, 2, 3), "b.png")

        assertEquals(first, sameContent)
        assertEquals(first.hashCode(), sameContent.hashCode())
        assertNotEquals(first, differentBytes)
        assertNotEquals(first, differentName)
        assertFalse(first.toString().contains("image/png;base64"))
    }
}
