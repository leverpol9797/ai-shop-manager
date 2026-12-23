package ir.shopmanager.feature.chat

/**
 * User-facing texts of the running state shared by the composer and the transcript.
 *
 * Only one turn runs at a time (the KMP runtime is one session-bound instance), but the user may
 * look at another conversation while it runs. These strings then name the owning conversation so
 * the locked composer does not look like a bug of the visible one. Pure Kotlin, no Compose, so the
 * wording rules are unit-testable on the JVM.
 */
object RunningTurnIndicator {

    /**
     * Placeholder of the composer input.
     *
     * @param running whether a turn runs at all.
     * @param runningInTitle title of the owning conversation when it is not the visible one.
     */
    fun composerPlaceholderFa(running: Boolean, runningInTitle: String?): String = when {
        runningInTitle != null -> "در حال اجرا در گفتگوی «$runningInTitle»…"
        running -> "دستیار در حال اجراست…"
        else -> "پیامت را بنویس…"
    }

    /**
     * Supporting line under the composer input, or null when the counter applies instead.
     *
     * @param runningInTitle title of the owning conversation when it is not the visible one.
     */
    fun composerSupportFa(runningInTitle: String?): String? =
        runningInTitle?.let { "نوبتِ گفتگوی دیگری در حال اجراست؛ فقط یک نوبت هم‌زمان ممکن است." }

    /**
     * Compact transcript chip shown in an empty conversation while a turn of another one runs,
     * or null when the visible conversation owns the run (its own transcript shows it).
     */
    fun transcriptChipFa(runningInTitle: String?): String? =
        runningInTitle?.let { "در حال اجرا در گفتگوی «$it»" }
}
