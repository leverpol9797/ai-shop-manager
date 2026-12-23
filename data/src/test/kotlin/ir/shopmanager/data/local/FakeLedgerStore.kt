package ir.shopmanager.data.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * In-memory [InventoryLedgerStore] for JVM tests: it keeps the same UNIQUE-key contract as the
 * Room DAO (a duplicate key returns -1 and inserts nothing) without needing Android.
 */
class FakeLedgerStore : InventoryLedgerStore {
    private val rows = mutableListOf<InventoryLedgerEntry>()
    private val keys = mutableSetOf<String>()
    private val recentFlow = MutableStateFlow<List<InventoryLedgerEntry>>(emptyList())
    private var nextId = 1L

    /** Every insert attempt, including duplicates, so tests can assert on retries. */
    val inserted: List<InventoryLedgerEntry> get() = rows.toList()
    var insertAttempts: Int = 0
        private set
    var failWith: Exception? = null

    override suspend fun insert(entry: InventoryLedgerEntry): Long {
        insertAttempts++
        failWith?.let { throw it }
        if (!keys.add(entry.idempotencyKey)) return -1L
        val stored = entry.copy(id = nextId++)
        rows += stored
        recentFlow.value = rows.sortedWith(compareByDescending<InventoryLedgerEntry> { it.createdAt }.thenByDescending { it.id })
        return stored.id
    }

    override suspend fun bySku(sku: String): List<InventoryLedgerEntry> =
        rows.filter { it.sku == sku }.sortedWith(compareByDescending<InventoryLedgerEntry> { it.createdAt }.thenByDescending { it.id })

    override suspend fun byProduct(productId: Long): List<InventoryLedgerEntry> =
        rows.filter { it.productId == productId }.sortedWith(compareBy<InventoryLedgerEntry> { it.createdAt }.thenBy { it.id })

    override suspend fun sumDelta(productId: Long): Int = rows.filter { it.productId == productId }.sumOf { it.delta }

    override fun recent(limit: Int): Flow<List<InventoryLedgerEntry>> = MutableStateFlow(recentFlow.value.take(limit))
}
