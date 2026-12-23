package ir.shopmanager.feature.chat

import ir.shopmanager.agent.ChatMessage

/**
 * History ownership of one running chat turn.
 *
 * The chat screen keeps a single [ChatViewModel.history] list that belongs to the conversation
 * shown on screen; opening another conversation replaces its content. A turn that outlives that
 * switch must not read or write that shared list any more, or its result would end up in the
 * wrong conversation (or be lost). This helper is the pure, Android-free part of that rule:
 * the turn works on its own list, and the shared list is only replaced when the turn still owns
 * the visible conversation.
 *
 * No locks are needed because every mutation happens on the main dispatcher: the turn's
 * coroutine and [ChatViewModel.openSession] run in the same single thread, so a plain
 * `snapshot.toMutableList()` is a safe copy.
 */
object TurnHistorySnapshot {

    /**
     * Copy of [history] a turn may mutate without touching the shared list.
     *
     * Attachments are metadata objects with immutable byte arrays, so the shallow copy is enough:
     * nothing in the turn mutates the message objects themselves, it only appends and removes
     * list entries.
     */
    fun fork(history: List<ChatMessage>): MutableList<ChatMessage> = history.toMutableList()

    /**
     * Whether a turn of [turnSessionId] still owns the visible conversation [activeSessionId].
     *
     * When it does not, the turn must persist its own snapshot and leave `history` alone:
     * [ChatViewModel.openSession] already loaded the other conversation into it.
     */
    fun ownsVisibleSession(activeSessionId: String, turnSessionId: String): Boolean =
        activeSessionId == turnSessionId
}
