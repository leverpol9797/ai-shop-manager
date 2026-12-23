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
    /** True while a pull-to-refresh re-runs the last search (the list stays visible). */
    val refreshing: Boolean = false,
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

    /** In-flight store request; cancelled when the query is cleared so stale results never reappear. */
    private var requestJob: Job? = null

    /** Normalized query of the last executed request, used to skip duplicate searches. */
    private var lastSearched: String = ""

    fun onQueryChange(q: String) {
        _ui.value = _ui.value.copy(query = q)
        searchJob?.cancel()
        when (ProductSearch.actionFor(q, lastSearched)) {
            ProductSearch.Action.Clear -> {
                requestJob?.cancel()
                lastSearched = ""
                _ui.value = _ui.value.copy(items = emptyList(), searched = false, error = null, loading = false)
            }
            ProductSearch.Action.TooShort, ProductSearch.Action.Unchanged -> Unit
            ProductSearch.Action.Search -> searchJob = viewModelScope.launch {
                delay(ProductSearch.DEBOUNCE_MILLIS)
                search()
            }
        }
    }

    fun search() {
        val q = ProductSearch.normalize(_ui.value.query)
        if (q.isEmpty()) return
        lastSearched = q
        requestJob = viewModelScope.launch {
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

    /**
     * Pull-to-refresh: re-runs the current search while keeping the list on screen.
     * Falls back to the normal search when nothing was searched yet.
     */
    fun refresh() {
        val q = ProductSearch.normalize(_ui.value.query)
        if (q.isEmpty()) return
        requestJob?.cancel()
        requestJob = viewModelScope.launch {
            _ui.value = _ui.value.copy(refreshing = true, error = null)
            val store = container.wooStore(storeUrl)
            if (store == null) {
                _ui.value = _ui.value.copy(refreshing = false, notConfigured = true, searched = true)
                return@launch
            }
            lastSearched = q
            when (val result = store.searchProducts(q)) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(refreshing = false, items = result.value, searched = true)
                is Outcome.Err -> _ui.value = _ui.value.copy(refreshing = false, error = result.error.messageFa, searched = true)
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
