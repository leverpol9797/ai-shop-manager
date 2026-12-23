package ir.shopmanager.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.SalesReport
import ir.shopmanager.core.model.StoreInfo
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the home screen needs to know about setup. Flags come from non-secret settings plus
 * `SecretStore.contains(...)`; secret values are never read into the UI state.
 */
data class SetupState(
    val storeConfigured: Boolean = false,
    val providerConfigured: Boolean = false,
    val mcpConfigured: Boolean = false,
    val terminalEnabled: Boolean = false,
) {
    /** Store connection and the model key are required; MCP and terminal are optional extras. */
    val requiredComplete: Boolean get() = storeConfigured && providerConfigured
    val allComplete: Boolean get() = requiredComplete && mcpConfigured && terminalEnabled
}

data class DashboardUi(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val store: StoreInfo? = null,
    val sales: SalesReport? = null,
    val orders: List<OrderSummary> = emptyList(),
    val lowStock: List<Product> = emptyList(),
    val offlineNotice: Boolean = false,
    val setup: SetupState = SetupState(),
    /** Recent orders grouped by Persian status label; empty when the order request failed. */
    val orderStatusCounts: Map<String, Int> = emptyMap(),
)

class DashboardViewModel(
    private val container: AppContainer,
    initialSettings: ShopSettings,
) : ViewModel() {
    private var settings: ShopSettings = initialSettings
    private val _ui = MutableStateFlow(DashboardUi())
    val ui: StateFlow<DashboardUi> = _ui.asStateFlow()

    init {
        _ui.value = DashboardUi(setup = computeSetup())
        load()
    }

    /**
     * Keeps the setup checklist in sync with DataStore while this screen stays composed
     * (for example right after the user saves the settings screen). Secrets may have been
     * saved without changing [ShopSettings], so the flags are recomputed even when the
     * settings object is equal; only a store URL change triggers a reload.
     */
    fun onSettingsChanged(newSettings: ShopSettings) {
        val storeChanged = newSettings.storeUrl != settings.storeUrl
        settings = newSettings
        _ui.value = _ui.value.copy(setup = computeSetup())
        if (storeChanged) load()
    }

    fun load(refresh: Boolean = false) {
        viewModelScope.launch {
            val setup = computeSetup()
            _ui.value = _ui.value.copy(loading = !refresh, refreshing = refresh, error = null, setup = setup)
            val store = container.wooStore(settings.storeUrl)
            if (store == null) {
                // Keep the checklist and quick actions reachable; only the store data is unavailable.
                _ui.value = _ui.value.copy(
                    loading = false,
                    refreshing = false,
                    store = null,
                    sales = null,
                    orders = emptyList(),
                    lowStock = emptyList(),
                    offlineNotice = false,
                    error = "فروشگاه هنوز تنظیم نشده. از بخش تنظیمات آدرس فروشگاه و کلیدهای ووکامرس را وارد کن.",
                    setup = setup,
                )
                return@launch
            }
            when (val info = store.testConnection()) {
                is Outcome.Err -> {
                    // Keep the last data visible on a failed refresh; only a cold load shows the error alone.
                    _ui.value = if (refresh && _ui.value.store != null) {
                        _ui.value.copy(refreshing = false, error = info.error.messageFa, offlineNotice = true, setup = setup)
                    } else {
                        _ui.value.copy(
                            loading = false,
                            refreshing = false,
                            store = null,
                            sales = null,
                            orders = emptyList(),
                            lowStock = emptyList(),
                            orderStatusCounts = emptyMap(),
                            offlineNotice = false,
                            error = info.error.messageFa,
                            setup = setup,
                        )
                    }
                    return@launch
                }
                is Outcome.Ok -> {
                    val sales = store.salesReport()
                    // One 50-order fetch feeds both the status breakdown and the short recent list.
                    val orders = store.recentOrders(50)
                    val low = store.lowStockProducts(3, 8)
                    val orderList = (orders as? Outcome.Ok)?.value.orEmpty()
                    _ui.value = DashboardUi(
                        loading = false,
                        store = info.value,
                        sales = (sales as? Outcome.Ok)?.value,
                        orders = orderList.take(5),
                        lowStock = (low as? Outcome.Ok)?.value.orEmpty(),
                        error = (sales as? Outcome.Err)?.error?.messageFa,
                        offlineNotice = orders is Outcome.Err,
                        setup = setup,
                        orderStatusCounts = countByStatus(orderList),
                    )
                }
            }
        }
    }

    /** Replaces one recent order after a confirmed status write, keeping order and keys. */
    fun onOrderUpdated(order: OrderSummary) {
        val current = _ui.value.orders
        val index = current.indexOfFirst { it.id == order.id }
        if (index < 0) return
        _ui.value = _ui.value.copy(orders = current.toMutableList().apply { set(index, order) })
    }

    private fun computeSetup(): SetupState {
        val secrets = container.secretStore
        return SetupState(
            storeConfigured = settings.storeUrl.isNotBlank() &&
                secrets.contains(SecretStore.WOO_CONSUMER_KEY) &&
                secrets.contains(SecretStore.WOO_CONSUMER_SECRET),
            providerConfigured = settings.providerBaseUrl.isNotBlank() &&
                secrets.contains(SecretStore.PROVIDER_API_KEY),
            mcpConfigured = settings.mcpServerUrl.isNotBlank() || settings.mcpServerName.isNotBlank(),
            terminalEnabled = settings.terminalEnabled,
        )
    }
}

/** Persian label for a WooCommerce order status, matching the order detail sheet. */
private fun orderStatusLabelFa(status: String): String = when (status.lowercase()) {
    "pending" -> "در انتظار پرداخت"
    "processing" -> "در حال آماده‌سازی"
    "on-hold" -> "معلق"
    "completed" -> "تکمیل‌شده"
    "cancelled" -> "لغو‌شده"
    "refunded" -> "مسترد‌شده"
    "failed" -> "ناموفق"
    "checkout-draft" -> "پیش‌نویس"
    else -> status.ifBlank { "نامشخص" }
}

/** Known statuses first in a stable order, then anything unexpected in first-seen order. */
private val statusDisplayOrder = listOf(
    "در انتظار پرداخت",
    "در حال آماده‌سازی",
    "معلق",
    "تکمیل‌شده",
    "لغو‌شده",
    "مسترد‌شده",
    "ناموفق",
    "پیش‌نویس",
)

private fun countByStatus(orders: List<OrderSummary>): Map<String, Int> {
    if (orders.isEmpty()) return emptyMap()
    val counts = orders.groupingBy { orderStatusLabelFa(it.status) }.eachCount()
    val ordered = LinkedHashMap<String, Int>()
    statusDisplayOrder.forEach { label -> counts[label]?.let { ordered[label] = it } }
    counts.forEach { (label, count) -> if (!ordered.containsKey(label)) ordered[label] = count }
    return ordered
}
