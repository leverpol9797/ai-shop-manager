package ir.shopmanager.agent.dev

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Developer tools backed by [DeveloperWorkspace]. The workspace is a single directory
 * private to the app; these tools expose no shell and no path outside it. Writes only
 * happen through "dev.apply_patch", which is High risk and must match the hash the user
 * saw in "dev.preview_patch", so the user always confirms a diff before it is applied.
 *
 * `glob` and `grep` match OpenCode's tool names.
 */
class DevTools(private val workspace: DeveloperWorkspace) {

    fun all(): List<AgentTool> = listOf(
        ListTool(workspace),
        ReadTool(workspace),
        SearchTool(workspace),
        PreviewPatchTool(workspace),
        ApplyPatchTool(workspace),
    )

    private class ListTool(private val workspace: DeveloperWorkspace) : AgentTool {
        override val name = "glob"
        override val description =
            "فهرست فایل‌های فضای کاری اختصاصی اپ (مسیر نسبی و اندازه). این فضای کاری خصوصی اپ است و هیچ مسیری بیرون آن در دسترس نیست. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی پوشه (پیش‌فرض \".\")") }
                putJsonObject("maxEntries") { put("type", "integer"); put("description", "حداکثر تعداد ورودی (پیش‌فرض ۳۰۰)") }
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val path = args.string("path") ?: "."
            val maxEntries = args.int("maxEntries") ?: 300
            return workspace.list(path, maxEntries).fold(
                onSuccess = { entries ->
                    val body = entries.joinToString("\n") { (p, size) -> "$p | $size bytes" }
                    ToolResult(body.ifBlank { "فضای کاری خالی است." })
                },
                onFailure = { ToolResult(it.message ?: "فهرست‌کردن ممکن نشد.", true) },
            )
        }
    }

    private class ReadTool(private val workspace: DeveloperWorkspace) : AgentTool {
        override val name = "dev.read"
        override val description =
            "خواندن یک فایل متنی UTF-8 از فضای کاری اختصاصی اپ با مسیر نسبی. این فضای کاری خصوصی اپ است و هیچ مسیری بیرون آن در دسترس نیست."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی فایل داخل فضای کاری") }
                putJsonObject("maxBytes") { put("type", "integer"); put("description", "حداکثر بایت خوانده‌شده (پیش‌فرض ۱۳۱۰۷۲)") }
            }
            putJsonArray("required") { add(JsonPrimitive("path")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val path = args.string("path") ?: return ToolResult("پارامتر path لازم است.", true)
            val maxBytes = args.int("maxBytes") ?: 128 * 1024
            if (maxBytes <= 0) return ToolResult("پارامتر maxBytes باید مثبت باشد.", true)
            return workspace.read(path, maxBytes).fold(
                onSuccess = { ToolResult(it) },
                onFailure = { ToolResult(it.message ?: "خواندن فایل ممکن نشد.", true) },
            )
        }
    }

    private class SearchTool(private val workspace: DeveloperWorkspace) : AgentTool {
        override val name = "grep"
        override val description =
            "جستجوی متنی (بدون تمایز حروف بزرگ و کوچک) در فایل‌های فضای کاری اختصاصی اپ؛ فایل‌های دودویی و بزرگ‌تر از ۱ مگابایت نادیده گرفته می‌شوند. این فضای کاری خصوصی اپ است و هیچ مسیری بیرون آن در دسترس نیست."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") { put("type", "string"); put("description", "عبارت جستجو") }
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی شروع جستجو (پیش‌فرض \".\")") }
                putJsonObject("maxResults") { put("type", "integer"); put("description", "حداکثر تعداد نتیجه (پیش‌فرض ۱۰۰)") }
            }
            putJsonArray("required") { add(JsonPrimitive("query")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val query = args.string("query") ?: return ToolResult("پارامتر query لازم است.", true)
            val path = args.string("path") ?: "."
            val maxResults = args.int("maxResults") ?: 100
            if (maxResults <= 0) return ToolResult("پارامتر maxResults باید مثبت باشد.", true)
            return workspace.search(query, path, maxResults).fold(
                onSuccess = { matches ->
                    val body = matches.joinToString("\n") { "${it.path}:${it.line}: ${it.text}" }
                    ToolResult(body.ifBlank { "نتیجه‌ای پیدا نشد." })
                },
                onFailure = { ToolResult(it.message ?: "جستجو ممکن نشد.", true) },
            )
        }
    }

    private class PreviewPatchTool(private val workspace: DeveloperWorkspace) : AgentTool {
        override val name = "dev.preview_patch"
        override val description =
            "پیش‌نمایش یک تکه (unified diff) روی فایل فضای کاری بدون هیچ نوشتنی: دیف شماره‌گذاری‌شده و هش فعلی فایل را برمی‌گرداند. این فضای کاری خصوصی اپ است و هیچ مسیری بیرون آن در دسترس نیست."
        override val risk = RiskLevel.Medium
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی فایل داخل فضای کاری") }
                putJsonObject("diff") { put("type", "string"); put("description", "متن unified diff") }
            }
            putJsonArray("required") {
                add(JsonPrimitive("path"))
                add(JsonPrimitive("diff"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val path = args.string("path") ?: return ToolResult("پارامتر path لازم است.", true)
            val diffText = args.string("diff") ?: return ToolResult("پارامتر diff لازم است.", true)
            val patch = parsePatch(diffText, path).getOrElse { return ToolResult(it.message ?: "دیف نامعتبر است.", true) }
            return workspace.previewPatch(path, patch).fold(
                onSuccess = { preview ->
                    val hash = workspace.hash(path) ?: "—"
                    ToolResult(
                        buildString {
                            append("پیش‌نمایش ${preview.path} | +${preview.additions}/-${preview.deletions}\n")
                            append("هش فعلی: $hash\n")
                            append(numberedDiff(preview.diff))
                        },
                    )
                },
                onFailure = { ToolResult(it.message ?: "پیش‌نمایش تکه ممکن نشد.", true) },
            )
        }
    }

    private class ApplyPatchTool(private val workspace: DeveloperWorkspace) : AgentTool {
        override val name = "dev.apply_patch"
        override val description =
            "اعمال یک تکه (unified diff) روی فایل فضای کاری، فقط اگر هش فایل هنوز همان expectedHash پیش‌نمایش باشد؛ نوشتن اتمیک است. این فضای کاری خصوصی اپ است و هیچ مسیری بیرون آن در دسترس نیست."
        override val risk = RiskLevel.High
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("path") { put("type", "string"); put("description", "مسیر نسبی فایل داخل فضای کاری") }
                putJsonObject("diff") { put("type", "string"); put("description", "متن unified diff") }
                putJsonObject("expectedHash") { put("type", "string"); put("description", "هش SHA-256 گرفته‌شده از پیش‌نمایش") }
            }
            putJsonArray("required") {
                add(JsonPrimitive("path"))
                add(JsonPrimitive("diff"))
                add(JsonPrimitive("expectedHash"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val path = args.string("path") ?: return ToolResult("پارامتر path لازم است.", true)
            val diffText = args.string("diff") ?: return ToolResult("پارامتر diff لازم است.", true)
            val expectedHash = args.string("expectedHash")
                ?: return ToolResult("پارامتر expectedHash لازم است؛ ابتدا پیش‌نمایش تکه را بگیر.", true)
            val patch = parsePatch(diffText, path).getOrElse { return ToolResult(it.message ?: "دیف نامعتبر است.", true) }
            return workspace.writeWithPatch(path, patch, expectedHash).fold(
                onSuccess = { outcome ->
                    ToolResult("تکه اعمال شد: ${outcome.path} | +${outcome.additions}/-${outcome.deletions} | هش جدید: ${outcome.hash}")
                },
                onFailure = { ToolResult(it.message ?: "اعمال تکه ممکن نشد.", true) },
            )
        }
    }

    private companion object {
        /** Parses a unified diff and picks the patch for [path] when the diff has several files. */
        fun parsePatch(diff: String, path: String): Result<FilePatch> {
            if (diff.isBlank()) return Result.failure(IllegalArgumentException("دیف خالی است."))
            val patches = UnifiedDiff.parse(diff).getOrElse {
                return Result.failure(IllegalArgumentException(it.message ?: "دیف نامعتبر است."))
            }
            if (patches.isEmpty()) return Result.failure(IllegalArgumentException("دیف هیچ تکه‌ای ندارد."))
            val normalized = path.replace('\\', '/').trimStart('/').removePrefix("./")
            val chosen = patches.firstOrNull { it.path == normalized } ?: patches.first()
            return Result.success(if (chosen.path.isBlank()) chosen.copy(path = normalized) else chosen)
        }

        fun numberedDiff(diff: String): String {
            if (diff.isBlank()) return "بدون تغییر."
            val lines = diff.split('\n').dropLastWhile { it.isEmpty() }
            return lines.mapIndexed { index, line -> "%3d | %s".format(index + 1, line) }.joinToString("\n")
        }

        fun JsonObject.string(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

        fun JsonObject.int(key: String): Int? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    }
}
