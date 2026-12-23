package ir.shopmanager.agent.shop

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Product
import ir.shopmanager.data.local.InventoryEntryType
import ir.shopmanager.data.local.InventoryLedger
import ir.shopmanager.data.local.InventorySource
import ir.shopmanager.data.local.LedgerOutcome
import ir.shopmanager.data.woo.ProductStatus
import ir.shopmanager.data.woo.WooStoreWriter
import ir.shopmanager.data.woo.WriteCheck
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Guarded write tools for the shop agent: product price, stock quantity and order status.
 *
 * The tools never write by themselves. They delegate to [WooStoreWriter], which checks the
 * expected value before writing and reads the value back afterwards, so a tool only reports
 * success when the store itself confirmed the new value. A confirmed stock write is also
 * recorded in the [InventoryLedger] (after the store confirmed it, never on failure) with a
 * deterministic idempotency key, so a retried call cannot be counted twice.
 */
class WooWriteTools(
    private val writer: WooStoreWriter,
    private val currency: String,
    private val ledger: InventoryLedger? = null,
) {
    fun all(): List<AgentTool> = listOf(
        UpdatePriceTool(),
        SetStockTool(),
        SetOrderStatusTool(),
        CreateProductTool(),
        UpdateProductDetailsTool(),
    )

    /** Changes one price after checking the expected value; High risk, so the executor asks first. */
    private inner class UpdatePriceTool : AgentTool {
        override val name = "products.update_price"
        override val risk = RiskLevel.High
        override val description =
            "تغییر قیمت یک محصول یا variation. قیمت فقط وقتی تغییر می‌کند که قیمت فعلی فروشگاه دقیقاً برابر expectedPrice باشد؛ " +
                "پس از نوشتن، مقدار جدید از فروشگاه خوانده و تأیید می‌شود. واحد قیمت: $currency."
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("productId") {
                    put("type", "number")
                    put("description", "شناسه محصول")
                }
                putJsonObject("variationId") {
                    put("type", "number")
                    put("description", "شناسه variation برای محصول متغیر (اختیاری)")
                }
                putJsonObject("expectedPrice") {
                    put("type", "string")
                    put("description", "قیمت فعلی مورد انتظار؛ فقط اگر برابر مقدار فروشگاه باشد تغییر انجام می‌شود")
                }
                putJsonObject("newPrice") {
                    put("type", "string")
                    put("description", "قیمت جدید")
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("productId"))
                add(JsonPrimitive("expectedPrice"))
                add(JsonPrimitive("newPrice"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val productId = args.longOrNull("productId") ?: return numberError("productId")
            if (args.invalidLong("variationId")) return numberError("variationId")
            val variationId = args.longOrNull("variationId")
            val expectedPrice = args.textOrNull("expectedPrice") ?: return textError("expectedPrice")
            val newPrice = args.textOrNull("newPrice") ?: return textError("newPrice")

            return when (val result = writer.updateProductPrice(productId, variationId, expectedPrice, newPrice)) {
                is Outcome.Ok -> checkResult(result.value, newPrice)
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /** Sets an absolute stock quantity; the expected quantity is an optional extra guard. */
    private inner class SetStockTool : AgentTool {
        override val name = "inventory.set_stock"
        override val risk = RiskLevel.High
        override val description =
            "تعیین موجودی مطلق یک محصول یا variation. اگر expectedQuantity داده شود، فقط وقتی می‌نویسد که موجودی فعلی " +
                "برابر آن باشد؛ پس از نوشتن، مقدار جدید از فروشگاه خوانده و تأیید می‌شود."
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("productId") {
                    put("type", "number")
                    put("description", "شناسه محصول")
                }
                putJsonObject("variationId") {
                    put("type", "number")
                    put("description", "شناسه variation برای محصول متغیر (اختیاری)")
                }
                putJsonObject("expectedQuantity") {
                    put("type", "number")
                    put("description", "موجودی فعلی مورد انتظار (اختیاری)؛ فقط اگر برابر مقدار فروشگاه باشد تغییر انجام می‌شود")
                }
                putJsonObject("newQuantity") {
                    put("type", "number")
                    put("description", "موجودی جدید")
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("productId"))
                add(JsonPrimitive("newQuantity"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val productId = args.longOrNull("productId") ?: return numberError("productId")
            if (args.invalidLong("variationId")) return numberError("variationId")
            if (args.invalidInt("expectedQuantity")) return numberError("expectedQuantity")
            val variationId = args.longOrNull("variationId")
            val expectedQuantity = args.intOrNull("expectedQuantity")
            val newQuantity = args.intOrNull("newQuantity") ?: return numberError("newQuantity")

            return when (val result = writer.updateStockQuantity(productId, variationId, expectedQuantity, newQuantity)) {
                is Outcome.Ok -> {
                    val answer = checkResult(result.value, newQuantity.toString())
                    // Only a store-confirmed write reaches the ledger; a mismatch wrote nothing.
                    if (result.value.confirmed) {
                        recordStockWrite(productId, variationId, result.value, newQuantity, answer)
                    } else {
                        answer
                    }
                }
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /** Changes an order status only from the expected current status. */
    private inner class SetOrderStatusTool : AgentTool {
        override val name = "orders.set_status"
        override val risk = RiskLevel.High
        override val description =
            "تغییر وضعیت یک سفارش. وضعیت فقط وقتی تغییر می‌کند که وضعیت فعلی سفارش برابر expectedStatus باشد؛ " +
                "پس از نوشتن، وضعیت جدید از فروشگاه خوانده و تأیید می‌شود."
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("orderId") {
                    put("type", "number")
                    put("description", "شناسه سفارش")
                }
                putJsonObject("expectedStatus") {
                    put("type", "string")
                    put("description", "وضعیت فعلی مورد انتظار؛ فقط اگر برابر مقدار فروشگاه باشد تغییر انجام می‌شود")
                }
                putJsonObject("newStatus") {
                    put("type", "string")
                    put("description", "وضعیت جدید، مثل pending یا processing")
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("orderId"))
                add(JsonPrimitive("expectedStatus"))
                add(JsonPrimitive("newStatus"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val orderId = args.longOrNull("orderId") ?: return numberError("orderId")
            val expectedStatus = args.textOrNull("expectedStatus") ?: return textError("expectedStatus")
            val newStatus = args.textOrNull("newStatus") ?: return textError("newStatus")

            return when (val result = writer.updateOrderStatus(orderId, expectedStatus, newStatus)) {
                is Outcome.Ok -> checkResult(result.value, newStatus)
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /** Creates a product; High risk, so the executor asks before the tool runs. */
    private inner class CreateProductTool : AgentTool {
        override val name = "products.create"
        override val risk = RiskLevel.High
        override val description =
            "ساختن محصول جدید در فروشگاه. نام و قیمت لازم است؛ توضیح، موجودی و وضعیت (draft یا publish) اختیاری است. " +
                "پس از ساخت، محصول از فروشگاه خوانده و تأیید می‌شود. واحد قیمت: $currency."
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("name") {
                    put("type", "string")
                    put("description", "نام محصول (الزامی، غیرخالی)")
                }
                putJsonObject("description") {
                    put("type", "string")
                    put("description", "توضیح محصول (اختیاری)")
                }
                putJsonObject("price") {
                    put("type", "string")
                    put("description", "قیمت محصول به عدد، بدون جداکننده (مثلاً 125000)")
                }
                putJsonObject("regularPrice") {
                    put("type", "string")
                    put("description", "قیمت اصلی پیش از تخفیف (اختیاری؛ پیش‌فرض برابر price)")
                }
                putJsonObject("stockQuantity") {
                    put("type", "number")
                    put("description", "موجودی اولیه (اختیاری؛ فقط با manageStock)")
                }
                putJsonObject("manageStock") {
                    put("type", "boolean")
                    put("description", "مدیریت موجودی برای این محصول (پیش‌فرض false)")
                }
                putJsonObject("status") {
                    put("type", "string")
                    put("enum", JsonArray(ProductStatus.allowed.sorted().map { JsonPrimitive(it) }))
                    put("description", "وضعیت محصول: draft یا publish (پیش‌فرض draft)")
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("name"))
                add(JsonPrimitive("price"))
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val name = args.textOrNull("name") ?: return textError("name")
            val price = args.textOrNull("price") ?: return textError("price")
            if (!WooWriteValidation.isValidPrice(price)) return ToolResult(WooWriteValidation.PRICE_ERROR, true)
            val regularPrice = args.textOrNull("regularPrice")
            if (regularPrice != null && !WooWriteValidation.isValidPrice(regularPrice)) {
                return ToolResult(WooWriteValidation.PRICE_ERROR, true)
            }
            if (args.invalidInt("stockQuantity")) return numberError("stockQuantity")
            val stockQuantity = args.intOrNull("stockQuantity")
            if (stockQuantity != null && stockQuantity < 0) return ToolResult(WooWriteValidation.STOCK_ERROR, true)
            val manageStock = args.booleanOrNull("manageStock") ?: false
            val status = args.textOrNull("status") ?: ProductStatus.DRAFT
            if (!ProductStatus.isAllowed(status)) return ToolResult(WooWriteValidation.STATUS_ERROR, true)
            val description = args.optionalText("description").orEmpty()

            return when (
                val result = writer.createProduct(
                    name = name,
                    description = description,
                    price = price,
                    regularPrice = regularPrice,
                    stockQuantity = stockQuantity,
                    manageStock = manageStock,
                    status = status,
                )
            ) {
                is Outcome.Ok -> ToolResult(formatCreated(result.value))
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }

        private fun formatCreated(product: Product): String = buildString {
            append("محصول ساخته شد و تأیید شد: #").append(product.id)
            append(" | ").append(product.name)
            append(" | وضعیت: ").append(ProductStatus.labelFa(product.status))
            append(" | قیمت: ").append(product.price)
            append(" | ").append(product.stockLabelFa)
        }
    }

    /**
     * Updates name, description or status of one product. Every changed field is guarded by the
     * value the model saw (expected*); a mismatch writes nothing.
     */
    private inner class UpdateProductDetailsTool : AgentTool {
        override val name = "products.update_details"
        override val risk = RiskLevel.High
        override val description =
            "تغییر نام، توضیح یا وضعیت (draft/publish) یک محصول. هر فیلد فقط وقتی نوشته می‌شود که مقدار فعلی فروشگاه " +
                "برابر expected همان فیلد باشد؛ پس از نوشتن، مقدار جدید از فروشگاه خوانده و تأیید می‌شود."
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("productId") {
                    put("type", "number")
                    put("description", "شناسه محصول")
                }
                putJsonObject("expectedName") {
                    put("type", "string")
                    put("description", "نام فعلی مورد انتظار (الزامی وقتی name تغییر می‌کند)")
                }
                putJsonObject("expectedDescription") {
                    put("type", "string")
                    put("description", "توضیح فعلی مورد انتظار (الزامی وقتی description تغییر می‌کند)")
                }
                putJsonObject("expectedStatus") {
                    put("type", "string")
                    put("description", "وضعیت فعلی مورد انتظار (الزامی وقتی status تغییر می‌کند)")
                }
                putJsonObject("name") {
                    put("type", "string")
                    put("description", "نام جدید (اختیاری)")
                }
                putJsonObject("description") {
                    put("type", "string")
                    put("description", "توضیح جدید (اختیاری)")
                }
                putJsonObject("status") {
                    put("type", "string")
                    put("enum", JsonArray(ProductStatus.allowed.sorted().map { JsonPrimitive(it) }))
                    put("description", "وضعیت جدید: draft یا publish (اختیاری)")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("productId")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val productId = args.longOrNull("productId") ?: return numberError("productId")
            val name = args.textOrNull("name")
            val description = args.optionalText("description")
            val status = args.textOrNull("status")
            if (status != null && !ProductStatus.isAllowed(status)) {
                return ToolResult(WooWriteValidation.STATUS_ERROR, true)
            }
            if (name == null && description == null && status == null) {
                return ToolResult(WooWriteValidation.NO_FIELDS_ERROR, true)
            }
            // A field that changes must carry the value it was based on, so the write is guarded.
            if (name != null && args.textOrNull("expectedName") == null) {
                return ToolResult(WooWriteValidation.expectedRequired("expectedName"), true)
            }
            if (description != null && args.optionalText("expectedDescription") == null) {
                return ToolResult(WooWriteValidation.expectedRequired("expectedDescription"), true)
            }
            if (status != null && args.textOrNull("expectedStatus") == null) {
                return ToolResult(WooWriteValidation.expectedRequired("expectedStatus"), true)
            }

            return when (
                val result = writer.updateProductDetails(
                    productId = productId,
                    expectedName = args.textOrNull("expectedName"),
                    expectedDescription = args.optionalText("expectedDescription"),
                    expectedStatus = args.textOrNull("expectedStatus"),
                    name = name,
                    description = description,
                    status = status,
                )
            ) {
                is Outcome.Ok -> checkResult(result.value, listOfNotNull(name, description, status).joinToString("، "))
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /**
     * Appends the confirmed stock change to the ledger and returns the tool answer.
     *
     * The ledger is best effort: a failed or duplicate record never turns a confirmed store write
     * into an error answer, but the answer says which of the three happened so the user is not
     * misled about the local history.
     */
    private suspend fun recordStockWrite(
        productId: Long,
        variationId: Long?,
        check: WriteCheck,
        requested: Int,
        answer: ToolResult,
    ): ToolResult {
        val ledger = ledger ?: return answer
        val before = check.previousValue?.toIntOrNull()
        val after = check.currentValue?.toIntOrNull() ?: requested
        val outcome = ledger.recordStockWrite(
            productId = productId,
            variationId = variationId,
            sku = "",
            before = before,
            after = after,
            type = InventoryEntryType.ADJUSTMENT,
            source = InventorySource.AGENT,
            actor = ACTOR,
        )
        val note = when (outcome) {
            is LedgerOutcome.Recorded -> "در دفتر موجودی ثبت شد."
            is LedgerOutcome.Duplicate -> "این تغییر قبلاً در دفتر موجودی ثبت شده بود."
            is LedgerOutcome.Failed -> "ثبت در دفتر موجودی انجام نشد: ${outcome.messageFa}"
        }
        return answer.copy(content = answer.content + "\n" + note)
    }

    /**
     * Maps a guarded write to the tool answer. Only a confirmed read-back is success; a
     * mismatch is an error that shows the value the store currently holds.
     */
    private fun checkResult(check: WriteCheck, desired: String): ToolResult =
        if (check.confirmed) {
            ToolResult("انجام شد و تأیید شد. مقدار جدید: ${check.currentValue ?: desired}")
        } else {
            val current = check.currentValue ?: "نامعلوم"
            val expected = check.previousValue ?: desired
            ToolResult("انجام نشد: مقدار فعلی با مقدار مورد انتظار یکی نیست. فعلی: $current، انتظار: $expected", true)
        }

    private fun numberError(name: String) = ToolResult("پارامتر $name لازم است و باید عدد صحیح باشد.", true)

    private fun textError(name: String) = ToolResult("پارامتر $name لازم است و نباید خالی باشد.", true)

    companion object {
        /** Actor recorded on ledger rows produced by agent stock writes. */
        private const val ACTOR = "agent"
    }

    /** Integer argument or null when absent, JSON null or not a number. */
    private fun JsonObject.longOrNull(name: String): Long? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.longOrNull
    }

    private fun JsonObject.intOrNull(name: String): Int? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.intOrNull
    }

    /** Present text argument including an empty string (a description may be cleared). */
    private fun JsonObject.optionalText(name: String): String? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull
    }

    private fun JsonObject.booleanOrNull(name: String): Boolean? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.booleanOrNull
    }

    /** Non-blank text argument, trimmed; numbers are accepted and rendered as their literal text. */
    private fun JsonObject.textOrNull(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /** True when the argument is present but is not a valid integer (JSON null counts as absent). */
    private fun JsonObject.invalidLong(name: String): Boolean {
        val element = this[name] ?: return false
        if (element is JsonNull) return false
        return (element as? JsonPrimitive)?.longOrNull == null
    }

    private fun JsonObject.invalidInt(name: String): Boolean {
        val element = this[name] ?: return false
        if (element is JsonNull) return false
        return (element as? JsonPrimitive)?.intOrNull == null
    }
}

/**
 * Pure argument rules shared by the write tools, kept free of Android types so they are
 * unit-testable and so the agent and the UI apply exactly the same rules.
 */
object WooWriteValidation {
    const val PRICE_ERROR = "قیمت معتبر نیست؛ یک عدد بدون جداکننده وارد کن (مثلاً 125000)."
    const val STOCK_ERROR = "موجودی باید یک عدد صحیح نامنفی باشد."
    const val STATUS_ERROR = "وضعیت مجاز نیست؛ فقط draft یا publish."
    const val NO_FIELDS_ERROR = "هیچ فیلدی برای تغییر داده نشده است؛ name، description یا status را بفرست."

    /** Product statuses the product UI may set, in display order. */
    val productStatuses: List<String> = ProductStatus.allowed.toList()

    /** Order statuses the order UI may set, in display order (WooCommerce core statuses). */
    val orderStatuses: List<String> = listOf(
        "pending",
        "processing",
        "on-hold",
        "completed",
        "cancelled",
        "refunded",
    )

    fun expectedRequired(field: String): String = "برای تغییر این مقدار، $field (مقدار فعلی فروشگاه) هم لازم است."

    fun isValidPrice(raw: String): Boolean =
        raw.trim().replace(",", "").replace("،", "").replace("٬", "").matches(Regex("""^\d{1,15}(\.\d{1,2})?$"""))

    fun isAllowedOrderStatus(status: String): Boolean = status.trim().lowercase() in orderStatuses
}
