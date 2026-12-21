package ir.shopmanager.data.woo

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    companion object {
        private const val TAG = "WooWrite"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}
