package ir.shopmanager.agent.approval

import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.ApprovalGate
import ir.shopmanager.agent.PendingApproval
import ir.shopmanager.core.common.AppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Full approval manager between the tool executor and the UI.
 *
 * Responsibilities beyond a bare suspend function:
 * - queues requests instead of dropping a second one while the first is open,
 * - remembers "always" grants per tool + argument hash for the lifetime of the session,
 * - survives configuration changes: the pending request lives in a StateFlow the UI can re-display,
 * - resolves every waiter on cancel so a turn can never hang forever.
 *
 * The model never decides here: this class only carries the human decision from the UI.
 */
class ApprovalManager(private val logger: AppLogger? = null) : ApprovalGate {
    private val mutex = Mutex()
    private val queue = ArrayDeque<PendingApproval>()
    private val waiters = LinkedHashMap<String, CompletableDeferred<ApprovalDecision>>()

    /**
     * "Always" grants of the current conversation, keyed by argument hash. The set is replaced
     * as a whole on a conversation switch, so a reader never sees a half-cleared set and
     * [clearSessionGrants] needs no lock.
     */
    @Volatile
    private var sessionGrants: Set<String> = emptySet()

    private val _current = MutableStateFlow<PendingApproval?>(null)
    val current: StateFlow<PendingApproval?> = _current.asStateFlow()

    private val _history = MutableStateFlow<List<ApprovalRecord>>(emptyList())
    val history: StateFlow<List<ApprovalRecord>> = _history.asStateFlow()

    override suspend fun request(approval: PendingApproval): ApprovalDecision {
        // The waiter is registered under the lock, but awaited outside it: resolving takes the
        // same lock, so awaiting inside withLock would deadlock the turn forever.
        val waiter = mutex.withLock {
            if (approval.argsHash in sessionGrants) return ApprovalDecision.ApproveForSession
            // Identical arguments share one dialog: a second request joins the existing waiter
            // instead of replacing it, which would leave the first caller waiting forever.
            waiters[approval.argsHash]?.let { return@withLock it }
            val deferred = CompletableDeferred<ApprovalDecision>()
            waiters[approval.argsHash] = deferred
            queue.addLast(approval)
            pump()
            deferred
        }
        return waiter.await()
    }

    /** Called by the UI with the user's choice for the currently shown request. */
    suspend fun resolve(decision: ApprovalDecision) {
        mutex.withLock {
            val current = _current.value ?: return
            if (decision == ApprovalDecision.ApproveForSession) sessionGrants = sessionGrants + current.argsHash
            _history.value = (_history.value + ApprovalRecord(current, decision, System.currentTimeMillis())).takeLast(50)
            // Clear before pumping: pump() returns early while a request is still shown.
            _current.value = null
            waiters.remove(current.argsHash)?.complete(decision)
            pump()
        }
    }

    /** Denies everything pending, e.g. when the user stops the turn or leaves the screen. */
    suspend fun cancelAll(reason: String = "لغو شد") {
        mutex.withLock {
            waiters.values.forEach { it.complete(ApprovalDecision.Deny) }
            waiters.clear()
            queue.clear()
            _current.value = null
            logger?.i("Approval", "cancelled pending approvals: $reason")
        }
    }

    /**
     * Drops every remembered grant, e.g. when the user starts, opens or deletes a conversation.
     * Grants are scoped to one conversation: an approval given in one chat must never
     * auto-approve the same tool and arguments in another.
     */
    fun clearSessionGrants() {
        sessionGrants = emptySet()
    }

    /** Must be called while [mutex] is held. */
    private fun pump() {
        if (_current.value != null) return
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (waiters.containsKey(next.argsHash)) {
                _current.value = next
                return
            }
        }
        _current.value = null
    }

    data class ApprovalRecord(val request: PendingApproval, val decision: ApprovalDecision, val at: Long)
}
