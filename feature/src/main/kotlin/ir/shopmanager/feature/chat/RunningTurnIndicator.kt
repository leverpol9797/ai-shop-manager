package ir.shopmanager.feature.chat

/**
 * User-facing texts of the running state of the composer.
 *
 * A turn runs per conversation: the composer of the visible conversation is locked only while
 * THAT conversation has a turn, and other conversations keep running in the background
 * (each with its own runtime). Pure Kotlin, no Compose, so the wording is unit-testable on the JVM.
 */
object RunningTurnIndicator {

    /**
     * Placeholder of the composer input.
     *
     * @param running whether the visible conversation has a turn running.
     */
    fun composerPlaceholderFa(running: Boolean): String =
        if (running) "دستیار در حال اجراست…" else "پیامت را بنویس…"

    /**
     * Supporting line under the composer input, or null when the counter applies instead.
     *
     * @param running whether the visible conversation has a turn running.
     */
    fun composerSupportFa(running: Boolean): String? =
        if (running) "پاسخ این گفتگو در حال آماده‌شدن است؛ گفتگوهای دیگر در پس‌زمینه ادامه دارند." else null
}
