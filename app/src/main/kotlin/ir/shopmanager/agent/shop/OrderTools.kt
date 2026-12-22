package ir.shopmanager.agent.shop

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.data.woo.WooStore
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Removes customer-identifying text before it can leave the device through an agent turn.
 *
 * Deliberately conservative: only Iranian mobile numbers and e-mail addresses are masked.
 * Postal codes, national IDs, amounts and ordinary digit sequences are left untouched so
 * useful order data survives. Persian/Arabic-Indic digits are understood for phone numbers.
 */
object PiiMasker {
    const val MASKED_MOBILE = "۰۹•••••••"
    const val MASKED_EMAIL = "[ایمیل پنهان]"

    private const val DIGITS = "0-9۰-۹٠-٩"

    private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val digitRunRegex = Regex("""(?<!\+)(?<![$DIGITS])\+?[$DIGITS]{10,14}(?![$DIGITS])""")

    fun mask(text: String): String {
        if (text.isEmpty()) return text
        var out = emailRegex.replace(text) { MASKED_EMAIL }
        out = digitRunRegex.replace(out) { match ->
            if (isIranianMobile(match.value)) MASKED_MOBILE else match.value
        }
        return out
    }

    /** Order headers carry no customer fields by design; line names may still embed contact data. */
    fun maskOrderDetail(order: OrderDetail): OrderDetail =
        order.copy(lines = order.lines.map { it.copy(name = mask(it.name)) })

    private fun isIranianMobile(raw: String): Boolean {
        val digits = normalizeDigits(raw).removePrefix("+")
        return when (digits.length) {
            11 -> digits.startsWith("09")
            12 -> digits.startsWith("989")
            14 -> digits.startsWith("00989")
            else -> false
        }
    }

    private fun normalizeDigits(text: String): String = text.map { c ->
        when (c) {
            in '۰'..'۹' -> '0' + (c - '۰')
            in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        }
    }.joinToString("")
}

/** Persian label for a WooCommerce order status; unknown statuses are shown as-is. */
fun orderStatusLabelFa(status: String): String = when (status.trim().lowercase().removePrefix("wc-")) {
    "pending" -> "در انتظار پرداخت"
    "processing" -> "در حال انجام"
    "on-hold" -> "در انتظار بررسی"
    "completed" -> "تکمیل‌شده"
    "cancelled" -> "لغو شده"
    "refunded" -> "بازپرداخت‌شده"
    "failed" -> "ناموفق"
    "trash" -> "حذف‌شده"
    "" -> "نامشخص"
    else -> status.trim()
}

/**
 * Read-only order tools for the shop agent. They can only reach orders through [WooStore],
 * never return customer name/phone/email/address, and run every text field through [PiiMasker].
 */
class OrderTools(
    private val store: WooStore,
    private val currency: String,
) {
    fun all(): List<AgentTool> = listOf(OrderLookupTool(), OrderStatusCountsTool())

    /** One order by id: number, status, Jalali date, lines and grand total. */
    private inner class OrderLookupTool : AgentTool {
        override val name = "orders.get"
        override val description =
            "خواندن خلاصه یک سفارش با شناسه: شماره، وضعیت، تاریخ شمسی، اقلام با تعداد و جمع هر قلم، و جمع کل. " +
                "اطلاعات شخصی مشتری هرگز برگردانده نمی‌شود. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("orderId") {
                    put("type", "number")
                    put("description", "شناسه عددی سفارش")
                }
            }
            putJsonArray("required") { add(JsonPrimitive("orderId")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val orderId = args.positiveLong("orderId")
                ?: return ToolResult("پارامتر orderId لازم است و باید یک شناسه عددی مثبت باشد.", true)
            return when (val result = store.orderDetail(orderId)) {
                is Outcome.Ok -> ToolResult(PiiMasker.mask(formatOrderDetail(result.value)))
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
        }
    }

    /** Counts the statuses of the last 50 orders as a small Persian table. */
    private inner class OrderStatusCountsTool : AgentTool {
        override val name = "orders.status_counts"
        override val description = "شمارش سفارش‌های اخیر بر اساس وضعیت (حداکثر ۵۰ سفارش). فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        }

        override suspend fun execute(args: JsonObject): ToolResult =
            when (val result = store.recentOrders(limit = 50)) {
                is Outcome.Ok -> ToolResult(PiiMasker.mask(formatStatusCounts(result.value)))
                is Outcome.Err -> ToolResult(result.error.messageFa, true)
            }
    }

    private fun formatOrderDetail(order: OrderDetail): String {
        val safe = PiiMasker.maskOrderDetail(order)
        val money = safe.currency.ifBlank { currency }
        val items = safe.lines.joinToString("\n") { line ->
            "- ${line.name} × ${line.quantity.toPersianDigits()} | ${formatMoney(line.total, money)}"
        }.ifBlank { "- بدون قلم" }
        return buildString {
            append("سفارش #").append(safe.number)
            append(" | وضعیت: ").append(orderStatusLabelFa(safe.status))
            append(" | تاریخ: ").append(jalaliDateFa(safe.dateCreated))
            append('\n')
            append("اقلام:\n")
            append(items)
            append('\n')
            append("جمع کل: ").append(formatMoney(safe.total, money))
        }
    }

    private fun formatStatusCounts(orders: List<OrderSummary>): String {
        if (orders.isEmpty()) return "سفارشی برای شمارش نیست."
        val counts = linkedMapOf<String, Int>()
        for (order in orders) {
            val key = order.status.trim().lowercase().removePrefix("wc-").ifBlank { "unknown" }
            counts[key] = (counts[key] ?: 0) + 1
        }
        val rows = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .joinToString("\n") { (status, count) -> "- ${orderStatusLabelFa(status)}: ${count.toPersianDigits()}" }
        return "شمارش ${orders.size.toPersianDigits()} سفارش اخیر بر اساس وضعیت:\n$rows"
    }

    /** Gregorian ISO date (first 10 chars) to a Jalali date with Persian digits; raw text on failure. */
    private fun jalaliDateFa(isoDate: String): String {
        val parts = isoDate.take(10).split("-")
        if (parts.size != 3) return isoDate.ifBlank { "نامشخص" }
        val year = parts[0].toIntOrNull() ?: return isoDate
        val month = parts[1].toIntOrNull() ?: return isoDate
        val day = parts[2].toIntOrNull() ?: return isoDate
        val jalali = JalaliDate.fromGregorian(year, month, day)
        val text = "${jalali.year}/${jalali.month.toString().padStart(2, '0')}/${jalali.day.toString().padStart(2, '0')}"
        return text.map { c -> if (c in '0'..'9') '۰' + (c - '0') else c }.joinToString("")
    }

    /** Positive integer argument or null when absent, JSON null, non-numeric or not positive. */
    private fun JsonObject.positiveLong(name: String): Long? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        val value = (element as? JsonPrimitive)?.longOrNull ?: return null
        return value.takeIf { it > 0 }
    }
}
