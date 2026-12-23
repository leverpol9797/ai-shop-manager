package ir.shopmanager.data.local

import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.toPersianDigits
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone

/** Kind of a ledger row. Stored as the enum code, so the table needs no type converter. */
enum class InventoryEntryType(val code: String, val labelFa: String) {
    SALE("SALE", "فروش"),
    RETURN("RETURN", "برگشت"),
    ADJUSTMENT("ADJUSTMENT", "اصلاح"),
    RECEIPT("RECEIPT", "ورود"),
    CORRECTION("CORRECTION", "اصلاح مغایرت"),
    ;

    companion object {
        /** Parses a stored code; null for an unknown value. */
        fun fromCode(code: String): InventoryEntryType? = entries.firstOrNull { it.code == code }
    }
}

/** Where a ledger row came from: a Woo write, a sync, a manual edit or the agent. */
enum class InventorySource(val code: String, val labelFa: String) {
    WOO("WOO", "ووکامرس"),
    SYNC("SYNC", "همگام‌سازی"),
    MANUAL("MANUAL", "دستی"),
    AGENT("AGENT", "دستیار"),
    ;

    companion object {
        fun fromCode(code: String): InventorySource? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Outcome of recording one ledger row.
 *
 * [Duplicate] means the idempotency key already exists: the operation was recorded before, so
 * the caller must not treat it as a new stock change. [Failed] carries a Persian error.
 */
sealed interface LedgerOutcome {
    data class Recorded(val id: Long) : LedgerOutcome
    data class Duplicate(val idempotencyKey: String) : LedgerOutcome
    data class Failed(val messageFa: String) : LedgerOutcome
}

/**
 * Result of comparing the ledger against WooCommerce's reported stock.
 *
 * [expected] is null when the ledger has no snapshot to compare from (no row of this product
 * carried stockAfter yet); [difference] is then null too. Otherwise [difference] is
 * `woStock - expected`, and a non-zero value means the local history does not explain the
 * stock WooCommerce reports.
 */
data class Reconciliation(
    val productId: Long,
    val localDelta: Int,
    val woStock: Int,
    val expected: Int?,
    val difference: Int?,
) {
    val matches: Boolean get() = difference == null || difference == 0

    /** Persian one-line verdict; empty when the two sides agree or nothing can be checked. */
    val messageFa: String
        get() {
            val expected = expected ?: return "برای این محصول هنوز عکس موجودی ثبت نشده است؛ " +
                "فقط ${localDelta.toPersianDigits()} تغییر محلی در دفتر هست و مقایسه ممکن نیست."
            if (difference == 0) return ""
            return "مغایرت موجودی: ووکامرس ${woStock.toPersianDigits()} را گزارش می‌کند ولی دفتر محلی " +
                "${expected.toPersianDigits()} را انتظار دارد (${difference!!.toPersianDigits()} اختلاف، " +
                "جمع تغییرات محلی: ${localDelta.toPersianDigits()}). ووکامرس مرجع است؛ عملیات اخیر را بررسی کن."
        }
}

/**
 * The subset of ledger storage [InventoryLedger] needs.
 *
 * [InventoryLedgerDao] implements it; tests pass an in-memory fake instead of Room. [insert]
 * returns the new row id, or -1 when the idempotency key already exists.
 */
interface InventoryLedgerStore {
    suspend fun insert(entry: InventoryLedgerEntry): Long
    suspend fun bySku(sku: String): List<InventoryLedgerEntry>
    suspend fun byProduct(productId: Long): List<InventoryLedgerEntry>
    suspend fun sumDelta(productId: Long): Int
    fun recent(limit: Int): Flow<List<InventoryLedgerEntry>>
}

/**
 * Local history of stock-affecting operations plus reconciliation against WooCommerce.
 *
 * The ledger never changes stock itself: a row is written only after a Woo write succeeded (or
 * for a sync/manual import), and WooCommerce stays the source of truth. Recording is idempotent
 * through [InventoryLedgerEntry.idempotencyKey]; the UNIQUE index rejects a replay even when two
 * callers race, and the insert's `-1` result is reported as [LedgerOutcome.Duplicate].
 */
class InventoryLedger(private val store: InventoryLedgerStore) {

    /** Newest rows first, observed live for the UI. */
    fun recent(limit: Int = 50): Flow<List<InventoryLedgerEntry>> = store.recent(limit)

    /** Records [entry] unless its idempotency key exists. */
    suspend fun record(entry: InventoryLedgerEntry): LedgerOutcome {
        if (entry.idempotencyKey.isBlank()) {
            return LedgerOutcome.Failed("کلید یکتا خالی است؛ ثبت انجام نشد.")
        }
        return try {
            val id = store.insert(entry)
            if (id == -1L) LedgerOutcome.Duplicate(entry.idempotencyKey) else LedgerOutcome.Recorded(id)
        } catch (e: Exception) {
            // INSERT OR IGNORE normally returns -1, but a schema/IO error must not crash a caller
            // that is already past a successful store write.
            LedgerOutcome.Failed("ثبت در دفتر موجودی ممکن نشد: ${e.message ?: "خطای ناشناخته"}")
        }
    }

    /**
     * Records a stock write that the store already confirmed.
     *
     * The key is derived from the write itself ([LedgerKeys.stockWrite]), so calling this twice for
     * the same confirmed write records one row and returns [LedgerOutcome.Duplicate] the second
     * time. Call it only after a successful Woo write: the ledger must never claim a change the
     * store did not apply.
     */
    suspend fun recordStockWrite(
        productId: Long,
        variationId: Long?,
        sku: String,
        before: Int?,
        after: Int,
        type: InventoryEntryType,
        source: InventorySource,
        actor: String,
        reason: String? = null,
        refOrderId: Long? = null,
        createdAt: Long = System.currentTimeMillis(),
    ): LedgerOutcome {
        val delta = if (before == null) 0 else after - before
        return record(
            InventoryLedgerEntry(
                productId = productId,
                variationId = variationId,
                sku = sku,
                delta = delta,
                type = type.code,
                source = source.code,
                refOrderId = refOrderId,
                actor = actor,
                reason = reason,
                createdAt = createdAt,
                idempotencyKey = LedgerKeys.stockWrite(productId, variationId, before, after, actor),
                stockBefore = before,
                stockAfter = after,
            ),
        )
    }

    /** Rows of one SKU, newest first. */
    suspend fun bySku(sku: String): List<InventoryLedgerEntry> = store.bySku(sku.trim())

    /** Sum of the signed deltas of one product. */
    suspend fun sumDelta(productId: Long): Int = store.sumDelta(productId)

    /**
     * Compares the ledger with [woStock] as WooCommerce reports it now.
     *
     * The newest row that carries a [InventoryLedgerEntry.stockAfter] snapshot is the baseline;
     * the expected current stock is that snapshot plus the deltas recorded after it. With no
     * snapshot the comparison is not possible and only the local sum is reported.
     */
    suspend fun reconcile(productId: Long, woStock: Int): Reconciliation {
        val rows = store.byProduct(productId) // oldest first
        val local = rows.sumOf { it.delta }
        val baselineIndex = rows.indexOfLast { it.stockAfter != null }
        if (baselineIndex < 0) {
            return Reconciliation(productId, local, woStock, expected = null, difference = null)
        }
        val baseline = rows[baselineIndex]
        val after = rows.drop(baselineIndex + 1).sumOf { it.delta }
        val expected = (baseline.stockAfter ?: 0) + after
        return Reconciliation(productId, local, woStock, expected = expected, difference = woStock - expected)
    }
}

/**
 * Pure idempotency-key and formatting helpers, kept out of [InventoryLedger] so they are
 * testable on the JVM without Room.
 */
object LedgerKeys {
    /**
     * Deterministic key of one stock write: `stock:sha256("stock:<target>:<before>:<after>:<actor>")`,
     * hex-encoded, where target is `<productId>` or `<productId>/<variationId>`.
     *
     * The same logical write always produces the same key, so a retry after a crash is detected
     * as a duplicate, while a different before/after value or actor is a new key.
     */
    fun stockWrite(
        productId: Long,
        variationId: Long? = null,
        before: Int?,
        after: Int,
        actor: String,
    ): String {
        val target = if (variationId == null) "$productId" else "$productId/$variationId"
        val payload = "stock:$target:${before ?: "null"}:$after:${actor.trim()}"
        return "stock:" + sha256Hex(payload)
    }

    /** Generic key for rows that are not Woo writes (sync, manual import, agent action). */
    fun custom(kind: String, parts: List<String>): String {
        val prefix = kind.trim().lowercase()
        return prefix + ":" + sha256Hex((listOf(prefix) + parts).joinToString(":"))
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/** Persian (Jalali) date of a ledger row, for UI and tool output. */
fun ledgerDateFa(createdAt: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String =
    JalaliDate.fromInstant(Instant.fromEpochMilliseconds(createdAt), zone).toString()

/** Signed delta with Persian digits, e.g. `+۳`, `−۲`; zero is shown as `+۰`. */
fun ledgerDeltaFa(delta: Int): String = (if (delta < 0) "−" else "+") + kotlin.math.abs(delta).toPersianDigits()

/** Type label for a stored code; unknown codes are shown verbatim. */
fun ledgerTypeFa(code: String): String = InventoryEntryType.fromCode(code)?.labelFa ?: code

/** Source label for a stored code; unknown codes are shown verbatim. */
fun ledgerSourceFa(code: String): String = InventorySource.fromCode(code)?.labelFa ?: code
