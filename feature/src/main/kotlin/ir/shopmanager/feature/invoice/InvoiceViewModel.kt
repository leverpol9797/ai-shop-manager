package ir.shopmanager.feature.invoice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.OrderDetail
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** State of the invoice screen: the loaded order plus PDF action feedback. */
data class InvoiceUi(
    val loading: Boolean = true,
    val order: OrderDetail? = null,
    val storeName: String = "",
    val error: String? = null,
    val notConfigured: Boolean = false,
    val exporting: Boolean = false,
    val pdfMessage: String? = null,
)

/**
 * Loads one order (header + line items, no customer PII) from WooCommerce.
 * PDF writing stays in the UI layer because it needs an Android Context; this
 * ViewModel keeps the data and the feedback message across recompositions.
 */
class InvoiceViewModel(
    private val container: AppContainer,
    private val orderId: Long,
) : ViewModel() {
    private val _ui = MutableStateFlow(InvoiceUi())
    val ui: StateFlow<InvoiceUi> = _ui.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null, notConfigured = false)
            // The store URL is a non-secret setting; the screen is created without it.
            val settings = container.settingsRepository.settings.first()
            val store = container.wooStore(settings.storeUrl)
            if (store == null) {
                _ui.value = _ui.value.copy(loading = false, notConfigured = true)
                return@launch
            }
            when (val result = store.orderDetail(orderId)) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(
                    loading = false,
                    order = result.value,
                    storeName = settings.storeName.ifBlank { "فروشگاه" },
                )
                is Outcome.Err -> _ui.value = _ui.value.copy(loading = false, error = result.error.messageFa)
            }
        }
    }

    fun onExportStart() {
        _ui.value = _ui.value.copy(exporting = true, pdfMessage = null)
    }

    fun onExportFinished(message: String) {
        _ui.value = _ui.value.copy(exporting = false, pdfMessage = message)
    }
}
