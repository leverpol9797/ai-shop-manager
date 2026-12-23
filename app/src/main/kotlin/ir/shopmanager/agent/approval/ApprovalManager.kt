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
 * Several conversations can run turns at the same time, so the manager keeps one pending dialog
 * per conversation: [current] is the one of the conversation the user is looking at
 * ([startSession]), and [isPending] tells whether another conversation is waiting. A decision
 * ([resolve]) always applies to the conversation shown in [current], and only while that
 * conversation is still the active one.
 *
 * Grants are strictly scoped to one conversation. A grant is only consulted for a request that
 * belongs to that same conversation, and a decision for a request of a conversation that is no
 * longer active is denied instead of being matched against the wrong grants. When no conversation
 * is bound, requests still prompt but nothing is ever remembered, so `ApproveForSession` degrades
 * to a one-time approval instead of leaking.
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

    /**
     * The request shown per conversation. Several turns may wait at once, but the dialog of a
     * conversation that is not visible is only shown when the user opens that conversation.
     */
    private val shown = LinkedHashMap<String?, ScopedRequest>()

    /**
     * Guards [activeSessionId], [sessionGrants] and [shown]. It is only ever held for in-memory
     * reads and writes (never across a suspension), and never taken before [mutex]: the lock
     * order is always [mutex] then this one, so the two cannot deadlock.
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
     * A remembered grant is reused only for that same conversation. A request of a conversation
     * that is not the visible one is queued, not denied: its turn keeps running in the
     * background and its dialog appears when the user opens that conversation.
     */
    suspend fun request(approval: PendingApproval, sessionId: String?): ApprovalDecision {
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
            val entry = synchronized(grantLock) { shown[activeSessionId] } ?: return
            val current = entry.approval
            // A decision for a request of a conversation that is no longer active is ambiguous:
            // the user may already be looking at another chat. Deny instead of applying it.
            val effective = if (isActive(entry.sessionId)) decision else ApprovalDecision.Deny
            if (effective != decision) {
                logger?.w("Approval", "decision for ${current.toolName} denied: session is no longer active")
            }
            if (effective == ApprovalDecision.ApproveForSession && recordGrant(entry.sessionId, current)) {
                logger?.i("Approval", "session grant stored ${current.toolName} risk=${current.risk}")
            }
            _history.value = (_history.value + ApprovalRecord(current, effective, System.currentTimeMillis())).takeLast(50)
            synchronized(grantLock) { shown.remove(entry.sessionId) }
            waiters.remove(entry.key)?.complete(effective)
            pump()
        }
    }

    /**
     * Denies pending requests, e.g. when the user stops a turn or leaves the screen.
     *
     * [sessionId] limits it to the requests of one conversation (a stopped turn must not deny
     * the dialogs of turns still running elsewhere); null cancels every request.
     */
    suspend fun cancelAll(reason: String = "لغو شد", sessionId: String? = null) {
        mutex.withLock {
            val keys = waiters.keys.filter { sessionId == null || it.sessionId == sessionId }
            keys.forEach { key -> waiters.remove(key)?.complete(ApprovalDecision.Deny) }
            queue.removeAll { sessionId == null || it.sessionId == sessionId }
            synchronized(grantLock) {
                val shownKeys = shown.keys.filter { sessionId == null || it == sessionId }
                shownKeys.forEach { shown.remove(it) }
            }
            refreshCurrent()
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
        // The visible dialog changes with the conversation: show its pending request, if any.
        _current.value = synchronized(grantLock) { shown[activeSessionId]?.approval }
    }

    /**
     * Ends the scope of a deleted conversation: its grants are dropped and its pending dialog is
     * forgotten (its waiter is denied by the caller's cancel of that turn). When it was the
     * active one, nothing is active until the host binds its successor.
     */
    fun endSession(sessionId: String) {
        synchronized(grantLock) {
            sessionGrants = sessionGrants - sessionId
            shown.remove(sessionId)
            if (activeSessionId == sessionId) {
                activeSessionId = null
                _current.value = null
            }
        }
    }

    /** Drops every remembered grant, e.g. on a forced reset of the approval scope. */
    fun clearSessionGrants() {
        synchronized(grantLock) { sessionGrants = emptyMap() }
    }

    /** Whether [sessionId] has a request waiting for a decision (its dialog is not necessarily shown). */
    fun isPending(sessionId: String): Boolean = synchronized(grantLock) {
        shown[sessionId] != null || queue.any { it.sessionId == sessionId }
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
        var moved = true
        while (moved) {
            moved = false
            val pending = queue.toList()
            for (next in pending) {
                if (!waiters.containsKey(next.key)) {
                    queue.remove(next)
                    moved = true
                    continue
                }
                // One dialog per conversation: a second request of the same conversation
                // waits until the shown one is decided.
                val taken = synchronized(grantLock) {
                    if (shown.containsKey(next.sessionId)) false else { shown[next.sessionId] = next; true }
                }
                if (!taken) continue
                queue.remove(next)
                moved = true
            }
        }
        refreshCurrent()
    }

    /** Must be called while [mutex] is held; mirrors the active conversation's dialog into the UI. */
    private fun refreshCurrent() {
        _current.value = synchronized(grantLock) { shown[activeSessionId]?.approval }
    }

    data class ApprovalRecord(val request: PendingApproval, val decision: ApprovalDecision, val at: Long)
}
