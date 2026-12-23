package ir.shopmanager.feature.customers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Customer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CustomersUi(
    val query: String = "",
    val loading: Boolean = false,
    /** True while a pull-to-refresh re-runs the last request (the list stays visible). */
    val refreshing: Boolean = false,
    val items: List<Customer> = emptyList(),
    val error: String? = null,
    val notConfigured: Boolean = false,
    /** True once a request finished, so an empty list means "no match" instead of "not asked yet". */
    val searched: Boolean = false,
    /** Customer whose detail sheet is open; the sheet is part of the screen state. */
    val selected: Customer? = null,
    /** Detail of the selected customer after `customer(id)`, when the list row was incomplete. */
    val selectedDetailLoading: Boolean = false,
    val selectedDetailError: String? = null,
)

/**
 * Customer list state: a debounced search over the Woo customer endpoint, pull-to-refresh and
 * a read-only detail selection. No editing in this version.
 */
class CustomersViewModel(
    private val container: AppContainer,
    private val storeUrl: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(CustomersUi())
    val ui: StateFlow<CustomersUi> = _ui.asStateFlow()
    private var searchJob: Job? = null

    /** Normalized query of the last executed request, used to skip duplicate searches. */
    private var lastSearched: String = ""

    fun onQueryChange(raw: String) {
        _ui.value = _ui.value.copy(query = raw)
        searchJob?.cancel()
        val query = raw.trim()
        when {
            query.isEmpty() -> {
                lastSearched = ""
                _ui.value = _ui.value.copy(items = emptyList(), searched = false, error = null, loading = false)
            }
            query == lastSearched -> Unit
            else -> searchJob = viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MILLIS)
                search()
            }
        }
    }

    fun search() {
        val query = _ui.value.query.trim()
        if (query.isEmpty()) return
        lastSearched = query
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null)
            fetch(query, refreshing = false)
        }
    }

    /** Pull-to-refresh: re-runs the current search while keeping the list on screen. */
    fun refresh() {
        val query = _ui.value.query.trim()
        if (query.isEmpty()) return
        lastSearched = query
        viewModelScope.launch {
            _ui.value = _ui.value.copy(refreshing = true, error = null)
            fetch(query, refreshing = true)
        }
    }

    fun open(customer: Customer) {
        _ui.value = _ui.value.copy(selected = customer, selectedDetailError = null)
        // The list row already has everything the detail sheet shows; refresh it from the
        // single-customer endpoint so the sheet reflects the store, not a stale page.
        viewModelScope.launch {
            _ui.value = _ui.value.copy(selectedDetailLoading = true)
            val store = container.wooStore(storeUrl)
            if (store == null) {
                _ui.value = _ui.value.copy(selectedDetailLoading = false, notConfigured = true)
                return@launch
            }
            val result = store.customer(customer.id)
            // The sheet may have been closed while the request was in flight; never reopen it.
            if (_ui.value.selected?.id != customer.id) return@launch
            when (result) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(selectedDetailLoading = false, selected = result.value)
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    selectedDetailLoading = false,
                    selectedDetailError = result.error.messageFa,
                )
            }
        }
    }

    fun closeDetail() {
        _ui.value = _ui.value.copy(selected = null, selectedDetailError = null, selectedDetailLoading = false)
    }

    private suspend fun fetch(query: String, refreshing: Boolean) {
        val store = container.wooStore(storeUrl)
        if (store == null) {
            _ui.value = _ui.value.copy(loading = false, refreshing = false, notConfigured = true, searched = true)
            return
        }
        when (val result = store.customers(page = 1, search = query)) {
            is Outcome.Ok -> _ui.value = _ui.value.copy(
                loading = false,
                refreshing = false,
                items = result.value,
                searched = true,
                error = null,
            )
            is Outcome.Err -> _ui.value = _ui.value.copy(
                loading = false,
                refreshing = false,
                error = result.error.messageFa,
                searched = true,
            )
        }
    }

    companion object {
        /** Quiet time after the last keystroke before a search runs, same as products. */
        const val SEARCH_DEBOUNCE_MILLIS: Long = 400L
    }
}
