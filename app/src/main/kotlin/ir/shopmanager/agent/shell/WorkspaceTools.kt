package ir.shopmanager.agent.shell

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.AppLogger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File

/**
 * File tools scoped to the agent workspace. Every path is resolved with
 * canonical paths and must stay under the workspace root, so symlinks and
 * ".." tricks cannot read or write outside it.
 *
 * `read` and `write` match OpenCode's tool names.
 */
class WorkspaceTools(
    workspaceDir: File,
    private val logger: AppLogger? = null,
    private val maxReadBytes: Long = MAX_READ_BYTES,
    private val maxWriteBytes: Int = MAX_WRITE_BYTES,
    private val maxOverwriteBytes: Long = MAX_OVERWRITE_BYTES,
    private val maxEntries: Int = MAX_ENTRIES,
) {
    private val root: File = workspaceDir.canonicalFile
    private val rootPrefix: String = root.path + File.separator

    init {
        if (!root.exists()) root.mkdirs()
    }

    fun all(): List<AgentTool> = listOf(listWorkspace(), readWorkspaceFile(), writeWorkspaceFile())

    /** Resolves [path] inside the root, or returns null when it escapes. */
    private fun resolve(path: String): File? {
        if (path.isBlank()) return null
        if (path.split('/', '\\').any { it == ".." }) return null
        val candidate = File(path)
        val resolved = if (candidate.isAbsolute) candidate else File(root, path)
        val canonical = try {
            resolved.canonicalFile
        } catch (e: Exception) {
            return null
        }
        val inside = canonical.path == root.path || canonical.path.startsWith(rootPrefix)
        return if (inside) canonical else null
    }

    private fun relative(file: File): String =
        file.path.removePrefix(rootPrefix).ifBlank { "." }

    private fun rejectsHidden(relativePath: String): Boolean =
        relativePath.split('/', '\\').any { it.startsWith(".") && it != "." }

    private class ListTool(
        private val owner: WorkspaceTools,
    ) : AgentTool {
        override val name = "workspace.list"
        override val description = "نمایش فایل‌های فضای کاری (مسیر نسبی و اندازه)، بدون فایل‌های پنهان. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val entries = mutableListOf<String>()
            var truncated = false
            fun walk(dir: File, depth: Int) {
                if (entries.size >= owner.maxEntries) {
                    truncated = true
                    return
                }
                val children = dir.listFiles()?.sortedBy { it.name } ?: return
                for (child in children) {
                    if (entries.size >= owner.maxEntries) {
                        truncated = true
                        return
                    }
                    if (child.name.startsWith(".")) continue
                    if (child.isDirectory) {
                        if (depth < MAX_DEPTH) walk(child, depth + 1)
                    } else {
                        entries += "${owner.relative(child)} | ${child.length()} bytes"
                    }
                }
            }
            walk(owner.root, 0)
            val body = entries.joinToString("\n").ifBlank { "فضای کاری خالی است." }
            return ToolResult(if (truncated) "$body\n… [فهرست بریده شد]" else body)
        }
    }

    private class ReadTool(
        private val owner: WorkspaceTools,
    ) : AgentTool {
        override val name = "read"
        override val description = "خواندن یک فایل متنی UTF-8 از فضای کاری با مسیر نسبی. مسیرهای خارج از فضای کاری و پوشه‌های پنهان مجاز نیستند."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی فایل داخل فضای کاری") }
            }
            putJsonArray("required") { add(JsonPrimitive("path")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val path = args["path"]?.jsonPrimitive?.content ?: return ToolResult("پارامتر path لازم است.", true)
            if (owner.rejectsHidden(path)) return ToolResult("پوشه‌ها و فایل‌های پنهان مجاز نیستند: $path", true)
            val file = owner.resolve(path) ?: return ToolResult("مسیر خارج از فضای کاری مجاز نیست: $path", true)
            if (!file.exists()) return ToolResult("فایلی در این مسیر نیست: $path", true)
            if (!file.isFile) return ToolResult("این مسیر فایل نیست: $path", true)
            if (file.length() > owner.maxReadBytes) {
                val text = file.inputStream().use { stream ->
                    val buffer = ByteArray(owner.maxReadBytes.toInt())
                    var total = 0
                    while (total < buffer.size) {
                        val read = stream.read(buffer, total, buffer.size - total)
                        if (read < 0) break
                        total += read
                    }
                    String(buffer, 0, total, Charsets.UTF_8)
                }
                return ToolResult("$text\n… [ادامهٔ فایل خوانده نشد: بزرگ‌تر از ${owner.maxReadBytes / 1024} کیلوبایت]")
            }
            return ToolResult(file.readText(Charsets.UTF_8))
        }

    }

    private class WriteTool(
        private val owner: WorkspaceTools,
    ) : AgentTool {
        override val name = "write"
        override val description = "نوشتن یک فایل متنی UTF-8 در فضای کاری؛ فقط داخل فضای کاری، بدون بازنویسی فایل‌های بزرگ. تغییر در فضای کاری."
        override val risk = RiskLevel.Medium
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی فایل داخل فضای کاری") }
                putJsonObject("content") { put("type", "string"); put("description", "محتوای متنی فایل") }
            }
            putJsonArray("required") {
                add(JsonPrimitive("path"))
                add(JsonPrimitive("content"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val path = args["path"]?.jsonPrimitive?.content ?: return ToolResult("پارامتر path لازم است.", true)
            val content = args["content"]?.jsonPrimitive?.content ?: return ToolResult("پارامتر content لازم است.", true)
            if (owner.rejectsHidden(path)) return ToolResult("پوشه‌ها و فایل‌های پنهان مجاز نیستند: $path", true)
            if (content.toByteArray(Charsets.UTF_8).size > owner.maxWriteBytes) {
                return ToolResult("محتوا بیش از حد مجاز است (حداکثر ${owner.maxWriteBytes / 1024} کیلوبایت).", true)
            }
            val file = owner.resolve(path) ?: return ToolResult("مسیر خارج از فضای کاری مجاز نیست: $path", true)
            if (file.isDirectory) return ToolResult("این مسیر یک پوشه است: $path", true)
            if (file.exists() && file.length() > owner.maxOverwriteBytes) {
                return ToolResult("بازنویسی فایل بزرگ‌تر از ${owner.maxOverwriteBytes / 1024} کیلوبایت مجاز نیست: $path", true)
            }
            val parent = file.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return ToolResult("ساخت پوشهٔ والد ممکن نشد: $path", true)
            }
            return try {
                file.writeText(content, Charsets.UTF_8)
                owner.logger?.i(TAG, "write ${owner.relative(file)} bytes=${content.length}")
                ToolResult("نوشته شد: ${owner.relative(file)} (${content.length} نویسه)")
            } catch (e: Exception) {
                ToolResult("نوشتن فایل ممکن نشد: ${e.message ?: "خطای ناشناخته"}", true)
            }
        }

        private companion object {
            const val TAG = "WorkspaceTools"
        }
    }

    private fun listWorkspace(): AgentTool = ListTool(this)
    private fun readWorkspaceFile(): AgentTool = ReadTool(this)
    private fun writeWorkspaceFile(): AgentTool = WriteTool(this)

    companion object {
        /** Defaults of the constructor limits; the app passes the configured values. */
        const val MAX_READ_BYTES = 64L * 1024
        const val MAX_WRITE_BYTES = 128 * 1024
        const val MAX_OVERWRITE_BYTES = 256L * 1024
        const val MAX_ENTRIES = 200
        private const val MAX_DEPTH = 12
    }
}
