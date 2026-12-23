package ir.shopmanager.core.model

/** A product or variation row as the shop UI needs it. WooCommerce is the source of truth. */
data class Product(
    val id: Long,
    val parentId: Long?,
    val name: String,
    val sku: String,
    val price: String,
    val regularPrice: String,
    val stockStatus: StockStatus,
    val stockQuantity: Int?,
    val manageStock: Boolean,
    val imageUrl: String?,
    val type: String,
    /** Short description as the store returned it; used as the expected value before a guarded edit. */
    val description: String = "",
    /** WooCommerce status ("draft", "publish", ...); empty when the store did not report it. */
    val status: String = "",
) {
    val isVariation: Boolean get() = parentId != null
    val stockLabelFa: String
        get() = when {
            stockStatus == StockStatus.OutOfStock -> "ناموجود"
            manageStock && stockQuantity != null -> "موجودی: $stockQuantity"
            stockStatus == StockStatus.OnBackorder -> "قابل سفارش (پیش‌خرید)"
            else -> "موجود"
        }
}

enum class StockStatus { InStock, OutOfStock, OnBackorder, Unknown }

/** Minimal order summary for the dashboard and recent list. No customer PII is kept here. */
data class OrderSummary(
    val id: Long,
    val number: String,
    val status: String,
    val total: String,
    val currency: String,
    val dateCreated: String,
    val itemsCount: Int,
)

/** One line of an order. The line total is a decimal string in the store currency. */
data class OrderLine(
    val id: Long,
    val name: String,
    val quantity: Int,
    val total: String,
)

/**
 * Order header and lines needed by the invoice screen. Customer name, phone, email and
 * address are deliberately not modelled, so no customer PII leaves the store request.
 */
data class OrderDetail(
    val id: Long,
    val number: String,
    val status: String,
    val currency: String,
    val total: String,
    val dateCreated: String,
    val lines: List<OrderLine>,
)

data class SalesReport(
    val totalSales: String,
    val netSales: String,
    val totalOrders: Int,
    val currency: String,
)

/**
 * A customer row from the WooCommerce customers endpoint.
 *
 * Only the contact fields the REST response actually carries are modelled; the billing and
 * shipping address objects are deliberately dropped, so no street address, city or postcode
 * is kept. [phone] is the billing phone (or the shipping one when billing is empty) and
 * [ordersCount] is null when the store does not report it.
 */
data class Customer(
    val id: Long,
    val firstName: String,
    val lastName: String,
    val email: String,
    val username: String,
    val phone: String?,
    val ordersCount: Int?,
) {
    /** First+last name, falling back to username and then e-mail, for list rows and tool output. */
    val displayName: String
        get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { username }
            .ifBlank { email }
}

/** Snapshot of what the connection test returned. */
data class StoreInfo(
    val name: String,
    val url: String,
    val currency: String,
    val wcVersion: String,
)
