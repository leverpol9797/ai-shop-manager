package ir.shopmanager.agent.shell

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ShellPolicyTest {
    private val root = File(System.getProperty("java.io.tmpdir"))

    @Test
    fun `denied command is rejected even when also allowed`() {
        val policy = ShellPolicy(allowedCommands = ShellPolicy.DEFAULT_ALLOWED + "rm")
        val check = policy.validate("rm", listOf("-rf", "data"), root)
        assertTrue(check is ShellCheck.Rejected)
    }

    @Test
    fun `command outside the allowlist is rejected`() {
        val check = ShellPolicy.default().validate("nano", emptyList(), root)
        assertTrue(check is ShellCheck.Rejected)
    }

    @Test
    fun `shell metacharacters in args are rejected`() {
        val check = ShellPolicy.default().validate("cat", listOf("x; rm -rf /"), root)
        assertTrue(check is ShellCheck.Rejected)
    }

    @Test
    fun `parent traversal escaping the workspace is rejected`() {
        val check = ShellPolicy.default().validate("cat", listOf("../../etc/passwd"), root)
        assertTrue(check is ShellCheck.Rejected)
    }

    @Test
    fun `find exec that could delete files is rejected`() {
        val check = ShellPolicy.default().validate("find", listOf(".", "-exec", "rm", "{}", "+"), root)
        assertTrue(check is ShellCheck.Rejected)
    }

    @Test
    fun `command with a slash is rejected`() {
        val check = ShellPolicy.default().validate("bin/sh", emptyList(), root)
        assertTrue(check is ShellCheck.Rejected)
    }

    @Test
    fun `relative path and absolute path inside workspace are allowed`() {
        val workspace = File(root, "policy-ws").also { it.mkdirs() }
        val inside = File(workspace, "notes.txt").also { it.writeText("hi") }
        val policy = ShellPolicy.default()

        assertTrue(policy.validate("cat", listOf("notes.txt"), workspace) is ShellCheck.Ok)
        assertTrue(policy.validate("cat", listOf(inside.absolutePath), workspace) is ShellCheck.Ok)
        assertTrue(policy.validate("ls", emptyList(), workspace) is ShellCheck.Ok)
    }

    @Test
    fun `absolute path outside workspace is rejected`() {
        val workspace = File(root, "policy-ws2").also { it.mkdirs() }
        val outside = File(root, "outside-policy.txt").also { it.writeText("secret") }
        val check = ShellPolicy.default().validate("cat", listOf(outside.absolutePath), workspace)
        assertTrue(check is ShellCheck.Rejected)
    }
}

class ShellToolTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun args(command: String, vararg args: String): JsonObject =
        json.parseToJsonElement(
            """{"command":"$command","args":[${args.joinToString(",") { "\"$it\"" }}]}""",
        ).jsonObject

    /** The Linux test runner keeps common binaries in /bin. */
    private fun shellTool(workspace: File, policy: ShellPolicy = ShellPolicy.default()) =
        ShellTool(workspace, policy, executableDir = "/bin")

    @Test
    fun `runs echo inside the workspace`() = runTest {
        val workspace = temp.newFolder("ws")
        val result = shellTool(workspace).execute(args("echo", "hello"))

        assertFalse(result.isError)
        assertTrue(result.content.contains("hello"))
    }

    @Test
    fun `rejects rm and keeps the file`() = runTest {
        val workspace = temp.newFolder("ws")
        val victim = File(workspace, "keep.txt").also { it.writeText("safe") }
        val result = shellTool(workspace).execute(args("rm", "keep.txt"))

        assertTrue(result.isError)
        assertTrue(victim.exists())
    }

    @Test
    fun `timeout returns an error and kills the process`() = runTest {
        // `tail -f` never exits on its own, so the timeout path is deterministic.
        val workspace = temp.newFolder("ws")
        File(workspace, "log.txt").writeText("line\n")
        val result = shellTool(workspace, ShellPolicy(timeoutMs = 200)).execute(args("tail", "-f", "log.txt"))

        assertTrue(result.isError)
        assertTrue(result.content.contains("زمان اجرا"))
    }

    @Test
    fun `output is capped and marked when truncated`() = runTest {
        val workspace = temp.newFolder("ws")
        File(workspace, "big.txt").writeText("x".repeat(10_000))
        val result = shellTool(workspace, ShellPolicy(maxOutputBytes = 100)).execute(args("cat", "big.txt"))

        assertFalse(result.isError)
        assertTrue(result.content.contains("خروجی بریده شد"))
    }

    @Test
    fun `declares high risk and a schema`() {
        val tool: AgentTool = ShellTool(temp.newFolder("ws"))
        assertTrue(tool.risk == RiskLevel.High)
        assertTrue(tool.parameters.toString().contains("command"))
        assertTrue(tool.parameters.toString().contains("args"))
    }
}

class WorkspaceToolsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun tools(workspace: File): Map<String, AgentTool> =
        WorkspaceTools(workspace).all().associateBy { it.name }

    private fun obj(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    @Test
    fun `write then read roundtrip`() = runTest {
        val workspace = temp.newFolder("ws")
        val all = tools(workspace)

        val write = all.getValue("workspace.write").execute(obj("path" to "dir/a.txt", "content" to "سلام دنیا"))
        assertFalse(write.isError)

        val read = all.getValue("workspace.read").execute(obj("path" to "dir/a.txt"))
        assertFalse(read.isError)
        assertTrue(read.content.contains("سلام دنیا"))

        val listed = all.getValue("workspace.list").execute(JsonObject(emptyMap()))
        assertFalse(listed.isError)
        assertTrue(listed.content.contains("dir/a.txt"))
    }

    @Test
    fun `read outside the workspace is rejected`() = runTest {
        val workspace = temp.newFolder("ws")
        temp.newFile("outside.txt").writeText("secret")
        val read = tools(workspace).getValue("workspace.read").execute(obj("path" to "../outside.txt"))

        assertTrue(read.isError)
    }

    @Test
    fun `write outside the workspace is rejected`() = runTest {
        val workspace = temp.newFolder("ws")
        val write = tools(workspace).getValue("workspace.write").execute(obj("path" to "../evil.txt", "content" to "x"))

        assertTrue(write.isError)
    }

    @Test
    fun `hidden paths are rejected`() = runTest {
        val workspace = temp.newFolder("ws")
        val read = tools(workspace).getValue("workspace.read").execute(obj("path" to ".git/config"))

        assertTrue(read.isError)
    }

    @Test
    fun `declares expected risks`() {
        val all = tools(temp.newFolder("ws"))
        assertTrue(all.getValue("workspace.list").risk == RiskLevel.Low)
        assertTrue(all.getValue("workspace.read").risk == RiskLevel.Low)
        assertTrue(all.getValue("workspace.write").risk == RiskLevel.Medium)
    }
}
