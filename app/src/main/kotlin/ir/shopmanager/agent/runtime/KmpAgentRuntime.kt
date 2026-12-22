@file:OptIn(cc.noharry.agent.spi.ExperimentalAgentRuntimeApi::class)

package ir.shopmanager.agent.runtime

import cc.noharry.agent.ApprovalPolicy
import cc.noharry.agent.ApprovalState
import cc.noharry.agent.InputPart
import cc.noharry.agent.ItemStatus
import cc.noharry.agent.RespondResult
import cc.noharry.agent.TurnError
import cc.noharry.agent.TurnErrorCodes
import cc.noharry.agent.TurnInput
import cc.noharry.agent.TurnStatus
import cc.noharry.agent.model.OpenAiModelClient
import cc.noharry.agent.runtime.DefaultAgentRuntime
import cc.noharry.agent.runtime.RuntimeConfig
import cc.noharry.agent.session.AgentSession
import cc.noharry.agent.session.SessionApprovalScope
import cc.noharry.agent.session.SessionItem
import cc.noharry.agent.session.SessionOptions
import cc.noharry.agent.session.TurnEvent
import cc.noharry.agent.session.TurnExecutionBinding
import cc.noharry.agent.session.TurnHandle
import cc.noharry.agent.spi.ToolExecutionTrustLevel
import cc.noharry.agent.spi.reliability.RuntimeErrorCode
import cc.noharry.agent.store.file.engine.FlogSessionStore
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.AuditRecorder
import ir.shopmanager.agent.ApprovalGate
import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.PendingApproval
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.Role
import ir.shopmanager.core.common.AppLogger
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * [AgentRuntimePort] adapter over the KMP Agent Runtime
 * ([cc.noharry.agent.runtime.DefaultAgentRuntime], MIT, pinned commit `273c816`).
 *
 * One instance owns one durable `.flog` profile under [storeDir] and one runtime session for its
 * lifetime: the port's [TurnRequest] carries no session id, so the adapter cannot map individual
 * app conversations to runtime sessions. The host must keep one adapter per conversation (or add a
 * session id to the port) before sessions can be shared across process restarts.
 *
 * ## Known limitations (the runtime has no public API for these)
 * - **History seeding.** There is no public import/replay API for prior messages. On the first
 *   turn of a session the earlier history is flattened into the turn input as plain text (role
 *   prefixed); later turns send only the last user message and rely on the runtime's own durable
 *   history. Tool-call structure of replayed messages is therefore lost, and a retried turn keeps
 *   the failed attempt in the runtime history.
 * - **System prompt.** It is passed as [SessionOptions.instructions] when the session is created;
 *   changing it later needs a new adapter instance.
 * - **Provider settings.** [baseUrl], [model] and [apiKeyProvider] are fixed when the runtime is
 *   created; the provider fields of [TurnRequest] are ignored.
 * - **Approvals.** The runtime exposes live [SessionItem.Approval] items with `approve(scope)` /
 *   `deny(reason)`. The port has no approval handle, so the UI can attach an [ApprovalGate] through
 *   [approvalGate]; without one every approval is denied with a Persian message (never auto-approved).
 *
 * The messages the runtime produces (the assistant reply and each tool call/result) are reported
 * back as [TurnUpdate.MessageProduced], because the runtime keeps its own durable history and the
 * caller's [TurnRequest.history] is never extended. [runTurn] does not emit [TurnUpdate.Completed]
 * for a failed or interrupted turn.
 *
 * Every failure is reported to the [TurnSink] as a Persian [TurnUpdate.Failed]; [runTurn] only
 * rethrows coroutine cancellation.
 */
class KmpAgentRuntime(
    private val storeDir: java.io.File,
    private val apiKeyProvider: () -> String,
    private val baseUrl: String,
    private val model: String,
    private val logger: AppLogger? = null,
    /** Audit sink for tool calls the runtime dispatches; null keeps the adapter silent. */
    private val recorder: AuditRecorder? = null,
    /** Character budget of the flattened first-turn transcript; the app passes the configured limit. */
    private val transcriptMaxChars: Int = TranscriptBudget.MAX_CHARS,
    /** Per-file cap for text attachments sent as input parts; the app passes the configured limit. */
    private val maxInputTextChars: Int = MAX_INPUT_TEXT_CHARS,
) : AgentRuntimePort {

    override val engineId: String = ENGINE_ID

    /**
     * UI-bound approval gate. When set, runtime approval requests suspend until the user decides;
     * when null, approvals are denied so a turn can never hang or run a sensitive tool silently.
     */
    @Volatile
    var approvalGate: ApprovalGate? = null

    /** Serializes turn admission; the runtime session itself runs one turn at a time. */
    private val turnMutex = Mutex()

    /** Guards lazy runtime creation against [shutdown]. */
    private val lifecycleMutex = Mutex()

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var store: FlogSessionStore? = null

    @Volatile
    private var runtime: DefaultAgentRuntime? = null

    @Volatile
    private var session: AgentSession? = null

    @Volatile
    private var currentHandle: TurnHandle? = null

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun runTurn(request: TurnRequest, sink: TurnSink) {
        turnMutex.withLock {
            val lastUser = request.history.lastOrNull { it.role == Role.User }
            if (lastUser == null || (lastUser.content.isBlank() && lastUser.attachments.isEmpty())) {
                sink.emit(TurnUpdate.Failed("پیام کاربر خالی است؛ چیزی برای ارسال به موتور عامل وجود ندارد."))
                return
            }
            try {
                val (activeSession, isNewSession) = openSession(request)
                val binding = TurnExecutionBinding(
                    toolProviders = listOf(ShopToolProvider(request.tools, recorder = recorder)),
                    providerTrustLevels = mapOf(ShopToolProvider.DEFAULT_PROVIDER_ID to ToolExecutionTrustLevel.TRUSTED_FIRST_PARTY),
                    approvalPolicy = ApprovalPolicy.ASK,
                )
                val input = buildTurnInput(request.history, isNewSession)
                if (input == null) {
                    // The message was not empty, but nothing in it could be sent: e.g. a GIF, which
                    // the runtime's image part does not carry. Say so instead of blaming an empty message.
                    val trigger = request.history.lastOrNull { it.role == Role.User }
                    val attachmentError = AttachmentInputRules.unmappableAttachmentMessage(
                        mimeTypes = trigger?.attachments?.map { it.mimeType }.orEmpty(),
                        hasText = trigger?.content?.isNotBlank() == true,
                    )
                    sink.emit(TurnUpdate.Failed(attachmentError ?: "پیام کاربر خالی است؛ چیزی برای ارسال به موتور عامل وجود ندارد."))
                    return
                }
                val textChars = input.parts.filterIsInstance<InputPart.Text>().sumOf { it.text.length }
                logger?.i("KmpRuntime", "start turn session=${activeSession.id.value} tools=${request.tools.size} chars=$textChars parts=${input.parts.size} new=$isNewSession")
                val handle = activeSession.startTurn(input, binding = binding)
                currentHandle = handle
                collectTurn(handle, request.tools, sink)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger?.e("KmpRuntime", "runTurn failed", e)
                sink.emit(TurnUpdate.Failed("اجرای موتور عامل با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}"))
            } finally {
                currentHandle = null
            }
        }
    }

    override suspend fun cancel() {
        val handle = currentHandle ?: return
        try {
            handle.interrupt()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger?.e("KmpRuntime", "cancel failed", e)
        }
    }

    /**
     * Stops the runtime and closes the `.flog` store. Safe to call more than once and safe to call
     * before the runtime was ever created (the lazy fields are simply empty).
     */
    suspend fun shutdown() {
        lifecycleMutex.withLock {
            if (closed) return
            closed = true
            val activeRuntime = runtime
            val activeStore = store
            runtime = null
            store = null
            session = null
            currentHandle = null
            try {
                activeRuntime?.shutdown()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger?.e("KmpRuntime", "runtime shutdown failed", e)
            } finally {
                try {
                    activeStore?.close()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger?.e("KmpRuntime", "store close failed", e)
                }
            }
        }
    }

    /** Alias of [shutdown] for callers that model the adapter as a closeable resource. */
    suspend fun close() = shutdown()

    private suspend fun openSession(request: TurnRequest): Pair<AgentSession, Boolean> {
        val activeRuntime = ensureRuntime(request.tools)
        val existing = session
        if (existing != null) return existing to false
        val created = activeRuntime.createSession(
            SessionOptions(
                instructions = request.systemPrompt.takeIf { it.isNotBlank() },
                title = "Shop Manager",
            ),
        )
        session = created
        return created to true
    }

    private suspend fun ensureRuntime(tools: List<AgentTool>): DefaultAgentRuntime {
        runtime?.let { return it }
        lifecycleMutex.withLock {
            runtime?.let { return it }
            if (closed) throw IllegalStateException("موتور عامل بسته شده است.")
            if (!storeDir.exists() && !storeDir.mkdirs()) {
                throw IllegalStateException("پوشهٔ ذخیرهٔ نشست ساخته نشد: ${storeDir.path}")
            }
            val createdStore = FlogSessionStore(storeDir.path)
            val createdRuntime = DefaultAgentRuntime(
                store = createdStore,
                config = RuntimeConfig(
                    modelClient = OpenAiModelClient(
                        apiKeyProvider = apiKeyProvider,
                        model = model,
                        baseUrl = baseUrl,
                        stream = true,
                    ),
                    toolProviders = listOf(ShopToolProvider(tools, recorder = recorder)),
                ),
            )
            store = createdStore
            runtime = createdRuntime
            return createdRuntime
        }
    }

    /**
     * Builds the runtime turn input.
     *
     * Only the LAST user message's attachments become native input parts: images the runtime
     * supports become [InputPart.Image] and plain-text documents become [InputPart.Text] with a
     * file header. Every other attachment kind is skipped. All earlier messages (and any
     * attachment of older messages) stay flattened text, because the runtime has no public
     * history-import API; on a brand-new session the earlier history is prefixed as a transcript,
     * while later turns send only the trigger message and rely on the runtime's durable history.
     * The transcript is capped by [TranscriptBudget] (older messages are dropped and a Persian
     * notice is added), while the trigger message itself is never trimmed.
     *
     * Returns null when the last user message has neither text nor a mappable attachment.
     */
    private fun buildTurnInput(history: List<ChatMessage>, isNewSession: Boolean): TurnInput? {
        val triggerIndex = history.indexOfLast { it.role == Role.User }
        if (triggerIndex < 0) return null
        val trigger = history[triggerIndex]
        val transcriptPrefix = if (isNewSession && triggerIndex > 0) {
            // The flattened history has no other budget on this path (ContextBudget runs in the
            // local harness only), so cap it here. The trigger message is outside the prefix and
            // can never be trimmed.
            val earlier = history.subList(0, triggerIndex).filter { it.role != Role.System }
            val budgeted = TranscriptBudget.trim(earlier, maxChars = transcriptMaxChars)
            if (budgeted.trimmed) {
                logger?.i("KmpRuntime", "transcript trimmed: ${budgeted.droppedCount} older messages dropped")
            }
            if (budgeted.text.isBlank()) null else "گفتگوی قبلی (فقط برای زمینه):\n${budgeted.text}\n\nپیام جدید کاربر:\n"
        } else {
            null
        }
        val parts = mutableListOf<InputPart>()
        val text = (transcriptPrefix ?: "") + trigger.content
        if (text.isNotBlank()) parts += InputPart.Text(text)
        for (attachment in trigger.attachments) {
            attachment.toInputPart()?.let(parts::add)
        }
        if (parts.isEmpty()) return null
        return TurnInput.of(*parts.toTypedArray())
    }

    /**
     * Maps one app attachment onto the runtime input parts this adapter can feed.
     * The runtime has no inline file part: text documents travel as text, images as images,
     * and everything else is skipped (the model would not understand it).
     */
    private fun ir.shopmanager.agent.MessageAttachment.toInputPart(): InputPart? = when (mimeType.lowercase()) {
        in IMAGE_INPUT_MIMES -> InputPart.Image(bytes, mimeType.lowercase())
        in TEXT_INPUT_MIMES -> {
            val decoded = bytes.toString(Charsets.UTF_8)
            val body = if (decoded.length > maxInputTextChars) {
                decoded.take(maxInputTextChars) + "\n\n… متن کوتاه شد."
            } else {
                decoded
            }
            InputPart.Text("\n\n--- فایل: ${fileName.ifBlank { "پیوست" }} ---\n$body")
        }
        else -> null
    }

    private suspend fun collectTurn(handle: TurnHandle, tools: List<AgentTool>, sink: TurnSink) {
        val streamed = StringBuilder()
        var finalText: String? = null
        var failed = false
        val handledApprovals = mutableSetOf<String>()
        // Tool call ids already reported as messages; the runtime should complete each item once,
        // but persisting a call twice would duplicate it in the stored history.
        val reportedCalls = mutableSetOf<String>()
        handle.events.collect { event ->
            when (event) {
                is TurnEvent.ItemDelta -> {
                    if (event.itemId.value.endsWith(MSG_SUFFIX)) {
                        streamed.append(event.text)
                        sink.emit(TurnUpdate.TextDelta(event.text))
                    }
                }
                is TurnEvent.ItemStarted -> handleItem(event.item, tools, handledApprovals, handle, sink)
                is TurnEvent.ItemUpdated -> handleItem(event.item, tools, handledApprovals, handle, sink)
                is TurnEvent.ItemCompleted -> when (val item = event.item) {
                    is SessionItem.ToolCall -> {
                        val output = item.output.orEmpty()
                        val callId = item.id.value
                        if (reportedCalls.add(callId)) {
                            // The runtime streams the call and its result as separate items; the
                            // assistant call is persisted right before the tool result it answers.
                            sink.emit(
                                TurnUpdate.MessageProduced(
                                    ChatMessage(
                                        Role.Assistant,
                                        toolCalls = listOf(
                                            ir.shopmanager.agent.ToolCall(callId, item.tool, item.arguments),
                                        ),
                                    ),
                                ),
                            )
                            sink.emit(TurnUpdate.MessageProduced(ChatMessage(Role.Tool, output, toolCallId = callId)))
                        }
                        sink.emit(
                            TurnUpdate.ToolFinished(
                                name = item.tool,
                                summary = output.take(SUMMARY_CHARS),
                                // The pinned runtime exposes no success flag on ToolCall: the helper
                                // falls back to the status and the runtime's own error envelope, so
                                // a failed tool never renders as a green card.
                                ok = toolResultSucceeded(success = null, status = item.status, output = output),
                                result = output,
                            ),
                        )
                    }
                    else -> Unit
                }
                is TurnEvent.TurnFailed -> {
                    failed = true
                    sink.emit(TurnUpdate.Failed(persianError(event.error)))
                }
                is TurnEvent.TurnCompleted -> {
                    // An interrupted turn also ends with TurnCompleted (status INTERRUPTED), not TurnFailed.
                    if (event.result.status == TurnStatus.INTERRUPTED) {
                        failed = true
                        sink.emit(TurnUpdate.Failed("اجرای نوبت متوقف شد."))
                    } else {
                        finalText = event.result.finalResponse
                    }
                }
                is TurnEvent.TurnStarted, is TurnEvent.OutputInvalidated, is TurnEvent.UsageUpdated -> Unit
            }
        }
        val text = finalText ?: streamed.toString()
        // Reported even after a failure: the partial reply is already visible in the transcript
        // and must survive a session switch. An empty reply is not persisted.
        if (text.isNotBlank()) {
            sink.emit(TurnUpdate.MessageProduced(ChatMessage(Role.Assistant, text)))
        }
        if (!failed) sink.emit(TurnUpdate.Completed(text))
    }

    private suspend fun handleItem(
        item: SessionItem,
        tools: List<AgentTool>,
        handledApprovals: MutableSet<String>,
        handle: TurnHandle,
        sink: TurnSink,
    ) {
        when (item) {
            is SessionItem.ToolCall -> {
                if (item.status == ItemStatus.IN_PROGRESS) {
                    sink.emit(TurnUpdate.ToolStarted(item.tool, summarizeArguments(item.arguments)))
                }
            }
            is SessionItem.Approval -> {
                if (!handledApprovals.add(item.id.value)) return
                if (item.state != ApprovalState.PENDING) return
                bridgeApproval(item, tools, sink)
            }
            is SessionItem.Question -> {
                // The port has no question-answering surface and our tools never ask; fail the
                // turn instead of leaving it waiting forever.
                sink.emit(TurnUpdate.Failed("موتور عامل منتظر پاسخ یک پرسش است، اما رابط پرسش در این نسخه پشتیبانی نمی‌شود."))
                try {
                    handle.interrupt()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger?.e("KmpRuntime", "interrupt after question failed", e)
                }
            }
            else -> Unit
        }
    }

    private suspend fun bridgeApproval(approval: SessionItem.Approval, tools: List<AgentTool>, sink: TurnSink) {
        val gate = approvalGate
        if (gate == null) {
            val message = "تأیید اجرای ابزار «${approval.tool}» لازم است اما رابط تأیید در دسترس نیست؛ اجرا رد شد."
            logger?.w("KmpRuntime", "approval without gate tool=${approval.tool}")
            runCatching { approval.deny("رابط تأیید کاربر در دسترس نیست.") }
            recordDenied(approval, tools)
            sink.emit(TurnUpdate.Failed(message))
            return
        }
        val risk = tools.firstOrNull { it.name == approval.tool }?.risk ?: RiskLevel.Medium
        val pending = PendingApproval(
            toolName = approval.tool,
            argsSummary = summarizeArguments(approval.arguments),
            risk = risk,
            argsHash = sha256(approval.tool + approval.arguments),
        )
        val decision = try {
            gate.request(pending)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger?.e("KmpRuntime", "approval gate failed", e)
            ApprovalDecision.Deny
        }
        val response = when (decision) {
            ApprovalDecision.ApproveOnce -> approval.approve(SessionApprovalScope.ONCE)
            ApprovalDecision.ApproveForSession -> approval.approve(SessionApprovalScope.SESSION)
            ApprovalDecision.Deny -> approval.deny("کاربر اجرای این ابزار را رد کرد.")
        }
        if (decision == ApprovalDecision.Deny) recordDenied(approval, tools)
        logger?.i("KmpRuntime", "approval $decision tool=${approval.tool} response=$response")
        if (response != RespondResult.ACCEPTED) {
            sink.emit(TurnUpdate.Failed("پاسخ به درخواست تأیید ابزار «${approval.tool}» ثبت نشد ($response)."))
        }
    }

    /**
     * Audits a call the runtime refused before dispatch. The provider never runs it, so this is
     * the only place the denial can be recorded; the approval label says the user denied it.
     */
    private suspend fun recordDenied(approval: SessionItem.Approval, tools: List<AgentTool>) {
        val recorder = recorder ?: return
        runCatching {
            recorder.record(
                toolName = approval.tool,
                risk = tools.firstOrNull { it.name == approval.tool }?.risk,
                approval = AuditRecorder.APPROVAL_DENIED,
                argsSummary = summarizeArguments(approval.arguments),
                status = "denied",
            )
        }
    }

    private fun summarizeArguments(arguments: String): String = runCatching {
        val obj = json.parseToJsonElement(arguments).jsonObject
        obj.entries.joinToString(", ") { (key, value) -> "$key=${value.toString().take(ARG_CHARS)}" }
            .ifBlank { "بدون پارامتر" }
    }.getOrDefault(arguments.take(ARG_CHARS))

    private fun persianError(error: TurnError): String {
        errorMessagesFa[error.code]?.let { return it }
        return "اجرای موتور عامل با خطا متوقف شد (${error.code})."
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val ENGINE_ID: String = "kmp-agent-runtime"

        private const val MSG_SUFFIX = ".msg"
        private const val SUMMARY_CHARS = 200
        private const val ARG_CHARS = 80

        /** Image mimes the runtime's [InputPart.Image] can carry; shared with the error message. */
        private val IMAGE_INPUT_MIMES = AttachmentInputRules.acceptedImageMimes

        /** Plain-text document mimes that are sent as text parts; shared with the error message. */
        private val TEXT_INPUT_MIMES = AttachmentInputRules.acceptedTextMimes

        /** Default per-file cap for text attachments sent to the runtime; overridable per instance. */
        const val MAX_INPUT_TEXT_CHARS = 20_000

        /** Persian text for the runtime error codes this adapter expects. */
        private val errorMessagesFa: Map<String, String> = buildMap {
            put(TurnErrorCodes.INTERRUPTED, "اجرای نوبت متوقف شد.")
            put(TurnErrorCodes.TURN_FAILED, "اجرای نوبت با خطا متوقف شد.")
            put(TurnErrorCodes.STORAGE_FAILED, "ذخیره یا خواندن نشست عامل ناموفق بود.")
            put(TurnErrorCodes.RUNTIME_CLOSED, "موتور عامل بسته شده است.")
            put(TurnErrorCodes.CONFIRMATION_DENIED, "تأیید اجرای ابزار داده نشد.")
            put(TurnErrorCodes.CONFIRMATION_EXPIRED, "مهلت تأیید اجرای ابزار تمام شد.")
            put(RuntimeErrorCode.MODEL_LOOP_TIMEOUT.wireCode, "زمان اجرای نوبت تمام شد.")
            put(RuntimeErrorCode.MODEL_LOOP_BUDGET_EXCEEDED.wireCode, "سقف گام‌های موتور عامل پر شد.")
            put(RuntimeErrorCode.MODEL_LOOP_FAILED.wireCode, "حلقهٔ مدل با خطا متوقف شد.")
            put(RuntimeErrorCode.PROVIDER_AUTH_FAILED.wireCode, "کلید API سرویس مدل نامعتبر است.")
            put(RuntimeErrorCode.PROVIDER_RATE_LIMITED.wireCode, "محدودیت درخواست سرویس مدل؛ کمی بعد دوباره امتحان کن.")
            put(RuntimeErrorCode.PROVIDER_QUOTA_EXCEEDED.wireCode, "اعتبار حساب سرویس مدل تمام شده است.")
            put(RuntimeErrorCode.PROVIDER_CONTEXT_WINDOW_EXCEEDED.wireCode, "طول گفتگو از ظرفیت مدل بیشتر است.")
            put(RuntimeErrorCode.PROVIDER_TIMEOUT.wireCode, "سرویس مدل به‌موقع پاسخ نداد.")
            put(RuntimeErrorCode.PROVIDER_TRANSPORT_FAILED.wireCode, "اتصال به سرویس مدل برقرار نشد.")
            put(RuntimeErrorCode.PROVIDER_HTTP_ERROR.wireCode, "سرویس مدل درخواست را نپذیرفت.")
            put(RuntimeErrorCode.PROVIDER_RESPONSE_MALFORMED.wireCode, "پاسخ سرویس مدل قابل خواندن نبود.")
            put(RuntimeErrorCode.POLICY_DENIED.wireCode, "اجرای این عملیات توسط سیاست مجوز رد شد.")
            put(RuntimeErrorCode.SCHEMA_VALIDATION_FAILED.wireCode, "پارامترهای ابزار با طرح آن سازگار نیستند.")
            put(RuntimeErrorCode.TOOL_UNAVAILABLE.wireCode, "ابزار درخواستی در این نوبت در دسترس نیست.")
        }
    }
}
