package ir.shopmanager.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.SalesReport
import ir.shopmanager.core.model.StoreInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DashboardUi(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val store: StoreInfo? = null,
    val sales: SalesReport? = null,
    val orders: List<OrderSummary> = emptyList(),
    val lowStock: List<Product> = emptyList(),
    val offlineNotice: Boolean = false,
)

class DashboardViewModel(
    private val container: AppContainer,
    private val storeUrl: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(DashboardUi())
    val ui: StateFlow<DashboardUi> = _ui.asStateFlow()

    init {
        load()
    }

    fun load(refresh: Boolean = false) {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = !refresh, refreshing = refresh, error = null)
            val store = container.wooStore(storeUrl)
            if (store == null) {
                _ui.value = DashboardUi(
                    loading = false,
                    error = "فروشگاه هنوز تنظیم نشده. از بخش تنظیمات آدرس فروشگاه و کلیدهای ووکامرس را وارد کن.",
                )
                return@launch
            }
            when (val info = store.testConnection()) {
                is Outcome.Err -> {
                    _ui.value = DashboardUi(loading = false, error = info.error.messageFa)
                    return@launch
                }
                is Outcome.Ok -> {
                    val sales = store.salesReport()
                    val orders = store.recentOrders(5)
                    val low = store.lowStockProducts(3, 8)
                    _ui.value = DashboardUi(
                        loading = false,
                        store = info.value,
                        sales = (sales as? Outcome.Ok)?.value,
                        orders = (orders as? Outcome.Ok)?.value.orEmpty(),
                        lowStock = (low as? Outcome.Ok)?.value.orEmpty(),
                        error = (sales as? Outcome.Err)?.error?.messageFa,
                        offlineNotice = orders is Outcome.Err,
                    )
                }
            }
        }
    }
}
