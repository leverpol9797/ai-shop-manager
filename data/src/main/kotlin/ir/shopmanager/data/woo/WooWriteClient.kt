package ir.shopmanager.data.woo

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.StockStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Result of a guarded write: the value seen before writing and the value read back afterwards.
 * Numeric values (stock quantity) are rendered as decimal strings.
 * On a precondition mismatch [previousValue] is the value the caller expected and [currentValue]
 * is the value the store actually returned; on a completed write [previousValue] is the old value.
 */
data class WriteCheck(
    val confirmed: Boolean,
    val previousValue: String?,
    val currentValue: String?,
)

/**
 * Write operations against WooCommerce REST. Every implementation must be safe:
 * check the expected value first, write one absolute field, then verify by reading back.
 */
interface WooStoreWriter {
    suspend fun updateProductPrice(
        productId: Long,
        variationId: Long?,
        expectedPrice: String,
        newPrice: String,
    ): Outcome<WriteCheck>

    suspend fun updateStockQuantity(
        productId: Long,
        variationId: Long?,
        expectedQuantity: Int?,
        newQuantity: Int,
    ): Outcome<WriteCheck>

    suspend fun updateOrderStatus(
        orderId: Long,
        expectedStatus: String,
        newStatus: String,
    ): Outcome<WriteCheck>

    /**
     * Creates one simple product and reads it back by id. [status] is "draft" or "publish";
     * [regularPrice] defaults to [price] and [stockQuantity] is only sent when [manageStock] is true.
     */
    suspend fun createProduct(
        name: String,
        description: String,
        price: String,
        regularPrice: String? = null,
        stockQuantity: Int? = null,
        manageStock: Boolean = false,
        status: String = "draft",
    ): Outcome<Product>

    /**
     * Guarded write of the descriptive fields (name, description, status) of one product.
     * Every expected value that is passed must still match the store, otherwise nothing is written.
     */
    suspend fun updateProductDetails(
        productId: Long,
        expectedName: String? = null,
        expectedDescription: String? = null,
        expectedStatus: String? = null,
        name: String? = null,
        description: String? = null,
        status: String? = null,
    ): Outcome<WriteCheck>
}

/**
 * Optimistic-concurrency writer for WooCommerce (wc/v3).
 *
 * WooCommerce does not support an Idempotency-Key header, so a blind PUT retry could apply a
 * change twice or overwrite a newer value. Each write therefore follows: GET and compare with
 * the expected value, PUT only the single absolute field, GET again and confirm the read-back.
 * A PUT is never retried automatically.
 *
 * Values are compared exactly after trimming; callers should pass values as the store returned
 * them. Stock writes assume stock management is enabled for the product.
 */
class WooWriteClient(
    private val credentials: WooCredentials,
    private val client: OkHttpClient = WooRestClient.defaultClient(),
    private val logger: AppLogger? = null,
) : WooStoreWriter {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun updateProductPrice(
        productId: Long,
        variationId: Long?,
        expectedPrice: String,
        newPrice: String,
    ): Outcome<WriteCheck> = guardedWrite(
        path = productPath(productId, variationId),
        field = "regular_price",
        expected = expectedPrice,
        desired = newPrice,
        newValue = JsonPrimitive(newPrice),
    ) { root -> root["regular_price"]?.jsonPrimitive?.contentOrNull }

    override suspend fun updateStockQuantity(
        productId: Long,
        variationId: Long?,
        expectedQuantity: Int?,
        newQuantity: Int,
    ): Outcome<WriteCheck> = guardedWrite(
        path = productPath(productId, variationId),
        field = "stock_quantity",
        expected = expectedQuantity?.toString(),
        desired = newQuantity.toString(),
        newValue = JsonPrimitive(newQuantity),
    ) { root -> root["stock_quantity"]?.jsonPrimitive?.intOrNull?.toString() }

    override suspend fun updateOrderStatus(
        orderId: Long,
        expectedStatus: String,
        newStatus: String,
    ): Outcome<WriteCheck> = guardedWrite(
        path = "/wp-json/wc/v3/orders/$orderId",
        field = "status",
        expected = expectedStatus,
        desired = newStatus,
        newValue = JsonPrimitive(newStatus),
    ) { root -> root["status"]?.jsonPrimitive?.contentOrNull }

    override suspend fun createProduct(
        name: String,
        description: String,
        price: String,
        regularPrice: String?,
        stockQuantity: Int?,
        manageStock: Boolean,
        status: String,
    ): Outcome<Product> {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return Outcome.Err(AppError.Unknown(PRODUCT_NAME_REQUIRED))
        if (!ProductStatus.isAllowed(status)) return Outcome.Err(AppError.Unknown(PRODUCT_STATUS_INVALID))
        if (!PRICE_PATTERN.matches(price.trim())) return Outcome.Err(AppError.Unknown(PRODUCT_PRICE_INVALID))
        val regular = regularPrice?.trim()?.takeIf { it.isNotEmpty() }
        if (regular != null && !PRICE_PATTERN.matches(regular)) {
            return Outcome.Err(AppError.Unknown(PRODUCT_PRICE_INVALID))
        }
        if (stockQuantity != null && stockQuantity < 0) {
            return Outcome.Err(AppError.Unknown(PRODUCT_STOCK_INVALID))
        }

        val payload = createProductPayload(
            name = cleanName,
            description = description,
            price = price.trim(),
            regularPrice = regular ?: price.trim(),
            stockQuantity = stockQuantity.takeIf { manageStock },
            manageStock = manageStock,
            status = status,
        ).toString()
        logger?.d(TAG, "POST /wp-json/wc/v3/products status=${status.take(20)}")
        val created = when (val post = execute("POST", PRODUCTS_PATH, payload) { text -> json.parseToJsonElement(text).jsonObject }) {
            is Outcome.Err -> return Outcome.Err(post.error)
            is Outcome.Ok -> post.value
        }
        val id = created["id"]?.jsonPrimitive?.longOrNull
        if (id == null || id <= 0) return Outcome.Err(AppError.Parse())

        // Read back by id: only the store's own answer counts as the created product.
        return when (val readBack = execute("GET", productPath(id, null)) { text -> json.parseToJsonElement(text).jsonObject }) {
            is Outcome.Err -> Outcome.Err(readBack.error)
            is Outcome.Ok -> {
                val product = readBack.value.toProductModel()
                if (product.name == cleanName) {
                    logger?.i(TAG, "Created product id=$id confirmed")
                    Outcome.Ok(product)
                } else {
                    logger?.w(TAG, "Created product id=$id read-back name mismatch")
                    Outcome.Err(AppError.Unknown(PRODUCT_CREATE_UNCONFIRMED))
                }
            }
        }
    }

    override suspend fun updateProductDetails(
        productId: Long,
        expectedName: String?,
        expectedDescription: String?,
        expectedStatus: String?,
        name: String?,
        description: String?,
        status: String?,
    ): Outcome<WriteCheck> {
        val newName = name?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null && newName == null) return Outcome.Err(AppError.Unknown(PRODUCT_NAME_REQUIRED))
        if (status != null && !ProductStatus.isAllowed(status)) {
            return Outcome.Err(AppError.Unknown(PRODUCT_STATUS_INVALID))
        }
        if (newName == null && description == null && status == null) {
            return Outcome.Err(AppError.Unknown(PRODUCT_NO_FIELDS))
        }

        val path = productPath(productId, null)
        val current = when (val before = execute("GET", path) { text -> json.parseToJsonElement(text).jsonObject }) {
            is Outcome.Err -> return Outcome.Err(before.error)
            is Outcome.Ok -> before.value
        }
        val checks = listOf(
            Triple("name", expectedName, current["name"]?.jsonPrimitive?.contentOrNull),
            Triple("description", expectedDescription, productDescription(current)),
            Triple("status", expectedStatus, current["status"]?.jsonPrimitive?.contentOrNull),
        )
        val mismatch = checks.firstOrNull { (_, expected, actual) ->
            expected != null && !matches(actual, expected)
        }
        if (mismatch != null) {
            val (field, expected, actual) = mismatch
            logger?.i(TAG, "Precondition mismatch on $field at $path; skipping PUT")
            return Outcome.Ok(WriteCheck(confirmed = false, previousValue = expected, currentValue = actual))
        }

        val payload = detailsPayload(name = newName, description = description, status = status).toString()
        logger?.d(TAG, "PUT $path details")
        when (val put = execute("PUT", path, payload) { text -> text }) {
            is Outcome.Err -> return Outcome.Err(put.error)
            is Outcome.Ok -> Unit
        }

        val after = when (val readBack = execute("GET", path) { text -> json.parseToJsonElement(text).jsonObject }) {
            is Outcome.Err -> return Outcome.Err(readBack.error)
            is Outcome.Ok -> readBack.value
        }
        val confirmed = (newName == null || matches(after["name"]?.jsonPrimitive?.contentOrNull, newName)) &&
            (description == null || matches(productDescription(after), description)) &&
            (status == null || matches(after["status"]?.jsonPrimitive?.contentOrNull, status))
        val previous = listOfNotNull(
            expectedName?.let { "name=$it" },
            expectedDescription?.let { "description=$it" },
            expectedStatus?.let { "status=$it" },
        ).joinToString("; ")
        val currentValue = listOfNotNull(
            after["name"]?.jsonPrimitive?.contentOrNull?.let { "name=$it" },
            after["description"]?.jsonPrimitive?.contentOrNull?.let { "description=$it" },
            after["status"]?.jsonPrimitive?.contentOrNull?.let { "status=$it" },
        ).joinToString("; ")
        logger?.i(TAG, "Read-back details at $path: confirmed=$confirmed")
        return Outcome.Ok(WriteCheck(confirmed = confirmed, previousValue = previous, currentValue = currentValue))
    }

    /**
     * Guarded single-field write. Returns Ok with confirmed=false without writing when the
     * current value differs from [expected]. HTTP failures are returned as Err and never retried.
     */
    private suspend fun guardedWrite(
        path: String,
        field: String,
        expected: String?,
        desired: String,
        newValue: JsonElement,
        read: (JsonObject) -> String?,
    ): Outcome<WriteCheck> {
        val current = when (val before = fetch(path, read)) {
            is Outcome.Err -> return Outcome.Err(before.error)
            is Outcome.Ok -> before.value
        }
        if (!matches(current, expected)) {
            logger?.i(TAG, "Precondition mismatch on $field at $path; skipping PUT")
            return Outcome.Ok(WriteCheck(confirmed = false, previousValue = expected, currentValue = current))
        }

        val payload = buildJsonObject { put(field, newValue) }.toString()
        logger?.d(TAG, "PUT $path field=$field")
        when (val put = execute("PUT", path, payload) { text -> text }) {
            is Outcome.Err -> return Outcome.Err(put.error)
            is Outcome.Ok -> Unit
        }

        val readBack = when (val after = fetch(path, read)) {
            is Outcome.Err -> return Outcome.Err(after.error)
            is Outcome.Ok -> after.value
        }
        val confirmed = matches(readBack, desired)
        logger?.i(TAG, "Read-back $field at $path: confirmed=$confirmed")
        return Outcome.Ok(WriteCheck(confirmed = confirmed, previousValue = current, currentValue = readBack))
    }

    private suspend fun fetch(path: String, read: (JsonObject) -> String?): Outcome<String?> =
        when (val response = execute("GET", path) { text -> json.parseToJsonElement(text).jsonObject }) {
            is Outcome.Err -> Outcome.Err(response.error)
            is Outcome.Ok -> Outcome.Ok(read(response.value))
        }

    /**
     * Executes one HTTP call and maps transport and status failures the same way as WooRestClient.
     * Only the method and the encoded path are logged; the Authorization header never is.
     */
    private suspend fun <T> execute(
        method: String,
        path: String,
        body: String? = null,
        parse: (String) -> T,
    ): Outcome<T> = withContext(Dispatchers.IO) {
        val base = credentials.normalizedBase()
            ?: return@withContext Outcome.Err(AppError.InvalidUrl())
        val url = base.newBuilder()
            .encodedPath(base.encodedPath.trimEnd('/') + path)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(credentials.consumerKey, credentials.consumerSecret))
            .header("Accept", "application/json")
            .header("User-Agent", "ShopManager-Android/0.1")
            .method(method, body?.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        logger?.d(TAG, "$method ${url.encodedPath}")
        try {
            client.newCall(request).execute().use { response ->
                logger?.d(TAG, "$method ${url.encodedPath} -> ${response.code}")
                val text = response.body?.string().orEmpty()
                when (response.code) {
                    200, 201, 204 -> try {
                        Outcome.Ok(parse(text))
                    } catch (e: Exception) {
                        Outcome.Err(AppError.Parse())
                    }
                    401 -> Outcome.Err(AppError.Unauthorized())
                    403 -> Outcome.Err(AppError.Forbidden())
                    404 -> Outcome.Err(AppError.NotFound("موردی در فروشگاه پیدا نشد. شناسه یا مسیر REST را بررسی کن."))
                    429 -> Outcome.Err(AppError.RateLimited())
                    in 500..599 -> Outcome.Err(AppError.Server(response.code))
                    else -> Outcome.Err(AppError.Server(response.code, "پاسخ نامنتظره از فروشگاه (${response.code})."))
                }
            }
        } catch (e: SocketTimeoutException) {
            logger?.w(TAG, "Timeout on ${url.host}")
            Outcome.Err(AppError.Timeout())
        } catch (e: UnknownHostException) {
            logger?.w(TAG, "Unknown host ${url.host}")
            Outcome.Err(AppError.Network("آدرس فروشگاه پیدا نشد."))
        } catch (e: IOException) {
            logger?.e(TAG, "I/O error on ${url.host}", e)
            Outcome.Err(AppError.Network())
        }
    }

    private fun productPath(productId: Long, variationId: Long?): String =
        if (variationId == null) {
            "/wp-json/wc/v3/products/$productId"
        } else {
            "/wp-json/wc/v3/products/$productId/variations/$variationId"
        }

    private fun matches(actual: String?, expected: String?): Boolean = actual?.trim() == expected?.trim()

    /** Product description as the model reads it: full text first, then the short description. */
    private fun productDescription(root: JsonObject): String? =
        root["description"]?.jsonPrimitive?.contentOrNull
            ?: root["short_description"]?.jsonPrimitive?.contentOrNull

    companion object {
        private const val TAG = "WooWrite"
        private const val PRODUCTS_PATH = "/wp-json/wc/v3/products"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        /** WooCommerce decimal price: up to two fraction digits, no separators. */
        val PRICE_PATTERN = Regex("""^\d{1,15}(\.\d{1,2})?$""")

        const val PRODUCT_NAME_REQUIRED = "نام محصول لازم است و نباید خالی باشد."
        const val PRODUCT_PRICE_INVALID = "قیمت محصول معتبر نیست؛ یک عدد وارد کن (مثلاً ۱۲۵۰۰۰)."
        const val PRODUCT_STOCK_INVALID = "موجودی محصول نمی‌تواند منفی باشد."
        const val PRODUCT_STATUS_INVALID = "وضعیت محصول باید draft یا publish باشد."
        const val PRODUCT_NO_FIELDS = "هیچ فیلدی برای تغییر داده نشده است."
        const val PRODUCT_CREATE_UNCONFIRMED =
            "محصول ساخته شد اما مقدار خوانده‌شده از فروشگاه با درخواست یکی نیست؛ نتیجه تأیید نشد."
    }
}

/** Allowed WooCommerce product statuses for create/update. */
object ProductStatus {
    const val DRAFT = "draft"
    const val PUBLISH = "publish"

    val allowed: Set<String> = linkedSetOf(DRAFT, PUBLISH)

    fun isAllowed(status: String): Boolean = status.trim().lowercase() in allowed

    /** Persian label for a status; unknown statuses are shown as-is. */
    fun labelFa(status: String): String = when (status.trim().lowercase()) {
        DRAFT -> "پیش‌نویس"
        PUBLISH -> "منتشرشده"
        "pending" -> "در انتظار بررسی"
        "private" -> "خصوصی"
        else -> status.trim()
    }
}

/**
 * Payload for POST /products. Only the fields the caller actually set are sent, so the store
 * applies its own defaults for everything else. Pure, so the mapping is unit-testable.
 */
internal fun createProductPayload(
    name: String,
    description: String,
    price: String,
    regularPrice: String,
    stockQuantity: Int?,
    manageStock: Boolean,
    status: String,
): JsonObject = buildJsonObject {
    put("name", name)
    put("type", "simple")
    put("status", status)
    if (description.isNotBlank()) put("description", description)
    put("regular_price", regularPrice)
    put("price", price)
    put("manage_stock", manageStock)
    if (manageStock && stockQuantity != null) put("stock_quantity", stockQuantity)
}

/** Payload for PUT /products/{id} with only the details that are non-null. */
internal fun detailsPayload(
    name: String? = null,
    description: String? = null,
    status: String? = null,
): JsonObject = buildJsonObject {
    if (name != null) put("name", name)
    if (description != null) put("description", description)
    if (status != null) put("status", status)
}

/**
 * Maps a WooCommerce product payload to the app model for the create read-back.
 * Named differently from the private mapping in WooRestClient.kt to avoid a duplicate extension.
 */
internal fun JsonObject.toProductModel(): Product {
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
    )
}
