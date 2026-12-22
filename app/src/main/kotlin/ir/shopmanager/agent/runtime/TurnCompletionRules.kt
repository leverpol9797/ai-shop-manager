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
 */
object TurnCompletionRules {
    /**
     * The assistant text the UI must append when the turn completes, or null when it already has
     * the reply.
     *
     * @param streamingText the live `ChatUi.streaming` buffer at completion time.
     * @param finalText [TurnUpdate.Completed.finalText].
     */
    fun missingFinalText(streamingText: String, finalText: String): String? =
        finalText.takeIf { streamingText.isBlank() && it.isNotBlank() }
}
