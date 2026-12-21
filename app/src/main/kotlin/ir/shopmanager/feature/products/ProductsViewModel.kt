package ir.shopmanager.feature.products

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Product
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ProductsUi(
    val query: String = "",
    val loading: Boolean = false,
    val items: List<Product> = emptyList(),
    val error: String? = null,
    val notConfigured: Boolean = false,
    val searched: Boolean = false,
)

class ProductsViewModel(
    private val container: AppContainer,
    private val storeUrl: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(ProductsUi())
    val ui: StateFlow<ProductsUi> = _ui.asStateFlow()
    private var searchJob: Job? = null

    fun onQueryChange(q: String) {
        _ui.value = _ui.value.copy(query = q)
        searchJob?.cancel()
        if (q.isBlank()) {
            _ui.value = _ui.value.copy(items = emptyList(), searched = false, error = null)
            return
        }
        searchJob = viewModelScope.launch {
            delay(400) // debounce typing
            search()
        }
    }

    fun search() {
        val q = _ui.value.query.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null)
            val store = container.wooStore(storeUrl)
            if (store == null) {
                _ui.value = _ui.value.copy(loading = false, notConfigured = true, searched = true)
                return@launch
            }
            when (val result = store.searchProducts(q)) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(loading = false, items = result.value, searched = true)
                is Outcome.Err -> _ui.value = _ui.value.copy(loading = false, error = result.error.messageFa, searched = true)
            }
        }
    }

    /** Replaces one list item after a confirmed write in the detail sheet, keeping order and keys. */
    fun onProductUpdated(product: Product) {
        val current = _ui.value.items
        val index = current.indexOfFirst { it.id == product.id }
        if (index < 0) return
        _ui.value = _ui.value.copy(items = current.toMutableList().apply { set(index, product) })
    }
}
