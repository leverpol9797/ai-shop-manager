package ir.shopmanager.agent.self

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class MemoryToolsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun obj(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private fun tools(store: MemoryStore): Map<String, AgentTool> =
        MemoryTools(store).all().associateBy { it.name }

    @Test
    fun `save then read roundtrip`() {
        val store = MemoryStore(temp.newFolder("mem"))

        val entry = store.save("اولین یادداشت")
        val text = store.read()

        assertTrue(text.contains("اولین یادداشت"))
        assertTrue(text.contains(entry.timestamp))
        // Timestamp is ISO-8601 and can be parsed back.
        assertEquals(entry.timestamp, Instant.parse(entry.timestamp).toString())
        assertTrue(text.startsWith("- "))
    }

    @Test
    fun `save appends instead of overwriting`() {
        val store = MemoryStore(temp.newFolder("mem"))

        store.save("یکی")
        store.save("دو")

        val lines = store.read().trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].endsWith("یکی"))
        assertTrue(lines[1].endsWith("دو"))
    }

    @Test
    fun `read on an empty store returns the Persian placeholder`() {
        val store = MemoryStore(temp.newFolder("mem"))

        assertEquals(MemoryStore.EMPTY_FA, store.read())
    }

    @Test
    fun `clear removes the content`() {
        val store = MemoryStore(temp.newFolder("mem"))
        store.save("چیزی برای پاک‌شدن")

        store.clear()

        assertEquals(MemoryStore.EMPTY_FA, store.read())
    }

    @Test
    fun `rotation moves the old file to memory1 when over the cap`() {
        val dir = temp.newFolder("mem")
        val store = MemoryStore(dir, maxBytes = 300)

        store.save("x".repeat(200))
        store.save("y".repeat(200))

        val main = File(dir, MemoryStore.MAIN_NAME)
        val backup = File(dir, MemoryStore.ROTATED_NAME)
        assertTrue(backup.exists())
        assertTrue(main.exists())
        assertTrue(backup.readText(Charsets.UTF_8).contains("x".repeat(200)))
        assertTrue(store.read().contains("y".repeat(200)))
        assertFalse(store.read().contains("x".repeat(200)))
    }

    @Test
    fun `rotation keeps the current file under the cap`() {
        val dir = temp.newFolder("mem")
        val maxBytes = 400
        val store = MemoryStore(dir, maxBytes = maxBytes)

        repeat(5) { i -> store.save("note-$i " + "n".repeat(60)) }

        // Each line is well under the cap, so the current file never exceeds it.
        assertTrue(File(dir, MemoryStore.MAIN_NAME).length() <= maxBytes.toLong())
        assertTrue(File(dir, MemoryStore.ROTATED_NAME).exists())
    }

    @Test
    fun `store canonicalizes the directory and stays inside it`() {
        val dir = temp.newFolder("mem")
        val outside = temp.newFile("outside.md").also { it.writeText("secret") }
        val store = MemoryStore(File(dir, ".."))

        store.save("سلام")

        // ".." is canonicalized once: files land in the canonical root, never beside it.
        assertTrue(File(dir.parentFile, MemoryStore.MAIN_NAME).exists())
        assertFalse(File(dir, MemoryStore.MAIN_NAME).exists())
        assertEquals("secret", outside.readText())

        store.clear()
        assertFalse(File(dir.parentFile, MemoryStore.MAIN_NAME).exists())
        assertEquals("secret", outside.readText())
    }

    @Test
    fun `only memory files are created in the directory`() {
        val dir = temp.newFolder("mem")
        val store = MemoryStore(dir)

        store.save("یک")
        store.save("دو")
        store.clear()
        store.save("سه")

        val names = dir.listFiles()!!.map { it.name }.toSet()
        assertTrue(names.all { it == MemoryStore.MAIN_NAME || it == MemoryStore.ROTATED_NAME })
    }

    @Test
    fun `memory save rejects a note longer than the limit without writing`() = runTest {
        val dir = temp.newFolder("mem")
        val store = MemoryStore(dir)
        val save = tools(store).getValue("memory.save")

        val result = save.execute(obj("note" to "x".repeat(MemoryTools.MAX_NOTE_CHARS + 1)))

        assertTrue(result.isError)
        assertEquals(MemoryStore.EMPTY_FA, store.read())
    }

    @Test
    fun `memory save accepts a note at the limit`() = runTest {
        val store = MemoryStore(temp.newFolder("mem"))
        val save = tools(store).getValue("memory.save")

        val result = save.execute(obj("note" to "x".repeat(MemoryTools.MAX_NOTE_CHARS)))

        assertFalse(result.isError)
        assertTrue(store.read().contains("x".repeat(100)))
    }

    @Test
    fun `memory read returns what save wrote through the tools`() = runTest {
        val all = tools(MemoryStore(temp.newFolder("mem")))

        all.getValue("memory.save").execute(obj("note" to "یادداشت از ابزار"))
        val read = all.getValue("memory.read").execute(JsonObject(emptyMap()))

        assertFalse(read.isError)
        assertTrue(read.content.contains("یادداشت از ابزار"))
    }

    @Test
    fun `memory save without a note is an error`() = runTest {
        val save = tools(MemoryStore(temp.newFolder("mem"))).getValue("memory.save")

        val result = save.execute(JsonObject(emptyMap()))

        assertTrue(result.isError)
    }

    @Test
    fun `declares expected risks`() {
        val all = tools(MemoryStore(temp.newFolder("mem")))

        assertEquals(RiskLevel.Medium, all.getValue("memory.save").risk)
        assertEquals(RiskLevel.Low, all.getValue("memory.read").risk)
    }

    @Test
    fun `descriptions mark memory as user data not instructions`() {
        val all = tools(MemoryStore(temp.newFolder("mem")))

        assertTrue(all.getValue("memory.save").description.contains("نه دستور"))
        assertTrue(all.getValue("memory.read").description.contains("نه دستور"))
    }
}
