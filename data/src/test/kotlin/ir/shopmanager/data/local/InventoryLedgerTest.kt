package ir.shopmanager.data.local

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryLedgerTest {

    private fun entry(
        productId: Long = 10,
        delta: Int = -2,
        key: String = "k-1",
        createdAt: Long = 1_000,
        stockBefore: Int? = 5,
        stockAfter: Int? = 3,
        sku: String = "SKU-1",
    ) = InventoryLedgerEntry(
        productId = productId,
        sku = sku,
        delta = delta,
        type = InventoryEntryType.SALE.code,
        source = InventorySource.WOO.code,
        actor = "agent",
        createdAt = createdAt,
        idempotencyKey = key,
        stockBefore = stockBefore,
        stockAfter = stockAfter,
    )

    // --- idempotency key ---

    @Test
    fun `stock write key is deterministic for the same logical write`() {
        val a = LedgerKeys.stockWrite(10, null, before = 5, after = 3, actor = "agent")
        val b = LedgerKeys.stockWrite(10, null, before = 5, after = 3, actor = "agent")

        assertEquals(a, b)
        assertTrue(a.startsWith("stock:"))
        // 64 hex chars of SHA-256 after the prefix.
        assertEquals(64, a.removePrefix("stock:").length)
    }

    @Test
    fun `stock write key changes when before after actor product or variation changes`() {
        val base = LedgerKeys.stockWrite(10, null, before = 5, after = 3, actor = "agent")

        assertNotEquals(base, LedgerKeys.stockWrite(10, null, before = 5, after = 4, actor = "agent"))
        assertNotEquals(base, LedgerKeys.stockWrite(10, null, before = 4, after = 3, actor = "agent"))
        assertNotEquals(base, LedgerKeys.stockWrite(10, null, before = 5, after = 3, actor = "user"))
        assertNotEquals(base, LedgerKeys.stockWrite(11, null, before = 5, after = 3, actor = "agent"))
        assertNotEquals(base, LedgerKeys.stockWrite(10, 42, before = 5, after = 3, actor = "agent"))
    }

    @Test
    fun `stock write key treats unknown before as a stable marker`() {
        val a = LedgerKeys.stockWrite(10, null, before = null, after = 3, actor = "agent")
        val b = LedgerKeys.stockWrite(10, null, before = null, after = 3, actor = "agent")

        assertEquals(a, b)
        assertNotEquals(a, LedgerKeys.stockWrite(10, null, before = 0, after = 3, actor = "agent"))
    }

    @Test
    fun `custom key is namespaced and deterministic`() {
        val a = LedgerKeys.custom("sync", listOf("10", "1402/01/01"))
        val b = LedgerKeys.custom(" sync ", listOf("10", "1402/01/01"))

        assertEquals(a, b)
        assertTrue(a.startsWith("sync:"))
        assertNotEquals(a, LedgerKeys.custom("sync", listOf("10", "1402/01/02")))
    }

    // --- record ---

    @Test
    fun `record inserts a new row once`() = runTest {
        val ledger = InventoryLedger(FakeLedgerStore())

        val outcome = ledger.record(entry())

        assertTrue(outcome is LedgerOutcome.Recorded)
        assertEquals(1L, (outcome as LedgerOutcome.Recorded).id)
    }

    @Test
    fun `record reports a duplicate key and does not insert twice`() = runTest {
        val store = FakeLedgerStore()
        val ledger = InventoryLedger(store)
        ledger.record(entry())

        val second = ledger.record(entry(delta = -99))

        assertEquals(LedgerOutcome.Duplicate("k-1"), second)
        assertEquals(2, store.insertAttempts)
        assertEquals(1, store.inserted.size)
        // The first row wins; the replay never changes the recorded delta.
        assertEquals(-2, store.inserted.single().delta)
    }

    @Test
    fun `record rejects a blank idempotency key without touching the store`() = runTest {
        val store = FakeLedgerStore()

        val outcome = InventoryLedger(store).record(entry(key = " "))

        assertTrue(outcome is LedgerOutcome.Failed)
        assertEquals(0, store.insertAttempts)
    }

    @Test
    fun `record turns a store failure into a Persian Failed outcome`() = runTest {
        val store = FakeLedgerStore().apply { failWith = IllegalStateException("disk full") }

        val outcome = InventoryLedger(store).record(entry())

        assertTrue(outcome is LedgerOutcome.Failed)
        assertTrue((outcome as LedgerOutcome.Failed).messageFa.contains("disk full"))
        assertTrue(outcome.messageFa.contains("دفتر موجودی"))
    }

    @Test
    fun `recordStockWrite derives delta and key from the write`() = runTest {
        val store = FakeLedgerStore()
        val ledger = InventoryLedger(store)

        val first = ledger.recordStockWrite(
            productId = 10, variationId = null, sku = "SKU-1", before = 5, after = 3,
            type = InventoryEntryType.SALE, source = InventorySource.AGENT, actor = "agent", createdAt = 1,
        )
        val replay = ledger.recordStockWrite(
            productId = 10, variationId = null, sku = "SKU-1", before = 5, after = 3,
            type = InventoryEntryType.SALE, source = InventorySource.AGENT, actor = "agent", createdAt = 2,
        )

        assertTrue(first is LedgerOutcome.Recorded)
        assertTrue(replay is LedgerOutcome.Duplicate)
        val row = store.inserted.single()
        assertEquals(-2, row.delta)
        assertEquals(5, row.stockBefore)
        assertEquals(3, row.stockAfter)
        assertEquals(LedgerKeys.stockWrite(10, null, 5, 3, "agent"), row.idempotencyKey)
    }

    // --- reconcile ---

    @Test
    fun `reconcile agrees when Woo stock equals the newest snapshot plus later deltas`() = runTest {
        val ledger = InventoryLedger(FakeLedgerStore())
        ledger.record(entry(key = "a", createdAt = 1, delta = -2, stockBefore = 5, stockAfter = 3))
        ledger.record(entry(key = "b", createdAt = 2, delta = 1, stockBefore = 3, stockAfter = 4))

        val check = ledger.reconcile(productId = 10, woStock = 4)

        assertTrue(check.matches)
        assertEquals(4, check.expected)
        assertEquals(0, check.difference)
        assertEquals("", check.messageFa)
    }

    @Test
    fun `reconcile reports a Persian discrepancy when Woo stock differs`() = runTest {
        val ledger = InventoryLedger(FakeLedgerStore())
        ledger.record(entry(key = "a", createdAt = 1, delta = -2, stockBefore = 5, stockAfter = 3))

        val check = ledger.reconcile(productId = 10, woStock = 2)

        assertFalse(check.matches)
        assertEquals(3, check.expected)
        assertEquals(-1, check.difference)
        assertTrue(check.messageFa.contains("مغایرت موجودی"))
        assertTrue(check.messageFa.contains("ووکامرس"))
    }

    @Test
    fun `reconcile without any snapshot reports the local sum and cannot compare`() = runTest {
        val ledger = InventoryLedger(FakeLedgerStore())
        ledger.record(entry(key = "a", delta = -2, stockBefore = null, stockAfter = null))

        val check = ledger.reconcile(productId = 10, woStock = 3)

        assertEquals(-2, check.localDelta)
        assertEquals(null, check.expected)
        assertEquals(null, check.difference)
        assertTrue(check.matches)
        assertTrue(check.messageFa.contains("عکس موجودی"))
    }

    @Test
    fun `reconcile only counts rows of the requested product`() = runTest {
        val ledger = InventoryLedger(FakeLedgerStore())
        ledger.record(entry(productId = 10, key = "a", createdAt = 1, stockBefore = 5, stockAfter = 3))
        ledger.record(entry(productId = 11, key = "b", createdAt = 2, delta = -7, stockBefore = 9, stockAfter = 2))

        val check = ledger.reconcile(productId = 10, woStock = 3)

        assertEquals(-2, check.localDelta)
        assertEquals(0, check.difference)
    }

    // --- formatting ---

    @Test
    fun `ledgerDeltaFa keeps the sign and uses Persian digits`() {
        assertEquals("+۳", ledgerDeltaFa(3))
        assertEquals("−۲", ledgerDeltaFa(-2))
        assertEquals("+۰", ledgerDeltaFa(0))
    }

    @Test
    fun `ledgerTypeFa and ledgerSourceFa translate known codes and keep unknown ones`() {
        assertEquals("فروش", ledgerTypeFa(InventoryEntryType.SALE.code))
        assertEquals("ووکامرس", ledgerSourceFa(InventorySource.WOO.code))
        assertEquals("WHATEVER", ledgerTypeFa("WHATEVER"))
        assertEquals("ELSE", ledgerSourceFa("ELSE"))
    }

    @Test
    fun `ledgerDateFa converts an epoch millisecond to a Jalali date`() {
        // 2025-03-20 12:00 UTC is 1403/12/30 (leap day of 1403).
        val date = ledgerDateFa(1_742_472_000_000, kotlinx.datetime.TimeZone.UTC)

        assertEquals("1403/12/30", date)
    }
}
