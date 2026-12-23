package ir.shopmanager.data.local

import ir.shopmanager.core.common.toPersianDigits

/**
 * Runtime limits that can be tuned from the «تنظیمات سیستمی» screen.
 *
 * This file is the single source of truth for a limit's identity, default, allowed range and
 * Persian UI text. The defaults equal the constants the app used before the screen existed, so a
 * user who never opens it gets exactly the old behavior.
 *
 * [SystemLimitSpec.id] doubles as the DataStore key name (stored as a `Long`), and
 * [ShopSettings.systemValue] / [ShopSettings.withSystemValue] map a spec onto the typed field.
 * Everything here is pure Kotlin (no Android types) so the mapping and the validation can be
 * unit-tested on the JVM.
 */
enum class SystemLimitGroup(val labelFa: String) {
    Agent("موتور عامل"),
    Loop("حلقه و تلاش دوباره"),
    Files("ترمینال و فایل"),
    Network("شبکه و MCP"),
    Attachments("پیوست‌ها"),
}

/** Result of parsing one numeric field of the system settings screen. */
sealed interface SystemLimitInput {
    data class Valid(val value: Long) : SystemLimitInput
    data class Invalid(val messageFa: String) : SystemLimitInput
}

/**
 * One tunable limit: a stable [id] (the DataStore key), the group it is shown in, Persian UI text
 * and the inclusive [min]..[max] range the value must stay in.
 */
data class SystemLimitSpec(
    val id: String,
    val group: SystemLimitGroup,
    val labelFa: String,
    val hintFa: String,
    val default: Long,
    val min: Long,
    val max: Long,
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(min <= default && default <= max) { "$id: default must be inside min..max" }
        require(min >= 0) { "$id: min must not be negative" }
    }

    /** [value] clamped into the allowed range; used to defend the DataStore against bad input. */
    fun coerce(value: Long): Long = value.coerceIn(min, max)

    /**
     * Parses user input: Persian/Arabic digits and thousands separators are accepted, then the
     * value must be a number inside [min]..[max]. The error messages are Persian and user-facing.
     */
    fun parse(raw: String): SystemLimitInput {
        val cleaned = normalizeDigits(raw).filterNot { it in SEPARATORS }
        if (cleaned.isEmpty()) return SystemLimitInput.Invalid("مقدار را وارد کن.")
        val digits = cleaned.removePrefix("-")
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) {
            return SystemLimitInput.Invalid("فقط عدد مجاز است.")
        }
        val value = cleaned.toLongOrNull()
            ?: return SystemLimitInput.Invalid("حداکثر مقدار ${max.toPersianDigits()} است.")
        if (value < min) return SystemLimitInput.Invalid("حداقل مقدار ${min.toPersianDigits()} است.")
        if (value > max) return SystemLimitInput.Invalid("حداکثر مقدار ${max.toPersianDigits()} است.")
        return SystemLimitInput.Valid(value)
    }

    private companion object {
        val SEPARATORS = setOf(',', '٬', '،', '_', ' ', '\u200e', '\u200f', '\u061c')
    }
}

/** Persian and Arabic-Indic digits to ASCII, leaving every other character untouched. */
internal fun normalizeDigits(raw: String): String = buildString(raw.length) {
    for (c in raw) {
        val index = PERSIAN_DIGITS.indexOf(c).takeIf { it >= 0 } ?: ARABIC_DIGITS.indexOf(c)
        append(if (index >= 0) '0' + index else c)
    }
}

private const val PERSIAN_DIGITS = "۰۱۲۳۴۵۶۷۸۹"
private const val ARABIC_DIGITS = "٠١٢٣٤٥٦٧٨٩"

/** Every tunable limit. Order is the order the settings screen shows them in. */
object SystemLimits {
    val CONTEXT_MAX_CHARS = SystemLimitSpec(
        id = "agent_context_max_chars",
        group = SystemLimitGroup.Agent,
        labelFa = "سقف نویسهٔ زمینهٔ مدل",
        hintFa = "بیشترین حجم تاریخچهٔ گفتگو (نویسه) که در هر نوبت به مدل می‌رسد؛ پیام‌های قدیمی‌تر حذف می‌شوند.",
        default = 60_000,
        min = 1_000,
        max = 1_000_000,
    )
    val TRANSCRIPT_MAX_CHARS = SystemLimitSpec(
        id = "agent_transcript_max_chars",
        group = SystemLimitGroup.Agent,
        labelFa = "سقف نویسهٔ رونوشت KMP",
        hintFa = "حجم گفتگوی قبلی که در اولین نوبت نشست KMP به‌صورت متن به موتور عامل ارسال می‌شود.",
        default = 60_000,
        min = 1_000,
        max = 1_000_000,
    )
    val AGENT_MAX_STEPS = SystemLimitSpec(
        id = "agent_max_steps",
        group = SystemLimitGroup.Agent,
        labelFa = "حداکثر گام‌های هر نوبت",
        hintFa = "تعداد دورهای مدل ← ابزار در یک نوبت؛ هر گام می‌تواند چند ابزار اجرا کند.",
        default = 6,
        min = 1,
        max = 50,
    )
    val LOOP_MAX_IDENTICAL_CALLS = SystemLimitSpec(
        id = "loop_max_identical_calls",
        group = SystemLimitGroup.Loop,
        labelFa = "سقف فراخوانی یکسان ابزار",
        hintFa = "اگر یک ابزار با همان پارامترها پشت‌سرهم تکرار شود، حلقه متوقف می‌شود تا اجرا بی‌پایان نشود.",
        default = 3,
        min = 2,
        max = 100,
    )
    val LOOP_MAX_TOTAL_CALLS = SystemLimitSpec(
        id = "loop_max_total_calls",
        group = SystemLimitGroup.Loop,
        labelFa = "سقف کل فراخوانی ابزار در نوبت",
        hintFa = "بیشترین تعداد فراخوانی ابزار در یک نوبت، مستقل از نام ابزار.",
        default = 40,
        min = 1,
        max = 1_000,
    )
    val RETRY_MAX_ATTEMPTS = SystemLimitSpec(
        id = "retry_max_attempts",
        group = SystemLimitGroup.Loop,
        labelFa = "حداکثر تلاش برای درخواست‌های موقت",
        hintFa = "برای خطای ۴۲۹، خطای ۵xx سرویس مدل و خطای شبکه.",
        default = 3,
        min = 1,
        max = 10,
    )
    val RETRY_INITIAL_DELAY_MS = SystemLimitSpec(
        id = "retry_initial_delay_ms",
        group = SystemLimitGroup.Loop,
        labelFa = "تأخیر اولیهٔ تلاش دوباره (میلی‌ثانیه)",
        hintFa = "اولین مکث پیش از تلاش دوباره؛ هر تلاش بعدی نمایی بزرگ‌تر می‌شود.",
        default = 800,
        min = 0,
        max = 60_000,
    )
    val RETRY_MAX_DELAY_MS = SystemLimitSpec(
        id = "retry_max_delay_ms",
        group = SystemLimitGroup.Loop,
        labelFa = "سقف تأخیر تلاش دوباره (میلی‌ثانیه)",
        hintFa = "بیشترین مکث بین دو تلاش؛ تأخیر نمایی از این مقدار بیشتر نمی‌شود.",
        default = 8_000,
        min = 0,
        max = 120_000,
    )
    val SHELL_TIMEOUT_MS = SystemLimitSpec(
        id = "shell_timeout_ms",
        group = SystemLimitGroup.Files,
        labelFa = "مهلت اجرای دستور ترمینال (میلی‌ثانیه)",
        hintFa = "دستور ترمینال پس از این مدت متوقف و فرایند آن بسته می‌شود.",
        default = 15_000,
        min = 1_000,
        max = 120_000,
    )
    val SHELL_MAX_OUTPUT_BYTES = SystemLimitSpec(
        id = "shell_max_output_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف خروجی ترمینال (بایت)",
        hintFa = "خروجی بیشتر از این مقدار بریده می‌شود، اما فرایند تا پایان تخلیه می‌شود.",
        default = 32_768,
        min = 1_024,
        max = 1_048_576,
    )
    val WORKSPACE_MAX_READ_BYTES = SystemLimitSpec(
        id = "workspace_max_read_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف خواندن فایل فضای کاری (بایت)",
        hintFa = "فایل بزرگ‌تر فقط تا این اندازه خوانده می‌شود و ادامهٔ آن با پیام کوتاه‌شدن گزارش می‌شود.",
        default = 64L * 1024,
        min = 1_024,
        max = 10L * 1024 * 1024,
    )
    val WORKSPACE_MAX_WRITE_BYTES = SystemLimitSpec(
        id = "workspace_max_write_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف نوشتن فایل (بایت)",
        hintFa = "محتوای بزرگ‌تر از این مقدار در فضای کاری نوشته نمی‌شود.",
        default = 128L * 1024,
        min = 1_024,
        max = 10L * 1024 * 1024,
    )
    val WORKSPACE_MAX_OVERWRITE_BYTES = SystemLimitSpec(
        id = "workspace_max_overwrite_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف بازنویسی فایل موجود (بایت)",
        hintFa = "فایل موجود بزرگ‌تر از این مقدار بازنویسی نمی‌شود تا محتوای مهم از دست نرود.",
        default = 256L * 1024,
        min = 1_024,
        max = 10L * 1024 * 1024,
    )
    val WORKSPACE_MAX_ENTRIES = SystemLimitSpec(
        id = "workspace_max_entries",
        group = SystemLimitGroup.Files,
        labelFa = "حداکثر ورودی فهرست فضای کاری",
        hintFa = "بیشتر از این تعداد فایل در خروجی workspace.list نمایش داده نمی‌شود.",
        default = 200,
        min = 10,
        max = 10_000,
    )
    val MEMORY_MAX_BYTES = SystemLimitSpec(
        id = "memory_max_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف حجم حافظهٔ بلندمدت (بایت)",
        hintFa = "وقتی فایل حافظه از این حجم بگذرد، به نسخهٔ پشتیبان منتقل و از نو شروع می‌شود.",
        default = 256L * 1024,
        min = 1_024,
        max = 10L * 1024 * 1024,
    )
    val DEV_SEARCH_MAX_FILES = SystemLimitSpec(
        id = "dev_search_max_files",
        group = SystemLimitGroup.Files,
        labelFa = "حداکثر فایل در جستجوی فضای کاری",
        hintFa = "جستجوی متن در فضای کاری توسعه‌دهنده بیشتر از این تعداد فایل را نمی‌بیند.",
        default = 2_000,
        min = 1,
        max = 100_000,
    )
    val DEV_SEARCH_MAX_BYTES = SystemLimitSpec(
        id = "dev_search_max_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف اندازهٔ فایل در جستجو (بایت)",
        hintFa = "فایل‌های بزرگ‌تر از این مقدار در جستجو نادیده گرفته می‌شوند.",
        default = 1024L * 1024,
        min = 4_096,
        max = 100L * 1024 * 1024,
    )
    val DEV_PATCH_MAX_BYTES = SystemLimitSpec(
        id = "dev_patch_max_bytes",
        group = SystemLimitGroup.Files,
        labelFa = "سقف اندازهٔ فایل برای Patch (بایت)",
        hintFa = "پیش‌نمایش و اعمال Patch فقط روی فایل‌هایی تا این اندازه انجام می‌شود.",
        default = 1024L * 1024,
        min = 4_096,
        max = 100L * 1024 * 1024,
    )
    val HTTP_FETCH_MAX_BYTES = SystemLimitSpec(
        id = "http_fetch_max_bytes",
        group = SystemLimitGroup.Network,
        labelFa = "سقف محتوای واکشی وب (بایت)",
        hintFa = "صفحهٔ وب بیشتر از این مقدار دریافت نمی‌شود؛ بقیه با نشانهٔ کوتاه‌شدن حذف می‌شود.",
        default = 65_536,
        min = 1_024,
        max = 10L * 1024 * 1024,
    )
    val MCP_MAX_PAGES = SystemLimitSpec(
        id = "mcp_max_pages",
        group = SystemLimitGroup.Network,
        labelFa = "حداکثر صفحه‌های فهرست ابزار MCP",
        hintFa = "سقف صفحه‌بندی tools/list؛ سرور MCP بیشتر از این تعداد صفحه خوانده نمی‌شود.",
        default = 20,
        min = 1,
        max = 200,
    )
    val MCP_MAX_SSE_LINES = SystemLimitSpec(
        id = "mcp_max_sse_lines",
        group = SystemLimitGroup.Network,
        labelFa = "حداکثر خطوط SSE در پاسخ MCP",
        hintFa = "پاسخ جریانی سرور MCP بیشتر از این تعداد خط خوانده نمی‌شود.",
        default = 20_000,
        min = 100,
        max = 1_000_000,
    )
    val PROVIDER_TEXT_ATTACHMENT_CHARS = SystemLimitSpec(
        id = "provider_text_attachment_chars",
        group = SystemLimitGroup.Attachments,
        labelFa = "سقف متن پیوست برای سرویس مدل (نویسه)",
        hintFa = "فایل متنی پیوست در درخواست به سرویس مدل بیشتر از این تعداد نویسه فرستاده نمی‌شود.",
        default = 20_000,
        min = 1_000,
        max = 1_000_000,
    )
    val KMP_INPUT_TEXT_CHARS = SystemLimitSpec(
        id = "kmp_input_text_chars",
        group = SystemLimitGroup.Attachments,
        labelFa = "سقف متن پیوست برای موتور KMP (نویسه)",
        hintFa = "فایل متنی پیوست در ورودی موتور عامل KMP بیشتر از این تعداد نویسه فرستاده نمی‌شود.",
        default = 20_000,
        min = 1_000,
        max = 1_000_000,
    )
    val CHAT_ATTACHMENT_TEXT_CHARS = SystemLimitSpec(
        id = "chat_attachment_text_chars",
        group = SystemLimitGroup.Attachments,
        labelFa = "سقف متن پیوست در چت (نویسه)",
        hintFa = "متن فایل پیوست پیش از افزودن به پیام چت بیشتر از این تعداد نویسه خوانده نمی‌شود.",
        default = 20_000,
        min = 1_000,
        max = 1_000_000,
    )

    val ATTACHMENT_MAX_IMAGE_MB = SystemLimitSpec(
        id = "attachment_max_image_mb",
        group = SystemLimitGroup.Attachments,
        labelFa = "سقف حجم پیوست تصویری (مگابایت)",
        hintFa = "بیشترین حجم تصویری که هنگام پیوست کردن پذیرفته می‌شود؛ تصویرهای بزرگ‌تر پیش از ارسال به مدل کوچک می‌شوند.",
        default = 20,
        min = 1,
        max = 100,
    )

    /** Every limit, in the order the system settings screen shows them. */
    val all: List<SystemLimitSpec> = listOf(
        CONTEXT_MAX_CHARS,
        TRANSCRIPT_MAX_CHARS,
        AGENT_MAX_STEPS,
        LOOP_MAX_IDENTICAL_CALLS,
        LOOP_MAX_TOTAL_CALLS,
        RETRY_MAX_ATTEMPTS,
        RETRY_INITIAL_DELAY_MS,
        RETRY_MAX_DELAY_MS,
        SHELL_TIMEOUT_MS,
        SHELL_MAX_OUTPUT_BYTES,
        WORKSPACE_MAX_READ_BYTES,
        WORKSPACE_MAX_WRITE_BYTES,
        WORKSPACE_MAX_OVERWRITE_BYTES,
        WORKSPACE_MAX_ENTRIES,
        MEMORY_MAX_BYTES,
        DEV_SEARCH_MAX_FILES,
        DEV_SEARCH_MAX_BYTES,
        DEV_PATCH_MAX_BYTES,
        HTTP_FETCH_MAX_BYTES,
        MCP_MAX_PAGES,
        MCP_MAX_SSE_LINES,
        PROVIDER_TEXT_ATTACHMENT_CHARS,
        KMP_INPUT_TEXT_CHARS,
        CHAT_ATTACHMENT_TEXT_CHARS,
        ATTACHMENT_MAX_IMAGE_MB,
    )

    /** The spec with [id], or null when the id is unknown. */
    fun byId(id: String): SystemLimitSpec? = all.firstOrNull { it.id == id }
}

/** Current value of [spec] in this snapshot. */
fun ShopSettings.systemValue(spec: SystemLimitSpec): Long = when (spec.id) {
    SystemLimits.CONTEXT_MAX_CHARS.id -> contextMaxChars.toLong()
    SystemLimits.TRANSCRIPT_MAX_CHARS.id -> transcriptMaxChars.toLong()
    SystemLimits.AGENT_MAX_STEPS.id -> agentMaxSteps.toLong()
    SystemLimits.LOOP_MAX_IDENTICAL_CALLS.id -> loopMaxIdenticalCalls.toLong()
    SystemLimits.LOOP_MAX_TOTAL_CALLS.id -> loopMaxTotalCalls.toLong()
    SystemLimits.RETRY_MAX_ATTEMPTS.id -> retryMaxAttempts.toLong()
    SystemLimits.RETRY_INITIAL_DELAY_MS.id -> retryInitialDelayMs
    SystemLimits.RETRY_MAX_DELAY_MS.id -> retryMaxDelayMs
    SystemLimits.SHELL_TIMEOUT_MS.id -> shellTimeoutMs
    SystemLimits.SHELL_MAX_OUTPUT_BYTES.id -> shellMaxOutputBytes.toLong()
    SystemLimits.WORKSPACE_MAX_READ_BYTES.id -> workspaceMaxReadBytes
    SystemLimits.WORKSPACE_MAX_WRITE_BYTES.id -> workspaceMaxWriteBytes.toLong()
    SystemLimits.WORKSPACE_MAX_OVERWRITE_BYTES.id -> workspaceMaxOverwriteBytes
    SystemLimits.WORKSPACE_MAX_ENTRIES.id -> workspaceMaxEntries.toLong()
    SystemLimits.MEMORY_MAX_BYTES.id -> memoryMaxBytes.toLong()
    SystemLimits.DEV_SEARCH_MAX_FILES.id -> devSearchMaxFiles.toLong()
    SystemLimits.DEV_SEARCH_MAX_BYTES.id -> devSearchMaxBytes
    SystemLimits.DEV_PATCH_MAX_BYTES.id -> devPatchMaxBytes
    SystemLimits.HTTP_FETCH_MAX_BYTES.id -> httpFetchMaxBytes.toLong()
    SystemLimits.MCP_MAX_PAGES.id -> mcpMaxPages.toLong()
    SystemLimits.MCP_MAX_SSE_LINES.id -> mcpMaxSseLines.toLong()
    SystemLimits.PROVIDER_TEXT_ATTACHMENT_CHARS.id -> providerTextAttachmentChars.toLong()
    SystemLimits.KMP_INPUT_TEXT_CHARS.id -> kmpInputTextChars.toLong()
    SystemLimits.CHAT_ATTACHMENT_TEXT_CHARS.id -> chatAttachmentTextChars.toLong()
    SystemLimits.ATTACHMENT_MAX_IMAGE_MB.id -> attachmentMaxImageMb.toLong()
    else -> error("limit not mapped to a settings field: ${spec.id}")
}

/**
 * Copy of this snapshot with [spec] set to [value]. The value is clamped into the spec's range
 * first, so a value read back from an old or corrupted DataStore can never leave it out of range.
 */
fun ShopSettings.withSystemValue(spec: SystemLimitSpec, value: Long): ShopSettings {
    val safe = spec.coerce(value)
    return when (spec.id) {
        SystemLimits.CONTEXT_MAX_CHARS.id -> copy(contextMaxChars = safe.toInt())
        SystemLimits.TRANSCRIPT_MAX_CHARS.id -> copy(transcriptMaxChars = safe.toInt())
        SystemLimits.AGENT_MAX_STEPS.id -> copy(agentMaxSteps = safe.toInt())
        SystemLimits.LOOP_MAX_IDENTICAL_CALLS.id -> copy(loopMaxIdenticalCalls = safe.toInt())
        SystemLimits.LOOP_MAX_TOTAL_CALLS.id -> copy(loopMaxTotalCalls = safe.toInt())
        SystemLimits.RETRY_MAX_ATTEMPTS.id -> copy(retryMaxAttempts = safe.toInt())
        SystemLimits.RETRY_INITIAL_DELAY_MS.id -> copy(retryInitialDelayMs = safe)
        SystemLimits.RETRY_MAX_DELAY_MS.id -> copy(retryMaxDelayMs = safe)
        SystemLimits.SHELL_TIMEOUT_MS.id -> copy(shellTimeoutMs = safe)
        SystemLimits.SHELL_MAX_OUTPUT_BYTES.id -> copy(shellMaxOutputBytes = safe.toInt())
        SystemLimits.WORKSPACE_MAX_READ_BYTES.id -> copy(workspaceMaxReadBytes = safe)
        SystemLimits.WORKSPACE_MAX_WRITE_BYTES.id -> copy(workspaceMaxWriteBytes = safe.toInt())
        SystemLimits.WORKSPACE_MAX_OVERWRITE_BYTES.id -> copy(workspaceMaxOverwriteBytes = safe)
        SystemLimits.WORKSPACE_MAX_ENTRIES.id -> copy(workspaceMaxEntries = safe.toInt())
        SystemLimits.MEMORY_MAX_BYTES.id -> copy(memoryMaxBytes = safe.toInt())
        SystemLimits.DEV_SEARCH_MAX_FILES.id -> copy(devSearchMaxFiles = safe.toInt())
        SystemLimits.DEV_SEARCH_MAX_BYTES.id -> copy(devSearchMaxBytes = safe)
        SystemLimits.DEV_PATCH_MAX_BYTES.id -> copy(devPatchMaxBytes = safe)
        SystemLimits.HTTP_FETCH_MAX_BYTES.id -> copy(httpFetchMaxBytes = safe.toInt())
        SystemLimits.MCP_MAX_PAGES.id -> copy(mcpMaxPages = safe.toInt())
        SystemLimits.MCP_MAX_SSE_LINES.id -> copy(mcpMaxSseLines = safe.toInt())
        SystemLimits.PROVIDER_TEXT_ATTACHMENT_CHARS.id -> copy(providerTextAttachmentChars = safe.toInt())
        SystemLimits.KMP_INPUT_TEXT_CHARS.id -> copy(kmpInputTextChars = safe.toInt())
        SystemLimits.CHAT_ATTACHMENT_TEXT_CHARS.id -> copy(chatAttachmentTextChars = safe.toInt())
        SystemLimits.ATTACHMENT_MAX_IMAGE_MB.id -> copy(attachmentMaxImageMb = safe.toInt())
        else -> error("limit not mapped to a settings field: ${spec.id}")
    }
}
