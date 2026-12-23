package ir.shopmanager.data.woo

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Customer
import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderLine
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.SalesReport
import ir.shopmanager.core.model.StockStatus
import ir.shopmanager.core.model.StoreInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Direct WooCommerce REST client (wc/v3). Forms and buttons use this path, never the LLM.
 * The Agent reaches the same operations through tools wrapping this interface.
 */
interface WooStore {
    suspend fun testConnection(): Outcome<StoreInfo>
    suspend fun salesReport(): Outcome<SalesReport>
    suspend fun recentOrders(limit: Int = 10): Outcome<List<OrderSummary>>
    suspend fun searchProducts(query: String, limit: Int = 20): Outcome<List<Product>>
    suspend fun lowStockProducts(threshold: Int = 3, limit: Int = 10): Outcome<List<Product>>
    suspend fun productBySku(sku: String): Outcome<Product?>
    suspend fun product(id: Long): Outcome<Product>

    /** Order header and line items for the invoice screen; no customer PII is mapped. */
    suspend fun orderDetail(id: Long): Outcome<OrderDetail>

    /**
     * One page of customers, optionally narrowed by [search] (name, username or e-mail).
     * Only contact fields are mapped; billing/shipping addresses are dropped.
     */
    suspend fun customers(page: Int = 1, search: String = ""): Outcome<List<Customer>>

    /** One customer by id. */
    suspend fun customer(id: Long): Outcome<Customer>
}

/** Credentials live only in memory for the duration of a request; they come from the Keystore. */
data class WooCredentials(val baseUrl: String, val consumerKey: String, val consumerSecret: String) {
    /**
     * Accepts "shop.example.com", "https://shop.example.com" or a full wp-json URL.
     * Real stores are HTTPS only; plain HTTP is tolerated solely for loopback hosts (local tests).
     */
    fun normalizedBase(): HttpUrl? {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val hasScheme = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        val candidate = when {
            trimmed.startsWith("http://") -> trimmed
            trimmed.startsWith("https://") -> trimmed
            else -> "https://$trimmed"
        }
        val url = candidate.toHttpUrlOrNull() ?: return null
        val loopback = url.host in setOf("localhost", "127.0.0.1", "::1")
        if (url.scheme == "http" && !loopback) {
            return url.newBuilder().scheme("https").build()
        }
        if (url.scheme != "https" && !(url.scheme == "http" && loopback && hasScheme)) return null
        return url
    }
}

class WooRestClient(
    private val credentials: WooCredentials,
    private val client: OkHttpClient = defaultClient(),
    private val logger: AppLogger? = null,
) : WooStore {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun testConnection(): Outcome<StoreInfo> = get("/wp-json/wc/v3/system_status") { body ->
        val root = body.jsonObject
        val store = root["settings"]?.jsonObject
        val currency = store?.get("currency")?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull ?: "IRR"
        val name = store?.get("title")?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
            ?: credentials.normalizedBase()?.host ?: ""
        StoreInfo(
            name = name,
            url = credentials.normalizedBase()?.toString() ?: credentials.baseUrl,
            currency = currency,
            wcVersion = root["environment"]?.jsonObject?.get("version")?.jsonPrimitive?.contentOrNull ?: "?",
        )
    }

    override suspend fun salesReport(): Outcome<SalesReport> = get("/wp-json/wc/v3/reports/sales") { body ->
        val totals = if (body is JsonArray) body.firstOrNull()?.jsonObject ?: JsonObject(emptyMap()) else body.jsonObject
        SalesReport(
            totalSales = totals["total_sales"]?.jsonPrimitive?.contentOrNull ?: "0",
            netSales = totals["net_sales"]?.jsonPrimitive?.contentOrNull ?: "0",
            totalOrders = totals["total_orders"]?.jsonPrimitive?.intOrNull ?: 0,
            currency = "",
        )
    }

    override suspend fun recentOrders(limit: Int): Outcome<List<OrderSummary>> =
        get("/wp-json/wc/v3/orders", mapOf("per_page" to limit.toString(), "orderby" to "date", "order" to "desc")) { body ->
            body.jsonArray.map { it.jsonObject.toOrderSummary() }
        }

    override suspend fun searchProducts(query: String, limit: Int): Outcome<List<Product>> =
        get(
            "/wp-json/wc/v3/products",
            mapOf("search" to query, "per_page" to limit.toString(), "status" to "any"),
        ) { body -> body.jsonArray.map { it.jsonObject.toProduct() } }

    override suspend fun lowStockProducts(threshold: Int, limit: Int): Outcome<List<Product>> =
        get(
            "/wp-json/wc/v3/products",
            mapOf("stock_status" to "instock", "per_page" to "100", "orderby" to "id", "order" to "asc"),
        ) { body ->
            body.jsonArray.map { it.jsonObject.toProduct() }
                .filter { it.manageStock && (it.stockQuantity ?: Int.MAX_VALUE) <= threshold }
                .sortedBy { it.stockQuantity ?: Int.MAX_VALUE }
                .take(limit)
        }

    override suspend fun productBySku(sku: String): Outcome<Product?> {
        val clean = sku.trim()
        if (clean.isEmpty()) return Outcome.Ok(null)
        return get("/wp-json/wc/v3/products", mapOf("sku" to clean)) { body ->
            body.jsonArray.firstOrNull()?.jsonObject?.toProduct()
        }.mapVariationFallback(clean)
    }

    private suspend fun Outcome<Product?>.mapVariationFallback(sku: String): Outcome<Product?> {
        if (this !is Outcome.Ok || value != null) return this
        return get("/wp-json/wc/v3/products", mapOf("type" to "variation", "sku" to sku)) { body ->
            body.jsonArray.firstOrNull()?.jsonObject?.toProduct()
        }
    }

    override suspend fun product(id: Long): Outcome<Product> =
        get("/wp-json/wc/v3/products/$id") { body -> body.jsonObject.toProduct() }

    override suspend fun orderDetail(id: Long): Outcome<OrderDetail> =
        get("/wp-json/wc/v3/orders/$id") { body -> body.jsonObject.toOrderDetail() }

    override suspend fun customers(page: Int, search: String): Outcome<List<Customer>> {
        val query = buildMap {
            put("per_page", CUSTOMERS_PAGE_SIZE.toString())
            put("page", page.coerceAtLeast(1).toString())
            put("orderby", "id")
            put("order", "desc")
            if (search.isNotBlank()) put("search", search.trim())
        }
        return get("/wp-json/wc/v3/customers", query) { body ->
            body.jsonArray.map { it.jsonObject.toCustomer() }
        }
    }

    override suspend fun customer(id: Long): Outcome<Customer> =
        get("/wp-json/wc/v3/customers/$id") { body -> body.jsonObject.toCustomer() }

    private suspend fun <T> get(
        path: String,
        query: Map<String, String> = emptyMap(),
        parse: (kotlinx.serialization.json.JsonElement) -> T,
    ): Outcome<T> = withContext(Dispatchers.IO) {
        val base = credentials.normalizedBase()
            ?: return@withContext Outcome.Err(AppError.InvalidUrl())
        val url = base.newBuilder().apply {
            // path may contain /wp-json/... segments
            encodedPath(base.encodedPath.trimEnd('/') + path)
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(credentials.consumerKey, credentials.consumerSecret))
            .header("Accept", "application/json")
            .header("User-Agent", "ShopManager-Android/0.1")
            .get()
            .build()
        logger?.d("Woo", "GET ${url.encodedPath} ${url.query}")
        try {
            client.newCall(request).execute().use { response ->
                logger?.d("Woo", "GET ${url.encodedPath} -> ${response.code}")
                val text = response.body?.string().orEmpty()
                when (response.code) {
                    200, 201 -> try {
                        Outcome.Ok(parse(json.parseToJsonElement(text)))
                    } catch (e: Exception) {
                        Outcome.Err(AppError.Parse())
                    }
                    401 -> Outcome.Err(AppError.Unauthorized())
                    403 -> Outcome.Err(AppError.Forbidden())
                    404 -> Outcome.Err(AppError.NotFound("آدرس REST ووکامرس پیدا نشد. مسیر wp-json/wc/v3 را بررسی کن."))
                    429 -> Outcome.Err(AppError.RateLimited())
                    in 500..599 -> Outcome.Err(AppError.Server(response.code))
                    else -> Outcome.Err(AppError.Server(response.code, "پاسخ نامنتظره از فروشگاه (${response.code})."))
                }
            }
        } catch (e: SocketTimeoutException) {
            logger?.w("Woo", "Timeout on ${url.host}")
            Outcome.Err(AppError.Timeout())
        } catch (e: UnknownHostException) {
            logger?.w("Woo", "Unknown host ${url.host}")
            Outcome.Err(AppError.Network("آدرس فروشگاه پیدا نشد."))
        } catch (e: IOException) {
            logger?.e("Woo", "I/O error on ${url.host}", e)
            Outcome.Err(AppError.Network())
        }
    }

    companion object {
        /** Customers per request; WooCommerce caps per_page at 100. */
        const val CUSTOMERS_PAGE_SIZE = 50

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

private fun JsonObject.toProduct(): Product {
    val stock = this["stock_status"]?.jsonPrimitive?.contentOrNull
    return Product(
        id = this["id"]?.jsonPrimitive?.longOrNull ?: 0,
        parentId = this["parent_id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 },
        name = this["name"]?.jsonPrimitive?.contentOrNull ?: "",
        sku = this["sku"]?.jsonPrimitive?.contentOrNull ?: "",
        price = this["price"]?.jsonPrimitive?.contentOrNull ?: "",
        regularPrice = this["regular_price"]?.jsonPrimitive?.contentOrNull ?: "",
        stockStatus = when (stock) {
            "instock" -> StockStatus.InStock
            "outofstock" -> StockStatus.OutOfStock
            "onbackorder" -> StockStatus.OnBackorder
            else -> StockStatus.Unknown
        },
        stockQuantity = this["stock_quantity"]?.jsonPrimitive?.intOrNull,
        manageStock = this["manage_stock"]?.jsonPrimitive?.booleanOrNull ?: false,
        imageUrl = this["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("src")?.jsonPrimitive?.contentOrNull,
        type = this["type"]?.jsonPrimitive?.contentOrNull ?: "simple",
        description = this["description"]?.jsonPrimitive?.contentOrNull
            ?: this["short_description"]?.jsonPrimitive?.contentOrNull ?: "",
        status = this["status"]?.jsonPrimitive?.contentOrNull ?: "",
    )
}

private fun JsonObject.toOrderSummary(): OrderSummary = OrderSummary(
    id = this["id"]?.jsonPrimitive?.longOrNull ?: 0,
    number = this["number"]?.jsonPrimitive?.contentOrNull ?: (this["id"]?.jsonPrimitive?.contentOrNull ?: ""),
    status = this["status"]?.jsonPrimitive?.contentOrNull ?: "",
    total = this["total"]?.jsonPrimitive?.contentOrNull ?: "0",
    currency = this["currency"]?.jsonPrimitive?.contentOrNull ?: "",
    dateCreated = this["date_created"]?.jsonPrimitive?.contentOrNull ?: "",
    itemsCount = this["line_items"]?.jsonArray?.size ?: 0,
)

/** Maps only invoice-relevant fields; customer/billing/shipping fields are intentionally ignored. */
private fun JsonObject.toOrderDetail(): OrderDetail = OrderDetail(
    id = this["id"]?.jsonPrimitive?.longOrNull ?: 0,
    number = this["number"]?.jsonPrimitive?.contentOrNull ?: (this["id"]?.jsonPrimitive?.contentOrNull ?: ""),
    status = this["status"]?.jsonPrimitive?.contentOrNull ?: "",
    currency = this["currency"]?.jsonPrimitive?.contentOrNull ?: "",
    total = this["total"]?.jsonPrimitive?.contentOrNull ?: "0",
    dateCreated = this["date_created"]?.jsonPrimitive?.contentOrNull ?: "",
    lines = this["line_items"]?.jsonArray?.map { it.jsonObject.toOrderLine() }.orEmpty(),
)

private fun JsonObject.toOrderLine(): OrderLine = OrderLine(
    id = this["id"]?.jsonPrimitive?.longOrNull ?: 0,
    name = this["name"]?.jsonPrimitive?.contentOrNull ?: "",
    quantity = this["quantity"]?.jsonPrimitive?.intOrNull ?: 0,
    total = this["total"]?.jsonPrimitive?.contentOrNull ?: "0",
)

/**
 * Maps a customer payload to the contact fields only. The billing phone is preferred and the
 * shipping phone is used when billing is empty; both address objects themselves are dropped.
 * `orders_count` is absent on some store responses, so it stays null instead of a fake zero.
 */
private fun JsonObject.toCustomer(): Customer {
    val billing = this["billing"]?.let { element -> (element as? JsonObject) }
    val shipping = this["shipping"]?.let { element -> (element as? JsonObject) }
    val phone = billing?.get("phone")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        ?: shipping?.get("phone")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    return Customer(
        id = this["id"]?.jsonPrimitive?.longOrNull ?: 0,
        firstName = this["first_name"]?.jsonPrimitive?.contentOrNull ?: "",
        lastName = this["last_name"]?.jsonPrimitive?.contentOrNull ?: "",
        email = this["email"]?.jsonPrimitive?.contentOrNull ?: "",
        username = this["username"]?.jsonPrimitive?.contentOrNull ?: "",
        phone = phone,
        ordersCount = this["orders_count"]?.jsonPrimitive?.intOrNull,
    )
}
