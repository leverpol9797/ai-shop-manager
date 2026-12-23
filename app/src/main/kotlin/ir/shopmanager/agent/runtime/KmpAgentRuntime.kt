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
import cc.noharry.agent.TurnOptions
import cc.noharry.agent.TurnStatus
import cc.noharry.agent.kit.subagent.AgentHostProfileCeiling
import cc.noharry.agent.kit.subagent.AgentProfilePolicy
import cc.noharry.agent.kit.subagent.SubagentToolProvider
import cc.noharry.agent.model.OpenAiModelClient
import cc.noharry.agent.runtime.DefaultAgentRuntime
import cc.noharry.agent.runtime.RuntimeConfig
import cc.noharry.agent.session.AgentSession
import cc.noharry.agent.session.ContextContribution
import cc.noharry.agent.session.ContextContributor
import cc.noharry.agent.session.SessionApprovalScope
import cc.noharry.agent.session.SessionId
import cc.noharry.agent.session.SessionItem
import cc.noharry.agent.session.SessionOptions
import cc.noharry.agent.session.SubagentHost
import cc.noharry.agent.session.ToolPolicyDecision
import cc.noharry.agent.session.ToolPolicyEvaluator
import cc.noharry.agent.session.TurnEvent
import cc.noharry.agent.session.TurnExecutionBinding
import cc.noharry.agent.session.TurnHandle
import cc.noharry.agent.session.TurnId
import cc.noharry.agent.spi.RuntimeEffectKind
import cc.noharry.agent.spi.ToolExecutionTrustLevel
import cc.noharry.agent.spi.ToolProvider
import cc.noharry.agent.spi.model.ModelImage
import cc.noharry.agent.spi.model.ModelMessage
import cc.noharry.agent.spi.reliability.RuntimeErrorCode
import cc.noharry.agent.store.file.engine.FlogSessionStore
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.AuditRecorder
import ir.shopmanager.agent.ApprovalGate
import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.PendingApproval
import ir.shopmanager.agent.ProviderErrors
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
 *   `deny(reason)`. The port has no approval handle, so the caller passes an [ApprovalGate] to
 *   [runTurn]; without one every approval is denied with a Persian message (never auto-approved).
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
    /**
     * Effective relay host (already blank when the relay is disabled, see
     * [ir.shopmanager.data.local.effectiveRelayUrl]). The runtime model client is built
     * with the relay as its base URL and asks the relay for the same `/chat/completions` path,
     * so the provider key in the Authorization header is unchanged.
     */
    private val relayUrl: String = "",
    private val logger: AppLogger? = null,
    /** Audit sink for tool calls the runtime dispatches; null keeps the adapter silent. */
    private val recorder: AuditRecorder? = null,
    /** Character budget of the flattened first-turn transcript; the app passes the configured limit. */
    private val transcriptMaxChars: Int = TranscriptBudget.MAX_CHARS,
    /** Per-file cap for text attachments sent as input parts; the app passes the configured limit. */
    private val maxInputTextChars: Int = MAX_INPUT_TEXT_CHARS,
    /**
     * Whether to expose KMP subagent capability (spawn_subagent, await_subagent, etc.) alongside
     * the regular app tools. When false the model only sees ShopToolProvider tools.
     * Default true so the feature is available without code changes.
     */
    private val subagentsEnabled: Boolean = true,
    /**
     * Maximum nesting depth of subagents (1 = children only, no grandchildren). Clamped by the
     * runtime to 1..2. Passed both to [RuntimeConfig] and to the tool provider.
     */
    private val maxSubagentDepth: Int = DEFAULT_MAX_SUBAGENT_DEPTH,
    /** Maximum number of subagent turns running at once. Must be >= 1. */
    private val maxConcurrentSubagents: Int = DEFAULT_MAX_CONCURRENT_SUBAGENTS,
) : AgentRuntimePort {

    /**
     * Short correlation id of the UI turn (e.g. `turn=1a2b3c4d`) stamped on every log line this
     * adapter writes, so a runtime line can be matched with the ChatViewModel lines of the same
     * turn. Set right before [runTurn] and copied into that turn's scope, so two conversations
     * running at once never share it. Null keeps the old format.
     */
    @Volatile
    var turnTag: String? = null

    /**
     * Everything that belongs to ONE turn. The adapter is shared by the turns of a conversation
     * (one turn at a time on the runtime session), and several conversations may run at the same
     * time, so nothing here may live on the instance itself.
     */
    private class TurnScope(
        val tag: String?,
        val gate: ApprovalGate?,
        val tools: List<AgentTool>,
    ) {
        /** Log prefix of this turn: `turn=<tag> ` or empty, never a key or message text. */
        fun tagPrefix(): String = tag?.let { "$it " }.orEmpty()

        /** Images of this turn, read by [imageContributor] while the prompt prefix is captured. */
        @Volatile
        var images: List<ModelMessage> = emptyList()
    }

    override val engineId: String = ENGINE_ID


    /** Serializes turn admission; the runtime session itself runs one turn at a time. */
    private val turnMutex = Mutex()

    /**
     * Held by [runTurn] from admission to completion, when [turnMutex] is released early by
     * [shutdown] waiting on it. A cancelled turn can outlive its runtime's shutdown; without this
     * guard a replacement runtime could start a turn while the old one still winds down.
     */
    private val turnFinished = Mutex()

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

    /**
     * Scope of the turn holding [turnMutex]. The child binding factory runs on the runtime's own
     * coroutines while that turn is in progress, but the turn cannot finish before its children,
     * so the value is stable for the child's lifetime.
     */
    @Volatile
    private var currentScope: TurnScope? = null


    /**
     * Hands the turn's images to the runtime's prompt prefix. The runtime calls contributors once
     * at turn start ([PromptAssembler.captureTurnStartPrefix]); this app uses the hook only to
     * carry images the runtime would otherwise drop.
     */
    private fun imageContributor(scope: TurnScope) = ContextContributor { request ->
        val images = scope.images
        if (images.isEmpty()) {
            null
        } else {
            logger?.i(
                "KmpRuntime",
                "${scope.tagPrefix()}image contribution images=${images.sumOf { it.images.size }} budget=${request.maxChars}",
            )
            ContextContribution(namespace = IMAGE_CONTEXT_NAMESPACE, prefixMessages = images)
        }
    }

    /**
     * The user message rebuilt with its images as [ModelImage]s, or an empty list when the last user
     * message has none the runtime can carry. Text is left out on purpose: the turn's own text
     * already travels as [InputPart.Text], so repeating it here would duplicate it in the prompt.
     */
    private fun imageMessagesOf(history: List<ChatMessage>, scope: TurnScope): List<ModelMessage> {
        val trigger = history.lastOrNull { it.role == Role.User } ?: return emptyList()
        val images = trigger.attachments.mapNotNull { attachment ->
            val mime = AttachmentInputRules.canonicalMime(attachment.mimeType)
            if (mime !in IMAGE_INPUT_MIMES) return@mapNotNull null
            if (AttachmentInputRules.imageRejectionMessage(mime, attachment.bytes.size) != null) return@mapNotNull null
            // sourcePath is a logical label, never the on-disk path: it may be logged by the runtime.
            ModelImage(
                bytes = attachment.bytes,
                mediaType = mime,
                sourcePath = attachment.fileName.ifBlank { "attachment" },
            )
        }
        if (images.isEmpty()) return emptyList()
        if (!AttachmentInputRules.isModelKnownToAcceptImages(model)) {
            // The runtime would reject the image later; say it now, with no content in the line.
            logger?.w("KmpRuntime", "${scope.tagPrefix()}model '$model' is not known to accept images; the attached image may be refused")
        }
        return listOf(ModelMessage(role = "user", content = "", images = images))
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Runs one turn. [gate] is the approval gate of the app conversation this turn belongs to:
     * it is passed per call (never stored on the instance) so two turns of two conversations
     * cannot answer each other's approvals.
     */
    override suspend fun runTurn(request: TurnRequest, sink: TurnSink) = runTurn(request, sink, gate = null)

    /** [runTurn] with the approval gate of the calling conversation. */
    suspend fun runTurn(request: TurnRequest, sink: TurnSink, gate: ApprovalGate?) {
        val scope = TurnScope(tag = turnTag, gate = gate, tools = request.tools)
        turnFinished.withLock {
            runTurnLocked(request, sink, scope)
        }
    }

    private suspend fun runTurnLocked(request: TurnRequest, sink: TurnSink, scope: TurnScope) {
        turnMutex.withLock {
            val lastUser = request.history.lastOrNull { it.role == Role.User }
            if (lastUser == null || (lastUser.content.isBlank() && lastUser.attachments.isEmpty())) {
                sink.emit(TurnUpdate.Failed("پیام کاربر خالی است؛ چیزی برای ارسال به موتور عامل وجود ندارد."))
                return
            }
            currentScope = scope
            try {
                val (activeSession, isNewSession) = openSession(request)
                // Images of this turn, delivered to the model through the contributor below; they
                // live in the turn's scope, so a later turn never re-sends an earlier image.
                scope.images = imageMessagesOf(request.history, scope)
                val toolProviders = mutableListOf<ToolProvider>(ShopToolProvider(request.tools, recorder = recorder))
                if (subagentsEnabled) {
                    toolProviders += SubagentToolProvider(
                        host = subagentHost,
                        // The preset-aware factory is used (not childBindingFactory) so the host
                        // ceiling actually reaches the child binding: with only a plain factory the
                        // resolved preset policy is computed and then dropped.
                        presetBindingFactory = ::childBinding,
                        maxDepthOverride = maxSubagentDepth,
                        maxConcurrentOverride = maxConcurrentSubagents,
                        // A child can never write, run shell commands or spawn more children in
                        // this app, whatever preset the model asks for.
                        hostCeiling = SUBAGENT_HOST_CEILING,
                    )
                }
                val binding = TurnExecutionBinding(
                    toolProviders = toolProviders,
                    providerTrustLevels = mapOf(
                        ShopToolProvider.DEFAULT_PROVIDER_ID to ToolExecutionTrustLevel.TRUSTED_FIRST_PARTY,
                        SubagentToolProvider.DEFAULT_PROVIDER_ID to ToolExecutionTrustLevel.TRUSTED_FIRST_PARTY,
                    ),
                    // Never approve subagent tools automatically: the runtime's ASK policy sends
                    // every acting call (spawn/steer/close are MUTATING) to the UI gate below.
                    // await_subagent/list_subagents are read-only and run without a prompt, like
                    // any other read-only tool.
                    approvalPolicy = ApprovalPolicy.ASK,
                    // The pinned runtime (273c816) never forwards InputPart.Image to the model: its
                    // only parts consumers keep InputPart.Text (TurnAdmission.kt:48,
                    // TurnQueueCoordinator.kt:143) and history is rebuilt from TurnStarted.inputText
                    // (SessionProjector.kt:217). A ContextContributor's prefix messages do reach
                    // ModelRequest.messages with their images (PromptAssembler.kt:190-209), so the
                    // image is sent from there.
                    contextContributors = listOf(imageContributor(scope)),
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
                val imageCount = input.parts.count { it is InputPart.Image }
                val textParts = input.parts.count { it is InputPart.Text }
                // Counts only: image bytes and file names never reach the log.
                logger?.i("KmpRuntime", "${scope.tagPrefix()}start turn session=${activeSession.id.value} tools=${request.tools.size} chars=$textChars parts=${input.parts.size} image=$imageCount text=$textParts new=$isNewSession engine=$ENGINE_ID")
                val handle = activeSession.startTurn(input, binding = binding)
                currentHandle = handle
                val outcome = collectTurn(handle, request.tools, sink, scope)
                logger?.i("KmpRuntime", "${scope.tagPrefix()}end turn session=${activeSession.id.value} status=${outcome.status} produced=${outcome.producedMessages} chars=${outcome.textChars}")
            } catch (e: CancellationException) {
                logger?.i("KmpRuntime", "${scope.tagPrefix()}turn cancelled")
                throw e
            } catch (e: Exception) {
                // No throwable is passed on: its message may embed a provider response body.
                logger?.e("KmpRuntime", "${scope.tagPrefix()}runTurn failed ${e::class.simpleName}: ${ProviderErrors.sanitizedForLog(e.message.orEmpty())}")
                sink.emit(TurnUpdate.Failed("اجرای موتور عامل با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}"))
            } finally {
                currentHandle = null
                currentScope = null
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
                        baseUrl = relayUrl.ifBlank { baseUrl },
                        stream = true,
                        // OkHttp with connection retries on: a stale keep-alive connection to a
                        // local relay otherwise fails the turn instantly (see the class KDoc).
                        transport = RetryingHttpTransport(),
                    ),
                    // The subagent tools are not registered here: they are turn-scoped (see
                    // runTurnLocked) because their approval risk depends on the app tool list of
                    // the turn. The runtime itself is the SubagentHost that spawns the children.
                    toolProviders = listOf(ShopToolProvider(tools, recorder = recorder)),
                    maxSubagentDepth = maxSubagentDepth,
                    maxConcurrentSubagents = maxConcurrentSubagents,
                ),
            )
            store = createdStore
            runtime = createdRuntime
            return createdRuntime
        }
    }

    /**
     * [SubagentHost] the subagent tools call through. It resolves the live runtime lazily: the
     * provider is built at turn start, but the runtime exists only once [openSession] created it,
     * and [shutdown] may clear it later. Every call fails closed with a clear message when no
     * runtime is live.
     */
    private val subagentHost: SubagentHost = object : SubagentHost {
        private fun active(): DefaultAgentRuntime =
            runtime ?: throw IllegalStateException("موتور عامل برای زیرعامل در دسترس نیست.")

        override val maxSubagentDepth: Int get() = this@KmpAgentRuntime.maxSubagentDepth
        override val maxConcurrentSubagents: Int get() = this@KmpAgentRuntime.maxConcurrentSubagents

        override suspend fun spawnSubagent(
            parentSessionId: SessionId,
            callId: String,
            prompt: String,
            label: String?,
            options: TurnOptions,
            binding: TurnExecutionBinding?,
            parentTurnId: TurnId?,
            bindingFactory: (suspend (SessionId, TurnId?, SessionId, TurnId) -> TurnExecutionBinding?)?,
        ) = active().spawnSubagent(parentSessionId, callId, prompt, label, options, binding, parentTurnId, bindingFactory)

        override suspend fun awaitSubagent(parentSessionId: SessionId, childSessionId: SessionId) =
            active().awaitSubagent(parentSessionId, childSessionId)

        override suspend fun createChildSession(parentSessionId: SessionId, label: String?, options: SessionOptions) =
            active().createChildSession(parentSessionId, label, options)

        override suspend fun steerSubagent(parentSessionId: SessionId, childSessionId: SessionId, message: String) =
            active().steerSubagent(parentSessionId, childSessionId, message)

        override suspend fun closeSubagent(parentSessionId: SessionId, childSessionId: SessionId, reason: String) =
            active().closeSubagent(parentSessionId, childSessionId, reason)

        override suspend fun listSubagents(parentSessionId: SessionId) = active().listSubagents(parentSessionId)
    }

    /**
     * Binding of a spawned child turn.
     *
     * A child is deliberately narrower than its parent: it gets only the app's read-only tools
     * (the host ceiling also keeps it from writing, running shell or spawning more children), the
     * same ASK policy and evaluator, and no subagent provider of its own. Its turn is not
     * user-reachable, so nothing in it could answer an approval prompt; the evaluator denies any
     * non-read-only call from a child before dispatch instead of hanging on one.
     */
    private suspend fun childBinding(
        parentSessionId: SessionId,
        parentTurnId: TurnId?,
        childSessionId: SessionId,
        childTurnId: TurnId,
        policy: AgentProfilePolicy,
    ): TurnExecutionBinding {
        // Intersected with SUBAGENT_HOST_CEILING by the provider, so this is read-only already;
        // the filter is an extra guard in case the ceiling ever changes.
        val parentTools = currentScope?.tools.orEmpty()
        val readOnlyTools = parentTools.filter { it.risk == RiskLevel.Low }
        logger?.i(
            "KmpRuntime",
            "${currentScope?.tagPrefix().orEmpty()}subagent child binding parent=$parentSessionId child=$childSessionId turn=$childTurnId " +
                "preset=${policy.basePreset} write=${policy.allowWrite} shell=${policy.allowShell} " +
                "spawn=${policy.canSpawn} readOnlyTools=${readOnlyTools.size}",
        )
        return TurnExecutionBinding(
            toolProviders = listOf(ShopToolProvider(readOnlyTools, recorder = recorder)),
            providerTrustLevels = mapOf(ShopToolProvider.DEFAULT_PROVIDER_ID to ToolExecutionTrustLevel.TRUSTED_FIRST_PARTY),
            approvalPolicy = ApprovalPolicy.ASK,
            toolPolicyEvaluator = childToolPolicy(readOnlyTools.mapTo(hashSetOf()) { it.name }),
            // A child has no images of its own: its input is the prompt text the parent sent.
            contextContributors = emptyList(),
        )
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
     *
     * The mime is canonicalized first (`IMAGE/PNG`, `image/jpg; q=1` -> `image/png`,
     * `image/jpeg`): the runtime and the provider compare exact strings, and `image/jpg` would
     * otherwise be dropped even though the bytes are a valid JPEG.
     */
    internal fun ir.shopmanager.agent.MessageAttachment.toInputPart(): InputPart? = when (val mime = AttachmentInputRules.canonicalMime(mimeType)) {
        in IMAGE_INPUT_MIMES -> {
            // The runtime's ModelImage rejects empty or >4 MiB images; sending one would fail the
            // turn deep in the runtime instead of telling the user what is wrong here.
            val rejection = AttachmentInputRules.imageRejectionMessage(mime, bytes.size)
            if (rejection != null) {
                logger?.w("KmpRuntime", "image skipped: ${rejection.takeWhile { it != '؛' }}")
                null
            } else {
                InputPart.Image(bytes, mime)
            }
        }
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

    /** What one collected turn ended with; only counts and a status, never message text. */
    private data class TurnOutcome(val status: String, val producedMessages: Int, val textChars: Int)

    private suspend fun collectTurn(handle: TurnHandle, tools: List<AgentTool>, sink: TurnSink, scope: TurnScope): TurnOutcome {
        val streamed = StringBuilder()
        var finalText: String? = null
        var failed = false
        var producedMessages = 0
        val handledApprovals = mutableSetOf<String>()
        // Tool call ids already reported as messages; the runtime should complete each item once,
        // but persisting a call twice would duplicate it in the stored history.
        val reportedCalls = mutableSetOf<String>()
        // Tool call ids a card was shown for, started or finished: the settled item list of
        // TurnCompleted is checked against this to recover a call the live stream dropped.
        val cardedCalls = mutableSetOf<String>()
        // Cards opened by ToolStarted but not yet closed by ToolFinished (call id -> tool
        // name): a dropped completion would leave the card spinning forever.
        val openCards = mutableMapOf<String, String>()
        handle.events.collect { event ->
            when (event) {
                is TurnEvent.ItemDelta -> {
                    if (event.itemId.value.endsWith(MSG_SUFFIX)) {
                        streamed.append(event.text)
                        sink.emit(TurnUpdate.TextDelta(event.text))
                    }
                }
                is TurnEvent.ItemStarted -> handleItem(event.item, tools, handledApprovals, handle, sink, scope, cardedCalls, openCards)
                is TurnEvent.ItemUpdated -> handleItem(event.item, tools, handledApprovals, handle, sink, scope, cardedCalls, openCards)
                is TurnEvent.ItemCompleted -> when (val item = event.item) {
                    is SessionItem.ToolCall -> {
                        val output = item.output.orEmpty()
                        val callId = item.id.value
                        cardedCalls += callId
                        openCards.remove(callId)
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
                            producedMessages += 2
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
                    // Only the code and a body-free message: the runtime error text may carry a
                    // provider body, so it is sanitized before it reaches the log.
                    logger?.e("KmpRuntime", "${scope.tagPrefix()}turn failed code=${event.error.code} message=${ProviderErrors.sanitizedForLog(event.error.message)}")
                    sink.emit(TurnUpdate.Failed(persianError(event.error)))
                }
                is TurnEvent.TurnCompleted -> {
                    // An interrupted turn also ends with TurnCompleted (status INTERRUPTED), not TurnFailed.
                    if (event.result.status == TurnStatus.INTERRUPTED) {
                        failed = true
                        sink.emit(TurnUpdate.Failed("اجرای نوبت متوقف شد."))
                    } else {
                        finalText = event.result.finalResponse
                        // A tool call can be missing from the live stream (a dropped
                        // ItemStarted/ItemCompleted) while the settled turn still holds it. The
                        // runtime's result is the authoritative item list, so a call no card
                        // was shown for is reported now instead of vanishing.
                        producedMessages += recoverUncardedToolCalls(event.result.items, cardedCalls, openCards, reportedCalls, sink, scope)
                    }
                }
                is TurnEvent.TurnStarted, is TurnEvent.OutputInvalidated, is TurnEvent.UsageUpdated -> Unit
            }
        }
        // Close cards the live stream never finished (a failed turn has no settled item list
        // to recover from): a spinning card is worse than one that says it has no result.
        openCards.forEach { (callId, toolName) ->
            logger?.w("KmpRuntime", "${scope.tagPrefix()}tool card left open at turn end call=$callId tool=$toolName")
            sink.emit(
                TurnUpdate.ToolFinished(
                    name = toolName,
                    summary = "",
                    ok = false,
                    result = TurnCompletionRules.UNFINISHED_TOOL_RESULT,
                ),
            )
        }
        openCards.clear()
        val text = finalText ?: streamed.toString()
        // Reported even after a failure: the partial reply is already visible in the transcript
        // and must survive a session switch. An empty reply is not persisted.
        if (text.isNotBlank()) {
            sink.emit(TurnUpdate.MessageProduced(ChatMessage(Role.Assistant, text)))
            producedMessages++
        }
        if (!failed) sink.emit(TurnUpdate.Completed(text))
        return TurnOutcome(
            status = if (failed) "failed" else "completed",
            producedMessages = producedMessages,
            textChars = text.length,
        )
    }

    /**
     * Reports the tool calls of the settled turn that never produced a live card, so a dropped
     * `ItemStarted`/`ItemCompleted` cannot hide a tool the model actually ran. Each recovered
     * call becomes the same card and history pair the live path emits, plus a Persian notice
     * saying the card came from the turn history.
     *
     * @return how many [TurnUpdate.MessageProduced] events were emitted (the two per call).
     */
    private suspend fun recoverUncardedToolCalls(
        settledItems: List<SessionItem>,
        cardedCalls: Set<String>,
        openCards: MutableMap<String, String>,
        reportedCalls: MutableSet<String>,
        sink: TurnSink,
        scope: TurnScope,
    ): Int {
        val settledCalls = settledItems.filterIsInstance<SessionItem.ToolCall>()
        var produced = 0
        val finish: suspend (SessionItem.ToolCall) -> Unit = { item ->
            val output = item.output.orEmpty()
            sink.emit(
                TurnUpdate.ToolFinished(
                    name = item.tool,
                    summary = output.take(SUMMARY_CHARS),
                    ok = toolResultSucceeded(success = null, status = item.status, output = output),
                    result = output,
                ),
            )
        }
        // First close every card the live stream opened but never finished: the UI pairs
        // ToolFinished with the oldest open card, so no new card may be opened before these
        // are settled or the result would land on the wrong card.
        for (item in settledCalls) {
            val callId = item.id.value
            if (openCards.remove(callId) != null) {
                logger?.w("KmpRuntime", "${scope.tagPrefix()}tool card never finished in the live stream call=$callId tool=${item.tool}")
                finish(item)
            }
        }
        // Then report the calls no card was ever shown for, in turn order.
        for (item in settledCalls) {
            val callId = item.id.value
            if (callId in cardedCalls) continue
            val output = item.output.orEmpty()
            val finished = item.status == ItemStatus.COMPLETED || item.status == ItemStatus.FAILED || item.status == ItemStatus.DECLINED
            logger?.w("KmpRuntime", "${scope.tagPrefix()}tool call missing from the live stream call=$callId tool=${item.tool} finished=$finished")
            sink.emit(TurnUpdate.ToolStarted(item.tool, summarizeArguments(item.arguments)))
            if (reportedCalls.add(callId)) {
                sink.emit(
                    TurnUpdate.MessageProduced(
                        ChatMessage(
                            Role.Assistant,
                            toolCalls = listOf(ir.shopmanager.agent.ToolCall(callId, item.tool, item.arguments)),
                        ),
                    ),
                )
                sink.emit(TurnUpdate.MessageProduced(ChatMessage(Role.Tool, output, toolCallId = callId)))
                produced += 2
            }
            finish(item)
            sink.emit(TurnUpdate.Info(TurnCompletionRules.lostToolCallNotice(item.tool, finished)))
        }
        return produced
    }

    private suspend fun handleItem(
        item: SessionItem,
        tools: List<AgentTool>,
        handledApprovals: MutableSet<String>,
        handle: TurnHandle,
        sink: TurnSink,
        scope: TurnScope,
        cardedCalls: MutableSet<String>,
        openCards: MutableMap<String, String>,
    ) {
        when (item) {
            is SessionItem.ToolCall -> {
                if (item.status == ItemStatus.IN_PROGRESS) {
                    cardedCalls += item.id.value
                    openCards[item.id.value] = item.tool
                    sink.emit(TurnUpdate.ToolStarted(item.tool, summarizeArguments(item.arguments)))
                }
            }
            is SessionItem.Approval -> {
                if (!handledApprovals.add(item.id.value)) return
                if (item.state != ApprovalState.PENDING) return
                bridgeApproval(item, tools, sink, scope)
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

    private suspend fun bridgeApproval(
        approval: SessionItem.Approval,
        tools: List<AgentTool>,
        sink: TurnSink,
        scope: TurnScope,
    ) {
        val gate = scope.gate
        if (gate == null) {
            val message = "تأیید اجرای ابزار «${approval.tool}» لازم است اما رابط تأیید در دسترس نیست؛ اجرا رد شد."
            logger?.w("KmpRuntime", "${scope.tagPrefix()}approval without gate tool=${approval.tool}")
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
        logger?.i("KmpRuntime", "${scope.tagPrefix()}approval requested tool=${approval.tool} risk=$risk")
        val decision = try {
            gate.request(pending)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger?.e("KmpRuntime", "${scope.tagPrefix()}approval gate failed tool=${approval.tool}", e)
            ApprovalDecision.Deny
        }
        val response = when (decision) {
            ApprovalDecision.ApproveOnce -> approval.approve(SessionApprovalScope.ONCE)
            ApprovalDecision.ApproveForSession -> approval.approve(SessionApprovalScope.SESSION)
            ApprovalDecision.Deny -> approval.deny("کاربر اجرای این ابزار را رد کرد.")
        }
        if (decision == ApprovalDecision.Deny) recordDenied(approval, tools)
        logger?.i("KmpRuntime", "${scope.tagPrefix()}approval $decision tool=${approval.tool} risk=$risk response=$response")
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

    /**
     * Persian text of a runtime error. HTTP provider failures are refined by [ProviderErrors]
     * from the status embedded in the message (404 -> address/model, 429 -> quota, 5xx -> server)
     * before falling back to the runtime's code map and finally to the code itself.
     */
    private fun persianError(error: TurnError): String {
        ProviderErrors.providerFailureFa(error.code, error.message, errorMessagesFa)?.let { return it }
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

        /** Namespace of the image prefix contribution; only a label, never shown to the user. */
        private const val IMAGE_CONTEXT_NAMESPACE = "chat-images"

        /** Image mimes the runtime's [InputPart.Image] can carry; shared with the error message. */
        private val IMAGE_INPUT_MIMES = AttachmentInputRules.acceptedImageMimes

        /** Plain-text document mimes that are sent as text parts; shared with the error message. */
        private val TEXT_INPUT_MIMES = AttachmentInputRules.acceptedTextMimes

        /** Default per-file cap for text attachments sent to the runtime; overridable per instance. */
        const val MAX_INPUT_TEXT_CHARS = 20_000

        /**
         * How deep subagents may nest: 1 means a child of the main session only, a child cannot
         * spawn further children. The runtime's hard cap is 2 (RuntimeConfig.HARD_MAX_SUBAGENT_DEPTH).
         *
         * Deliberately a constant, not a [ir.shopmanager.data.local.SystemLimits] entry: the
         * settings catalogue maps every spec onto a [ir.shopmanager.data.local.ShopSettings]
         * field in SettingsRepository (which this change must not edit), and a user-tunable depth
         * above 1 would let a child spawn grandchildren whose approvals nobody can answer.
         */
        const val DEFAULT_MAX_SUBAGENT_DEPTH: Int = 1

        /** How many subagent turns may run at once in this session tree (runtime requires >= 1). */
        const val DEFAULT_MAX_CONCURRENT_SUBAGENTS: Int = 2

        /**
         * Host capability ceiling for child subagents. This app runs its agent over shop data and
         * an optional developer workspace, so a spawned child is kept read-only and non-recursive:
         * no file writes, no shell, no further spawning, whatever preset the model requests.
         */
        private val SUBAGENT_HOST_CEILING = AgentHostProfileCeiling(
            allowWrite = false,
            allowShell = false,
            allowSpawn = false,
            maxSpawnDepth = 0,
        )

        /**
         * Policy of a spawned child turn: only the read-only tools of the parent turn, and only
         * those, are allowed; everything else is denied before dispatch.
         *
         * A child turn runs with `userReachable = false` (DefaultAgentRuntime.kt:217), so no
         * approval raised there can ever reach the UI; asking would just leave the child waiting
         * forever (its approval wait has no timeout unless the turn has a deadline). The decision
         * is keyed on the exact tool names the child was given rather than on the runtime's
         * effect kind, because [ShopToolProvider] descriptors declare no effect kind (UNKNOWN) and
         * would otherwise be denied wholesale. The host ceiling already keeps the child from
         * writing, shelling or spawning.
         */
        private fun childToolPolicy(allowedToolNames: Set<String>): ToolPolicyEvaluator =
            ToolPolicyEvaluator { toolName, _, _, _, _ ->
                if (toolName in allowedToolNames) {
                    ToolPolicyDecision.Allow
                } else {
                    ToolPolicyDecision.Deny(
                        "زیرعامل اجازهٔ اجرای ابزار «$toolName» را ندارد (فقط ابزارهای خواندنی).",
                        "SUBAGENT_READ_ONLY",
                    )
                }
            }

        /** [childToolPolicy] for tests: the policy of a child that got [allowedToolNames]. */
        internal suspend fun childPolicyDecision(
            toolName: String,
            allowedToolNames: Set<String>,
        ): ToolPolicyDecision = childToolPolicy(allowedToolNames).evaluate(
            toolName = toolName,
            toolRisk = RuntimeEffectKind.UNKNOWN,
            sourceTrust = ToolExecutionTrustLevel.TRUSTED_FIRST_PARTY,
            argumentsJson = "{}",
            providerId = ShopToolProvider.DEFAULT_PROVIDER_ID,
        )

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
