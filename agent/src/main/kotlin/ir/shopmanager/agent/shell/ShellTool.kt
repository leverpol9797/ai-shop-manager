package ir.shopmanager.agent.shell

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Sandboxed terminal: runs one allowlisted, read-only command inside the agent workspace.
 * It is never a shell: the command is a simple binary name, arguments are passed as an
 * array, and [ShellPolicy] rejects anything that could escape or chain commands.
 * The process gets a minimal environment (PATH only) so app secrets never leak to it.
 *
 * The name `shell` matches OpenCode's tool name.
 */
class ShellTool(
    private val workspaceDir: File,
    private val policy: ShellPolicy = ShellPolicy.default(),
    private val logger: AppLogger? = null,
    private val executableDir: String = "/system/bin",
) : AgentTool {
    override val name = "shell"

    override val description =
        "اجرای یک دستور خواندنی مجاز (ls، cat، head، tail، wc، grep، find، stat، du، date، uname، id، pwd، echo، printf) " +
            "در فضای کاری عامل. محدودیت‌ها: بدون پوسته و زنجیرهٔ دستور، بدون شبکه، بدون تغییر یا حذف فایل، " +
            "همهٔ مسیرها باید داخل فضای کاری باشند و خروجی محدود است."

    override val risk = RiskLevel.High

    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("command") {
                put("type", "string")
                put("description", "نام سادهٔ دستور، مثلاً ls یا grep")
            }
            putJsonObject("args") {
                put("type", "array")
                put("description", "پارامترهای دستور؛ هر مسیر باید داخل فضای کاری باشد")
                putJsonObject("items") { put("type", "string") }
            }
        }
        putJsonArray("required") { add(JsonPrimitive("command")) }
    }

    override suspend fun execute(args: JsonObject): ToolResult {
        val command = args["command"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (command.isEmpty()) return ToolResult("پارامتر command لازم است.", true)

        val argsElement = args["args"]
        if (argsElement != null && argsElement !is JsonArray) {
            return ToolResult("پارامتر args باید آرایه‌ای از رشته‌ها باشد.", true)
        }
        val argList = mutableListOf<String>()
        for (element in (argsElement as? JsonArray).orEmpty()) {
            val value = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return ToolResult("هر عضو args باید رشته باشد.", true)
            argList += value
        }

        if (!workspaceDir.exists()) workspaceDir.mkdirs()

        return when (val check = policy.validate(command, argList, workspaceDir)) {
            is ShellCheck.Rejected -> {
                logger?.w(TAG, "rejected $command: ${check.reasonFa}")
                ToolResult(check.reasonFa, true)
            }
            ShellCheck.Ok -> run(command, argList)
        }
    }

    /** Starts the process, drains its output on a worker thread, and enforces the timeout. */
    private suspend fun run(command: String, args: List<String>): ToolResult = withContext(Dispatchers.IO) {
        val process = try {
            ProcessBuilder(listOf(command) + args)
                .directory(workspaceDir)
                .redirectErrorStream(true)
                .apply {
                    // Minimal environment: no inherited API keys, tokens or other app secrets.
                    environment().clear()
                    environment()["PATH"] = "$executableDir:/system/bin"
                }
                .start()
        } catch (e: Exception) {
            logger?.w(TAG, "spawn failed $command: ${e.message}")
            return@withContext ToolResult("اجرای دستور ممکن نشد: ${e.message ?: "خطای ناشناخته"}", true)
        }

        // No interactive input: close stdin so a command can never wait for the user.
        runCatching { process.outputStream.close() }

        val captured = AtomicReference("")
        val reader = thread(name = "terminal-exec-reader", isDaemon = true) {
            captured.set(readBounded(process.inputStream, policy.maxOutputBytes))
        }

        val finished = try {
            process.waitFor(policy.timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        if (!finished) {
            process.destroyForcibly()
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
            reader.join(READER_JOIN_MS)
            logger?.w(TAG, "timeout $command")
            return@withContext ToolResult("زمان اجرا به پایان رسید.", true)
        }

        reader.join(READER_JOIN_MS)
        val code = process.exitValue()
        // Only the command and exit code are logged: never the environment or file contents.
        logger?.i(TAG, "exec $command exit=$code")
        ToolResult("exit=$code\n${captured.get()}")
    }

    /**
     * Reads at most [maxBytes] of UTF-8 output but keeps draining the stream, so the child
     * never blocks on a full pipe. A truncation marker is appended when the cap is hit.
     */
    private fun readBounded(stream: InputStream, maxBytes: Int): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        var truncated = false
        stream.use { input ->
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                val room = maxBytes - buffer.size()
                if (room <= 0) {
                    truncated = true
                } else if (read > room) {
                    buffer.write(chunk, 0, room)
                    truncated = true
                } else {
                    buffer.write(chunk, 0, read)
                }
            }
        }
        val text = buffer.toByteArray().toString(Charsets.UTF_8)
        return if (truncated) text + "… [خروجی بریده شد]" else text
    }

    private companion object {
        const val TAG = "ShellTool"
        const val READER_JOIN_MS = 2000L
    }
}
