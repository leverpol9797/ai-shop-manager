package ir.shopmanager.agent.shop

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.Customer
import ir.shopmanager.data.woo.WooStore
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Read-only customer tools for the shop agent. They reach customers only through [WooStore]
 * and print a compact summary (name, e-mail, orders count) instead of the whole payload;
 * the phone is shown masked, and addresses never leave the store client.
 */
class CustomerTools(
    private val store: WooStore,
    private val searchLimit: Int = DEFAULT_SEARCH_LIMIT,
) {
    fun all(): List<AgentTool> = listOf(CustomerSearchTool(), CustomerGetTool())

    /** Finds customers by free text (name, username or e-mail), capped at [searchLimit] rows. */
    private inner class CustomerSearchTool : AgentTool {
        override val name = "customers.search"
        override val description =
            "جستجوی مشتریان فروشگاه با نام، نام کاربری یا ایمیل. خروجی خلاصه است: نام، ایمیل، تعداد سفارش و شماره تلفن ماسک‌شده. " +
                "آدرس مشتری هرگز برگردانده نمی‌شود. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") {
                    put("type", "string")
                    put("description", "عبارت جستجو: بخشی از نام، نام کاربری یا ایمیل مشتری")
                }
                putJsonObject("limit") {
                    put("type", "number")
                    put("description", "حداکثر تعداد نتیجه (پیش‌فرض ${searchLimit.toPersianDigits()})")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("query")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim()
            if (query.isNullOrEmpty()) return ToolResult("پارامتر query لازم است و نباید خالی باشد.", true)
            val limitElement = args["limit"]
            val requestedLimit: Int? = if (limitElement == null || limitElement is JsonNull) {
                null
            } else {
                (limitElement as? JsonPrimitive)?.intOrNull
                    ?: return ToolResult("پارامتر limit باید یک عدد صحیح مثبت باشد.", true)
            }
            if (requestedLimit != null && requestedLimit < 1) {
                return ToolResult("پارامتر limit باید یک عدد صحیح مثبت باشد.", true)
            }
            val take = (requestedLimit ?: searchLimit).coerceAtMost(MAX_SEARCH_LIMIT)
            return when (val result = store.customers(page = 1, search = query)) {
                is Outcome.Ok -> ToolResult(
                    if (result.value.isEmpty()) {
                        "مشتری‌ای با «$query» پیدا نشد."
                    } else {
                        "مشتریان یافت‌شده (${result.value.size.toPersianDigits()}):\n" +
                            result.value.take(take).joinToString("\n") { formatCustomer(it) }
                    },
                )
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /** Reads one customer by numeric id. */
    private inner class CustomerGetTool : AgentTool {
        override val name = "customers.get"
        override val description =
            "خواندن خلاصه یک مشتری با شناسه: نام، ایمیل، تعداد سفارش و تلفن ماسک‌شده. آدرس برنمی‌گردد. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("customerId") {
                    put("type", "number")
                    put("description", "شناسه عددی مشتری")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("customerId")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val id = args["customerId"]?.let { element ->
                if (element is JsonNull) null else (element as? JsonPrimitive)?.longOrNull
            }?.takeIf { it > 0 }
                ?: return ToolResult("پارامتر customerId لازم است و باید یک شناسه عددی مثبت باشد.", true)
            return when (val result = store.customer(id)) {
                is Outcome.Ok -> ToolResult(formatCustomer(result.value))
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /**
     * One compact line per customer: display name, e-mail, orders count when the store has it,
     * and the masked phone. The phone is masked because tool output goes to the model provider.
     */
    private fun formatCustomer(customer: Customer): String = buildString {
        append("- ").append(customer.displayName)
        append(" | ایمیل: ").append(customer.email.ifBlank { "—" })
        customer.ordersCount?.let { append(" | سفارش‌ها: ").append(it.toPersianDigits()) }
        customer.phone?.let { append(" | تلفن: ").append(maskPhone(it)) }
    }

    /**
     * Keeps only the leading digits of a phone number so a contact can be recognized, not copied.
     * Persian/Arabic-Indic digits are normalized first, so a Persian-typed number masks the same.
     */
    private fun maskPhone(phone: String): String {
        val digits = phone.mapNotNull { c ->
            when (c) {
                in '0'..'9' -> c
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> null
            }
        }
        if (digits.size <= 2) return "••"
        return digits.take(2).joinToString("") + "•".repeat(digits.size - 2)
    }

    companion object {
        /** Default number of rows a search prints when the model gives no limit. */
        const val DEFAULT_SEARCH_LIMIT = 10
        const val MAX_SEARCH_LIMIT = 50
    }
}
