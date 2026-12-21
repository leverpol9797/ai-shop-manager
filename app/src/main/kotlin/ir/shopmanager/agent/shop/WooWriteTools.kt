package ir.shopmanager.agent.shop

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.woo.WooStoreWriter
import ir.shopmanager.data.woo.WriteCheck
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
 * success when the store itself confirmed the new value.
 */
class WooWriteTools(
    private val writer: WooStoreWriter,
    private val currency: String,
) {
    fun all(): List<AgentTool> = listOf(UpdatePriceTool(), SetStockTool(), SetOrderStatusTool())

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
                is Outcome.Ok -> checkResult(result.value, newQuantity.toString())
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
