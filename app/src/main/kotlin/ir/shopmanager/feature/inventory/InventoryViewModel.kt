package ir.shopmanager.feature.inventory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Product
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class InventoryUi(
    val sku: String = "",
    val loading: Boolean = false,
    val result: Product? = null,
    val notFound: Boolean = false,
    val error: String? = null,
    val notConfigured: Boolean = false,
)

class InventoryViewModel(
    private val container: AppContainer,
    private val storeUrl: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(InventoryUi())
    val ui: StateFlow<InventoryUi> = _ui.asStateFlow()

    fun onSkuChange(value: String) {
        _ui.value = _ui.value.copy(sku = value, error = null)
    }

    fun lookup() {
        val sku = _ui.value.sku.trim()
        if (sku.isEmpty()) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null, result = null, notFound = false)
            val store = container.wooStore(storeUrl)
            if (store == null) {
                _ui.value = _ui.value.copy(loading = false, notConfigured = true)
                return@launch
            }
            when (val r = store.productBySku(sku)) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(
                    loading = false,
                    result = r.value,
                    notFound = r.value == null,
                )
                is Outcome.Err -> _ui.value = _ui.value.copy(loading = false, error = r.error.messageFa)
            }
        }
    }
}
