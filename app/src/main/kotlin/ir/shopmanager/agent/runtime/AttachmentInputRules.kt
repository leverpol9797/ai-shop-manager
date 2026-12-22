package ir.shopmanager.agent.runtime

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

    /** True when [mimeType] maps to an input part; mime types are compared case-insensitively. */
    fun isMappable(mimeType: String): Boolean = mimeType.lowercase() in acceptedMimes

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
