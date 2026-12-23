package ir.shopmanager.feature.inventory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Product
import ir.shopmanager.data.local.InventoryLedgerEntry
import ir.shopmanager.data.local.Reconciliation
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
    /** Newest inventory-ledger rows, newest first. */
    val ledger: List<InventoryLedgerEntry> = emptyList(),
    /** Set when the looked-up product's stock disagrees with the ledger. */
    val discrepancy: Reconciliation? = null,
)

/**
 * SKU lookup plus the local inventory history.
 *
 * The lookup reads WooCommerce directly (the store stays the stock source of truth). The ledger
 * section only observes the local Room history, and a discrepancy badge is shown when the
 * looked-up product's Woo stock does not match what the recorded ledger rows expect.
 */
class InventoryViewModel(
    private val container: AppContainer,
    private val storeUrl: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(InventoryUi())
    val ui: StateFlow<InventoryUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            container.inventoryLedger.recent(LEDGER_LIMIT).collect { rows ->
                _ui.value = _ui.value.copy(ledger = rows)
            }
        }
    }

    fun onSkuChange(value: String) {
        _ui.value = _ui.value.copy(sku = value, error = null)
    }

    fun lookup() {
        val sku = _ui.value.sku.trim()
        if (sku.isEmpty()) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null, result = null, notFound = false, discrepancy = null)
            val store = container.wooStore(storeUrl)
            if (store == null) {
                _ui.value = _ui.value.copy(loading = false, notConfigured = true)
                return@launch
            }
            when (val r = store.productBySku(sku)) {
                is Outcome.Ok -> {
                    val product = r.value
                    _ui.value = _ui.value.copy(loading = false, result = product, notFound = product == null)
                    val stock = product?.stockQuantity
                    if (product != null && stock != null) {
                        val check = container.inventoryLedger.reconcile(product.id, stock)
                        _ui.value = _ui.value.copy(discrepancy = check.takeUnless { it.matches })
                    }
                }
                is Outcome.Err -> _ui.value = _ui.value.copy(loading = false, error = r.error.messageFa)
            }
        }
    }

    /** Rows of the current SKU only, for a filtered view of the history. */
    fun ledgerForCurrentSku(): List<InventoryLedgerEntry> {
        val sku = _ui.value.sku.trim()
        if (sku.isEmpty()) return _ui.value.ledger
        return _ui.value.ledger.filter { it.sku == sku }
    }

    companion object {
        /** How many ledger rows the inventory page loads. */
        const val LEDGER_LIMIT = 50
    }
}
