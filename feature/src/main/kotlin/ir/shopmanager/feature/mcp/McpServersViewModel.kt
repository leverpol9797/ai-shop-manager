package ir.shopmanager.feature.mcp

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.local.McpServerEntity
import ir.shopmanager.data.local.McpServerRepository
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a per-server button is doing right now: a test or a tool fetch, with a Persian message. */
data class McpProgress(
    val serverId: Long? = null,
    val kind: Kind? = null,
    val message: String? = null,
    val ok: Boolean = false,
) {
    enum class Kind { Test, Tools }

    val busy: Boolean get() = kind != null
}

data class McpServersUi(
    val servers: List<McpServerEntity> = emptyList(),
    val loaded: Boolean = false,
    val progress: McpProgress = McpProgress(),
    val dialog: McpServerEntity? = null,
    val dialogOpen: Boolean = false,
    val deleteTarget: McpServerEntity? = null,
    val addError: String? = null,
    val saved: Boolean = false,
)

/**
 * State for the MCP management screen. Secrets are never put in [McpServersUi]:
 * the header value goes straight from the dialog text field into the [SecretStore].
 */
class McpServersViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val repository: McpServerRepository = container.mcpServerRepository
    private val secretStore: SecretStore = container.secretStore
    private val logger: AppLogger = container.logger

    private val _ui = MutableStateFlow(McpServersUi())
    val ui: StateFlow<McpServersUi> = _ui.asStateFlow()

    private var dialogJob: Job? = null

    init {
        viewModelScope.launch {
            repository.servers.collect { servers ->
                _ui.value = _ui.value.copy(servers = servers, loaded = true)
            }
        }
    }

    // ---- dialog ----

    /** Opens the add dialog ([server] null) or the edit dialog for [server]. */
    fun openDialog(server: McpServerEntity? = null) {
        _ui.value = _ui.value.copy(dialog = server, dialogOpen = true, addError = null)
    }

    fun closeDialog() {
        dialogJob?.cancel()
        _ui.value = _ui.value.copy(dialogOpen = false, dialog = null, addError = null)
    }

    /**
     * Creates or updates a server. [clearHeader] deletes the saved secret;
     * otherwise a blank [headerValue] in edit mode keeps the existing secret.
     * Validation happens here so the dialog can show one clear Persian message.
     */
    fun save(name: String, url: String, headerName: String, headerValue: String?, clearHeader: Boolean) {
        val cleanName = name.trim()
        val cleanUrl = normalizeUrl(url)
        val error = when {
            cleanName.isEmpty() -> "نام سرور را بنویس."
            cleanUrl.isBlank() -> "آدرس سرور MCP را وارد کن."
            !cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://") ->
                "آدرس باید با http:// یا https:// شروع شود."
            headerName.isBlank() && !headerValue.isNullOrBlank() -> "نام هدر را هم وارد کن."
            headerName.isNotBlank() && McpServerRepository.sanitizeHeaderName(headerName).isEmpty() ->
                "نام هدر فقط می‌تواند شامل حروف انگلیسی، اعداد و خط تیره باشد."
            else -> null
        }
        if (error != null) {
            _ui.value = _ui.value.copy(addError = error)
            return
        }
        val editing = _ui.value.dialog
        val header = headerName.trim().ifBlank { null }
        val value = when {
            clearHeader -> "" // explicit delete of the stored secret
            !headerValue.isNullOrBlank() -> headerValue
            else -> null // keep whatever is stored
        }
        dialogJob = viewModelScope.launch {
            if (editing == null) {
                repository.add(cleanName, cleanUrl, header, headerValue)
            } else {
                repository.update(editing, cleanName, cleanUrl, header, value)
            }
            _ui.value = _ui.value.copy(dialogOpen = false, dialog = null, addError = null, saved = true)
        }
    }

    /** Header value already stored for [server], or null. Used only to prefill the password field mask. */
    fun hasStoredHeader(server: McpServerEntity): Boolean =
        server.headerName != null && secretStore.contains(McpServerRepository.headerKey(server.id))

    // ---- row actions ----

    fun setEnabled(server: McpServerEntity, enabled: Boolean) {
        viewModelScope.launch { repository.setEnabled(server, enabled) }
    }

    fun confirmDelete(server: McpServerEntity) {
        _ui.value = _ui.value.copy(deleteTarget = server)
    }

    fun cancelDelete() {
        _ui.value = _ui.value.copy(deleteTarget = null)
    }

    fun delete(server: McpServerEntity) {
        viewModelScope.launch {
            repository.delete(server)
            _ui.value = _ui.value.copy(deleteTarget = null)
        }
    }

    /** Handshake test; the outcome also updates the row status in the database. */
    fun testConnection(server: McpServerEntity) {
        if (_ui.value.progress.busy) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(progress = McpProgress(server.id, McpProgress.Kind.Test))
            val result = repository.testConnection(server)
            val message = when (result) {
                is Outcome.Ok -> {
                    val info = result.value
                    logger.i("MCP", "test ok id=${server.id} protocol=${info.protocolVersion}")
                    "اتصال برقرار شد" + if (info.name.isNotBlank()) ": ${info.name}" else "."
                }
                is Outcome.Err -> {
                    logger.w("MCP", "test failed id=${server.id}: ${result.error.messageFa}")
                    result.error.messageFa
                }
            }
            _ui.value = _ui.value.copy(
                progress = McpProgress(server.id, null, message, result is Outcome.Ok),
            )
        }
    }

    /** Handshake + tools/list; the names are stored on the row as the tool count. */
    fun loadTools(server: McpServerEntity) {
        if (_ui.value.progress.busy) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(progress = McpProgress(server.id, McpProgress.Kind.Tools))
            val result = repository.loadTools(server)
            val message = when (result) {
                is Outcome.Ok ->
                    if (result.value.isEmpty()) "سرور هیچ ابزاری اعلام نکرد."
                    else "${result.value.size} ابزار دریافت شد."
                is Outcome.Err -> result.error.messageFa
            }
            _ui.value = _ui.value.copy(
                progress = McpProgress(server.id, null, message, result is Outcome.Ok),
            )
        }
    }

    companion object {
        /** Trims the URL and adds https when the user typed only a host. */
        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        }

        /** Host part for the card subtitle; falls back to the raw URL when it cannot be parsed. */
        fun hostOf(url: String): String =
            runCatching { java.net.URI(normalizeUrl(url)).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
    }
}
