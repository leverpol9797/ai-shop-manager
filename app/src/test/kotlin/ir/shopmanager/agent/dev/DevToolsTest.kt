package ir.shopmanager.agent.dev

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DevToolsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun workspace(): DeveloperWorkspace = DeveloperWorkspace(temp.newFolder("ws"))

    private fun tools(workspace: DeveloperWorkspace): Map<String, AgentTool> =
        DevTools(workspace).all().associateBy { it.name }

    private fun obj(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private fun file(root: File, name: String, text: String): File =
        File(root, name).apply { parentFile?.mkdirs(); writeText(text) }

    @Test
    fun `read list and search work inside the workspace`() = runTest {
        val root = temp.newFolder("ws")
        file(root, "docs/notes.txt", "سلام دنیا\nsecond line\n")
        file(root, "src/Main.kt", "fun main() = println(\"hello\")\n")
        val tools = tools(DeveloperWorkspace(root))

        val read = tools.getValue("dev.read").execute(obj("path" to "docs/notes.txt"))
        assertFalse(read.isError)
        assertTrue(read.content.contains("سلام دنیا"))

        val list = tools.getValue("dev.list").execute(obj())
        assertFalse(list.isError)
        assertTrue(list.content.contains("docs/notes.txt"))
        assertTrue(list.content.contains("src/Main.kt"))

        val search = tools.getValue("dev.search").execute(obj("query" to "SECOND"))
        assertFalse(search.isError)
        assertTrue(search.content.contains("docs/notes.txt:2:"))
    }

    @Test
    fun `search skips binary files`() = runTest {
        val root = temp.newFolder("ws")
        File(root, "blob.bin").writeBytes(byteArrayOf(0, 1, 2, 'n'.code.toByte(), 0, 4))
        file(root, "text.txt", "needle here\n")
        val tools = tools(DeveloperWorkspace(root))

        val result = tools.getValue("dev.search").execute(obj("query" to "needle"))

        assertFalse(result.isError)
        assertTrue(result.content.contains("text.txt:1:"))
        assertFalse(result.content.contains("blob.bin"))
    }

    @Test
    fun `path escape is rejected`() = runTest {
        val root = temp.newFolder("ws")
        file(root, "inside.txt", "ok\n")
        val workspace = DeveloperWorkspace(root)
        val tools = tools(workspace)

        assertEquals(null, workspace.resolve("../outside.txt"))
        assertEquals(null, workspace.resolve("/etc/passwd"))
        assertEquals(null, workspace.resolve(".hidden/secret.txt"))

        val result = tools.getValue("dev.read").execute(obj("path" to "../outside.txt"))
        assertTrue(result.isError)
        assertTrue(result.content.contains("خارج از فضای کاری"))
    }

    @Test
    fun `patch preview does not write`() = runTest {
        val root = temp.newFolder("ws")
        val target = file(root, "app.txt", "one\ntwo\nthree\n")
        val before = target.readText()
        val diff = UnifiedDiff.create("app.txt", before, "one\nTWO\nthree\n")
        val workspace = DeveloperWorkspace(root)
        val tools = tools(workspace)

        val result = tools.getValue("dev.preview_patch").execute(obj("path" to "app.txt", "diff" to diff))

        assertFalse(result.isError)
        assertTrue(result.content.contains("هش فعلی: ${workspace.hash("app.txt")}"))
        assertTrue(result.content.contains("+TWO"))
        assertEquals(before, target.readText())
    }

    @Test
    fun `apply with the correct hash writes and returns counts`() = runTest {
        val root = temp.newFolder("ws")
        val target = file(root, "app.txt", "one\ntwo\nthree\n")
        val workspace = DeveloperWorkspace(root)
        val hash = workspace.hash("app.txt")
        assertNotNull(hash)
        val diff = UnifiedDiff.create("app.txt", target.readText(), "one\nTWO\nthree\n")
        val tools = tools(workspace)

        val result = tools.getValue("dev.apply_patch")
            .execute(obj("path" to "app.txt", "diff" to diff, "expectedHash" to hash!!))

        assertFalse(result.isError)
        assertTrue(result.content.contains("+1/-1"))
        assertEquals("one\nTWO\nthree\n", target.readText())
        assertEquals(workspace.hash("app.txt"), hashOf(target.readText()))
    }

    @Test
    fun `apply with a stale hash refuses and leaves the file unchanged`() = runTest {
        val root = temp.newFolder("ws")
        val target = file(root, "app.txt", "one\ntwo\nthree\n")
        val workspace = DeveloperWorkspace(root)
        val diff = UnifiedDiff.create("app.txt", target.readText(), "one\nTWO\nthree\n")
        file(root, "app.txt", "one\ntwo\nthree\nchanged by someone else\n")
        val current = target.readText()
        val tools = tools(workspace)

        val result = tools.getValue("dev.apply_patch")
            .execute(obj("path" to "app.txt", "diff" to diff, "expectedHash" to "0000deadbeef"))

        assertTrue(result.isError)
        assertTrue(result.content.contains("تغییر کرده"))
        assertEquals(current, target.readText())
    }

    @Test
    fun `missing arguments are errors`() = runTest {
        val tools = tools(workspace())

        val read = tools.getValue("dev.read").execute(obj())
        assertTrue(read.isError)
        assertTrue(read.content.contains("path"))

        val preview = tools.getValue("dev.preview_patch").execute(obj("path" to "x.txt"))
        assertTrue(preview.isError)
        assertTrue(preview.content.contains("diff"))

        val apply = tools.getValue("dev.apply_patch").execute(obj("path" to "x.txt", "diff" to "--- a/x\n+++ b/x\n@@ -1 +1 @@\n-a\n+b\n"))
        assertTrue(apply.isError)
        assertTrue(apply.content.contains("expectedHash"))
    }

    @Test
    fun `tool risk levels match the diff-before-apply flow`() {
        val tools = tools(workspace())

        assertEquals(RiskLevel.Low, tools.getValue("dev.list").risk)
        assertEquals(RiskLevel.Low, tools.getValue("dev.read").risk)
        assertEquals(RiskLevel.Low, tools.getValue("dev.search").risk)
        assertEquals(RiskLevel.Medium, tools.getValue("dev.preview_patch").risk)
        assertEquals(RiskLevel.High, tools.getValue("dev.apply_patch").risk)
        assertEquals(5, tools.size)
    }

    @Test
    fun `atomic write leaves no temp files`() = runTest {
        val root = temp.newFolder("ws")
        val target = file(root, "app.txt", "a\nb\n")
        val workspace = DeveloperWorkspace(root)
        val hash = workspace.hash("app.txt")!!
        val diff = UnifiedDiff.create("app.txt", target.readText(), "a\nB\n")
        tools(workspace).getValue("dev.apply_patch")
            .execute(obj("path" to "app.txt", "diff" to diff, "expectedHash" to hash))

        val leftovers = root.walkTopDown().filter { it.isFile && it.name != "app.txt" }.toList()
        assertTrue("unexpected temp files: $leftovers", leftovers.isEmpty())
        assertEquals("a\nB\n", target.readText())
    }

    private fun hashOf(text: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
