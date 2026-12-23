package ir.shopmanager.agent.runtime

/**
 * Decides what the chat screen shows when a turn completes.
 *
 * The KMP adapter streams assistant text only for item ids ending in `.msg`
 * (KmpAgentRuntime's `MSG_SUFFIX` guess). If the runtime changes its id scheme, every
 * [TurnUpdate.TextDelta] is dropped and the live buffer stays blank, while the final text is
 * still delivered in [TurnUpdate.Completed]. The chat screen currently ignores that event
 * (`is TurnUpdate.Completed -> Unit` in ChatViewModel), so the reply would vanish.
 *
 * No extra deduplication against [TurnUpdate.MessageProduced] is wanted: the chat screen only
 * appends produced messages to its history (it renders `ChatUi.items`), so treating them as
 * "already shown" would hide the only visible copy of the reply. The blank-buffer check is the
 * deduplication that matters: streamed text is never appended twice.
 *
 * A turn can also finish with nothing at all: the model returned an empty reply (for example
 * only reasoning, or a tool call its provider stream dropped), so `finalText` is blank and no
 * tool item was ever surfaced. The runtime reports that as COMPLETED, not FAILED, and the
 * transcript would stay exactly as it was, with no answer and no error
 * ([emptyTurnNotice] closes that hole).
 */
object TurnCompletionRules {

    /**
     * Persian notice for a turn that finished without leaving anything in the transcript.
     * It is a notice, not an error: the turn did not fail, the model simply answered nothing.
     */
    const val EMPTY_TURN_NOTICE: String =
        "پاسخ مدل خالی بود و چیزی برای نمایش وجود ندارد. می‌توانی «تلاش دوباره» را بزنی یا سؤال را دقیق‌تر بپرسی."

    /**
     * Persian notice for a turn that ran tools but never wrote a final answer (the case of a
     * webfetch whose result never came back to the model as text).
     */
    const val TOOL_ONLY_TURN_NOTICE: String =
        "ابزار اجرا شد ولی مدل پاسخ نهایی نداد. نتیجهٔ ابزار در بالا آمده؛ می‌توانی «تلاش دوباره» را بزنی."

    /**
     * The assistant text the UI must append when the turn completes, or null when it already has
     * the reply.
     *
     * @param streamingText the live `ChatUi.streaming` buffer at completion time.
     * @param finalText [TurnUpdate.Completed.finalText].
     */
    fun missingFinalText(streamingText: String, finalText: String): String? =
        finalText.takeIf { streamingText.isBlank() && it.isNotBlank() }

    /**
     * The notice to append when a completed turn left no assistant answer, or null when the
     * model already said something.
     *
     * A turn that shows a tool card but no text still needs a notice: the user asked a question
     * and only sees the tool's output, not an answer. A turn with a failure row needs none (the
     * error is already visible).
     *
     * @param hasVisibleText whether the live buffer (or an appended reply) shows assistant text.
     * @param hasToolCard whether a tool card was added or updated during the turn.
     * @param hasError whether a failure row was added during the turn.
     */
    fun emptyTurnNotice(hasVisibleText: Boolean, hasToolCard: Boolean, hasError: Boolean): String? = when {
        hasVisibleText || hasError -> null
        hasToolCard -> TOOL_ONLY_TURN_NOTICE
        else -> EMPTY_TURN_NOTICE
    }

    /**
     * Persian notice for a tool call that the live event stream never reported but the settled
     * turn history still contains (the adapter recovers its card from there).
     *
     * @param toolName the tool the model called.
     * @param finished whether the call has a result; an unfinished call gets a different text.
     */
    fun lostToolCallNotice(toolName: String, finished: Boolean): String =
        if (finished) {
            "فراخوانی ابزار «$toolName» در جریان زندهٔ نوبت دیده نشد؛ کارت آن از تاریخچهٔ نوبت بازیابی شد."
        } else {
            "ابزار «$toolName» پیش از پایان نوبت تمام نشد؛ نتیجه‌ای برای آن ثبت نشده است."
        }

    /**
     * Ids of the settled turn's tool calls that were never reported live, in their original
     * order and without duplicates.
     *
     * @param reportedIds call ids already emitted as a tool card.
     * @param settledIds call ids of the turn's final item list.
     */
    fun unreportedToolCallIds(reportedIds: Set<String>, settledIds: List<String>): List<String> =
        settledIds.filterNot(reportedIds::contains).distinct()
}
