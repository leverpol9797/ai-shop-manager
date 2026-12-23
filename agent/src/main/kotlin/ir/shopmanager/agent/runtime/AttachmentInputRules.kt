package ir.shopmanager.agent.runtime

import ir.shopmanager.data.local.AttachmentPolicy

/**
 * Which attachments the KMP runtime adapter can turn into native input parts, and the error to
 * show when it can turn none of them.
 *
 * The runtime has no inline file part: images become image parts and plain-text documents become
 * text parts. A GIF is therefore a valid app attachment that the adapter cannot send; if it were
 * silently skipped, the user would see the generic «پیام کاربر خالی است» error instead of the
 * real cause.
 */
object AttachmentInputRules {
    /** Image mimes the runtime's image input carries (PNG, JPEG and WebP). */
    val acceptedImageMimes: Set<String> = setOf("image/png", "image/jpeg", "image/webp")

    /** Plain-text document mimes that are sent as text parts. */
    val acceptedTextMimes: Set<String> = setOf(
        "text/plain",
        "application/json",
        "text/markdown",
        "text/csv",
        "application/xml",
    )

    /** Every mappable mime, in the order shown to the user. */
    val acceptedMimes: Set<String> = acceptedImageMimes + acceptedTextMimes

    /**
     * Largest image the runtime can carry. Its `ModelImage` rejects anything above
     * `MAX_MODEL_IMAGE_BYTES` (4 MiB, `agent-runtime/.../spi/model/ModelClient.kt`), while the
     * attachment store now accepts up to the configured
     * [ir.shopmanager.data.local.SystemLimits.ATTACHMENT_MAX_IMAGE_MB] (20 MB by default), so
     * [ir.shopmanager.data.local.ImageCompressor] brings an image under this cap before sending.
     */
    const val MAX_MODEL_IMAGE_BYTES: Int = 4 * 1024 * 1024

    /**
     * Canonical MIME form: parameters dropped, trimmed, lowercased, aliases folded
     * (`image/jpg` -> `image/jpeg`). Providers are inconsistent about casing and the `jpg`
     * spelling, but the runtime and the wire format compare exact strings.
     */
    fun canonicalMime(mimeType: String): String = AttachmentPolicy.normalize(mimeType)

    /** True when [mimeType] maps to an input part; mime types are compared case-insensitively. */
    fun isMappable(mimeType: String): Boolean = canonicalMime(mimeType) in acceptedMimes

    /** Canonical mime when [mimeType] is an image the runtime can carry, else null. */
    fun imageMimeOrNull(mimeType: String): String? = canonicalMime(mimeType).takeIf { it in acceptedImageMimes }

    /**
     * Persian error for an image the runtime cannot carry, or null when it can: an unsupported
     * format (e.g. GIF), empty bytes or more than [MAX_MODEL_IMAGE_BYTES].
     */
    fun imageRejectionMessage(mimeType: String, byteCount: Int): String? {
        val mime = canonicalMime(mimeType)
        if (mime !in acceptedImageMimes) {
            return "عکس با نوع «$mime» پشتیبانی نمی‌شود؛ فرمت‌های مجاز: ${acceptedImageMimes.joinToString("، ")}"
        }
        if (byteCount <= 0) return "فایل عکس خالی است و ارسال نمی‌شود."
        if (byteCount > MAX_MODEL_IMAGE_BYTES) return "حجم عکس نباید بیشتر از ۴ مگابایت باشد."
        return null
    }

    /**
     * Whether [modelId] is known to accept images, mirroring the runtime's own heuristic for its
     * OpenAI-format client (`OpenAiModelClient.supportsImageInput`, agent-kit
     * `model/ModelClient.kt`): DeepSeek models only on `deepseek-v4`/`deepseek-flash`, and the
     * text-only GPT-3.5 / early GPT-4 ids never. Unknown ids are treated as capable (the runtime
     * does the same), so this only warns for models it can positively rule out.
     */
    fun isModelKnownToAcceptImages(modelId: String): Boolean {
        val normalized = modelId.trim().lowercase()
        if (normalized.isEmpty()) return true
        if (normalized.startsWith("deepseek")) return "deepseek-v4" in normalized || "deepseek-flash" in normalized
        return !normalized.startsWith("gpt-3.5") &&
            normalized != "gpt-4" &&
            !normalized.startsWith("gpt-4-0613") &&
            !normalized.startsWith("gpt-4-0314")
    }

    /**
     * Persian error for a message whose attachments cannot be sent at all, or null when there is
     * nothing to report: no attachments, at least one mappable attachment, or some text that can
     * still be sent on its own.
     *
     * @param mimeTypes MIME types of the message attachments, e.g. `attachments.map { it.mimeType }`.
     * @param hasText whether the message carries text that can be sent without the attachments.
     */
    fun unmappableAttachmentMessage(mimeTypes: List<String>, hasText: Boolean): String? {
        if (hasText || mimeTypes.isEmpty() || mimeTypes.any(::isMappable)) return null
        return "پیوست انتخاب‌شده پشتیبانی نمی‌شود؛ فرمت‌های مجاز: ${acceptedMimes.joinToString("، ")}"
    }
}
