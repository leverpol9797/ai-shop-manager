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
 * - remembers "always" grants per conversation, for one tool + argument hash,
 * - survives configuration changes: the pending request lives in a StateFlow the UI can re-display,
 * - resolves every waiter on cancel so a turn can never hang forever.
 *
 * Grants are strictly scoped to one conversation. The host binds the conversation the user is
 * looking at with [startSession] (and ends a deleted one with [endSession]); a grant is only
 * consulted for a request that belongs to that same conversation. A request that belongs to any
 * other conversation - e.g. a turn that outlived a conversation switch - is denied instead of
 * being matched against the wrong grants, and a late decision for it can neither grant nor
 * approve anything. When no conversation is bound, requests still prompt but nothing is ever
 * remembered, so `ApproveForSession` degrades to a one-time approval instead of leaking.
 *
 * The model never decides here: this class only carries the human decision from the UI.
 */
class ApprovalManager(private val logger: AppLogger? = null) : ApprovalGate {
    private val mutex = Mutex()

    /** One queued request together with the conversation that asked for it. */
    private data class ScopedRequest(
        val approval: PendingApproval,
        val sessionId: String?,
        val key: WaiterKey,
    )

    /**
     * Identical arguments of the same conversation share one dialog; requests of different
     * conversations must never join each other, so the conversation is part of the key.
     */
    private data class WaiterKey(val sessionId: String?, val argsHash: String)

    private val queue = ArrayDeque<ScopedRequest>()
    private val waiters = LinkedHashMap<WaiterKey, CompletableDeferred<ApprovalDecision>>()

    /** Key of the request shown in [_current]; null when no dialog is open. */
    private var currentKey: WaiterKey? = null

    /**
     * Guards [activeSessionId] and [sessionGrants]. It is only ever held for in-memory reads and
     * writes (never across a suspension), so it cannot deadlock with [mutex].
     */
    private val grantLock = Any()

    /** Conversation the visible chat belongs to; null until the host binds one. */
    @Volatile
    private var activeSessionId: String? = null

    /**
     * "Always" grants per conversation, keyed by session id and argument hash. The map is
     * replaced as a whole (never mutated in place), so a reader always sees a consistent snapshot.
     */
    @Volatile
    private var sessionGrants: Map<String, Set<String>> = emptyMap()

    private val _current = MutableStateFlow<PendingApproval?>(null)
    val current: StateFlow<PendingApproval?> = _current.asStateFlow()

    private val _history = MutableStateFlow<List<ApprovalRecord>>(emptyList())
    val history: StateFlow<List<ApprovalRecord>> = _history.asStateFlow()

    override suspend fun request(approval: PendingApproval): ApprovalDecision =
        request(approval, sessionId = activeSession())

    /**
     * Asks for [approval] on behalf of [sessionId].
     *
     * The request is only accepted for the active conversation (or when none is bound at all).
     * A remembered grant is reused only for that same conversation, so a turn that outlives a
     * conversation switch cannot borrow the new conversation's grants. Anything else is denied:
     * the engine cannot determine which chat the call belongs to, and guessing would be unsafe.
     */
    suspend fun request(approval: PendingApproval, sessionId: String?): ApprovalDecision {
        if (!isActive(sessionId)) {
            logger?.w("Approval", "denied ${approval.toolName} risk=${approval.risk}: request from an inactive session")
            return ApprovalDecision.Deny
        }
        // The waiter is registered under the lock, but awaited outside it: resolving takes the
        // same lock, so awaiting inside withLock would deadlock the turn forever.
        val waiter = mutex.withLock {
            if (sessionId != null && hasGrant(sessionId, approval.argsHash)) {
                logger?.i("Approval", "auto-approved ${approval.toolName} risk=${approval.risk} by session grant")
                return ApprovalDecision.ApproveForSession
            }
            val key = WaiterKey(sessionId, approval.argsHash)
            // Identical arguments share one dialog: a second request joins the existing waiter
            // instead of replacing it, which would leave the first caller waiting forever.
            waiters[key]?.let { return@withLock it }
            val deferred = CompletableDeferred<ApprovalDecision>()
            waiters[key] = deferred
            queue.addLast(ScopedRequest(approval, sessionId, key))
            pump()
            deferred
        }
        return waiter.await()
    }

    /** Called by the UI with the user's choice for the currently shown request. */
    suspend fun resolve(decision: ApprovalDecision) {
        mutex.withLock {
            val current = _current.value ?: return
            val key = currentKey ?: return
            // A decision for a request of a conversation that is no longer active is ambiguous:
            // the user may already be looking at another chat. Deny instead of applying it.
            val effective = if (isActive(key.sessionId)) decision else ApprovalDecision.Deny
            if (effective != decision) {
                logger?.w("Approval", "decision for ${current.toolName} denied: session is no longer active")
            }
            if (effective == ApprovalDecision.ApproveForSession && recordGrant(key.sessionId, current)) {
                logger?.i("Approval", "session grant stored ${current.toolName} risk=${current.risk}")
            }
            _history.value = (_history.value + ApprovalRecord(current, effective, System.currentTimeMillis())).takeLast(50)
            // Clear before pumping: pump() returns early while a request is still shown.
            _current.value = null
            currentKey = null
            waiters.remove(key)?.complete(effective)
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
            currentKey = null
            logger?.i("Approval", "cancelled pending approvals: $reason")
        }
    }

    /**
     * Binds the manager to the conversation the user is looking at. Grants of every other
     * conversation are dropped: a conversation switch is an approval scope boundary.
     */
    fun startSession(sessionId: String) {
        if (sessionId.isBlank()) return
        synchronized(grantLock) {
            activeSessionId = sessionId
            sessionGrants = sessionGrants.filterKeys { it == sessionId }
        }
    }

    /**
     * Ends the scope of a deleted conversation: its grants are dropped and, when it was the
     * active one, nothing is active until the host binds its successor.
     */
    fun endSession(sessionId: String) {
        synchronized(grantLock) {
            sessionGrants = sessionGrants - sessionId
            if (activeSessionId == sessionId) activeSessionId = null
        }
    }

    /** Drops every remembered grant, e.g. on a forced reset of the approval scope. */
    fun clearSessionGrants() {
        synchronized(grantLock) { sessionGrants = emptyMap() }
    }

    private fun activeSession(): String? = synchronized(grantLock) { activeSessionId }

    /**
     * Whether a request of [sessionId] may be handled now: it is the active conversation, or
     * nothing is bound at all (a host without sessions: prompt, but remember nothing).
     */
    private fun isActive(sessionId: String?): Boolean {
        val active = synchronized(grantLock) { activeSessionId }
        return if (active == null) sessionId == null else sessionId == active
    }

    private fun hasGrant(sessionId: String, argsHash: String): Boolean = synchronized(grantLock) {
        sessionId == activeSessionId && argsHash in sessionGrants[sessionId].orEmpty()
    }

    /** Stores a grant for [sessionId] only while it is still the active conversation. */
    private fun recordGrant(sessionId: String?, approval: PendingApproval): Boolean = synchronized(grantLock) {
        if (sessionId == null || sessionId != activeSessionId) {
            false
        } else {
            sessionGrants = sessionGrants + (sessionId to (sessionGrants[sessionId].orEmpty() + approval.argsHash))
            true
        }
    }

    /** Must be called while [mutex] is held. */
    private fun pump() {
        if (_current.value != null) return
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (!waiters.containsKey(next.key)) continue
            // The conversation may have been left while this request waited in the queue: deny it
            // rather than showing its dialog in another chat.
            if (!isActive(next.sessionId)) {
                waiters.remove(next.key)?.complete(ApprovalDecision.Deny)
                continue
            }
            _current.value = next.approval
            currentKey = next.key
            return
        }
        _current.value = null
        currentKey = null
    }

    data class ApprovalRecord(val request: PendingApproval, val decision: ApprovalDecision, val at: Long)
}
