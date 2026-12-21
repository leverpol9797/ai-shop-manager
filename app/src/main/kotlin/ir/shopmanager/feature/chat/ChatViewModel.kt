package ir.shopmanager.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.agent.AgentLoop
import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.ApprovalGate
import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.OpenAiCompatibleClient
import ir.shopmanager.agent.PendingApproval
import ir.shopmanager.agent.ProviderEvent
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolExecutor
import ir.shopmanager.agent.buildShopTools
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ChatLine(val text: String, val kind: Kind) {
    enum class Kind { User, Assistant, Tool, Error, Info }
}

data class ChatUi(
    val lines: List<ChatLine> = emptyList(),
    val streaming: String = "",
    val running: Boolean = false,
    val pendingApproval: PendingApproval? = null,
    val notConfigured: Boolean = false,
)

class ChatViewModel(
    private val container: AppContainer,
    private val settings: ir.shopmanager.data.local.ShopSettings,
) : ViewModel(), ApprovalGate {

    private val _ui = MutableStateFlow(ChatUi())
    val ui: StateFlow<ChatUi> = _ui.asStateFlow()

    private var approvalDeferred: CompletableDeferred<ApprovalDecision>? = null
    private var runJob: Job? = null
    private val history = mutableListOf<ChatMessage>()

    private val systemPrompt = """
        تو دستیار مدیر یک فروشگاه ووکامرس هستی. فارسی و کوتاه پاسخ بده.
        فقط از ابزارهای ارائه‌شده استفاده کن؛ محصول یا موجودی را از خودت نساز.
        اطلاعات مشتری (نام، تلفن، آدرس، ایمیل) را تکرار نکن.
        اگر ابزاری خطا داد، صادقانه بگو و راه‌حل ساده پیشنهاد بده.
        قبل از هر پیشنهاد تغییر موجودی یا قیمت، صریحاً از مدیر تأیید بخواه.
    """.trimIndent()

    override suspend fun request(approval: PendingApproval): ApprovalDecision {
        val deferred = CompletableDeferred<ApprovalDecision>()
        approvalDeferred = deferred
        _ui.value = _ui.value.copy(pendingApproval = approval)
        return deferred.await().also { _ui.value = _ui.value.copy(pendingApproval = null) }
    }

    fun resolveApproval(decision: ApprovalDecision) {
        approvalDeferred?.complete(decision)
        approvalDeferred = null
        _ui.value = _ui.value.copy(pendingApproval = null)
    }

    fun send(text: String) {
        if (text.isBlank() || _ui.value.running) return
        val apiKey = container.secretStore.get(SecretStore.PROVIDER_API_KEY)
        if (apiKey.isNullOrBlank()) {
            _ui.value = _ui.value.copy(notConfigured = true)
            return
        }
        history.add(ChatMessage(Role.User, text))
        _ui.value = _ui.value.copy(
            lines = _ui.value.lines + ChatLine(text, ChatLine.Kind.User),
            running = true,
            streaming = "",
            notConfigured = false,
        )
        runJob = viewModelScope.launch {
            val provider = OpenAiCompatibleClient()
            val tools = buildShopTools(container, settings.storeUrl, settings.currency)
            val executor = ToolExecutor(
                tools = tools.associateBy { it.name },
                gate = this@ChatViewModel,
                audit = container.database.auditDao(),
            )
            val loop = AgentLoop(provider, executor, tools)
            loop.run(
                config = AgentLoop.Config(settings.providerBaseUrl, apiKey, settings.providerModel),
                history = history,
                systemPrompt = systemPrompt,
                onEvent = { ev ->
                    when (ev) {
                        is ProviderEvent.TextDelta -> _ui.value = _ui.value.copy(streaming = _ui.value.streaming + ev.text)
                        is ProviderEvent.Failed -> {
                            _ui.value = _ui.value.copy(lines = _ui.value.lines + ChatLine(ev.messageFa, ChatLine.Kind.Error))
                        }
                        is ProviderEvent.AssistantDone -> Unit
                    }
                },
                onToolEvent = { tool, summary, ok ->
                    _ui.value = _ui.value.copy(
                        lines = _ui.value.lines + ChatLine(
                            "$tool → $summary",
                            if (ok) ChatLine.Kind.Tool else ChatLine.Kind.Error,
                        ),
                    )
                },
            )
            val finalText = _ui.value.streaming
            _ui.value = _ui.value.copy(
                running = false,
                streaming = "",
                lines = _ui.value.lines + if (finalText.isNotBlank()) listOf(ChatLine(finalText, ChatLine.Kind.Assistant)) else emptyList(),
            )
        }
    }

    fun cancel() {
        runJob?.cancel()
        resolveApproval(ApprovalDecision.Deny)
        _ui.value = _ui.value.copy(running = false, streaming = "")
    }
}
