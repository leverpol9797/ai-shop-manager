package ir.shopmanager.agent

import ir.shopmanager.AppContainer
import ir.shopmanager.data.woo.WooStore
import ir.shopmanager.core.common.Outcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Risk level decides whether the agent may run a tool without the user seeing it first. */
enum class RiskLevel { Low, Medium, High, Critical }

data class ToolResult(val content: String, val isError: Boolean = false)

/**
 * A tool is the only way the agent can touch the world. Every tool declares its risk,
 * and the executor checks permissions independently of what the model asks for.
 */
interface AgentTool {
    val name: String
    val description: String
    val risk: RiskLevel
    val parameters: JsonObject
    suspend fun execute(args: JsonObject): ToolResult
}

class ShopTools(private val store: WooStore, private val currency: String) {
    fun all(): List<AgentTool> = listOf(SearchProductsTool(store), StockBySkuTool(store), RecentOrdersTool(store), LedgerTool())

    private class SearchProductsTool(private val store: WooStore) : AgentTool {
        override val name = "products.search"
        override val description = "جستجوی محصولات فروشگاه با نام یا SKU. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") { put("type", "string"); put("description", "عبارت جستجو") }
            }
            putJsonArray("required") { add(JsonPrimitive("query")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val q = args["query"]?.jsonPrimitive?.content ?: return ToolResult("پارامتر query لازم است.", true)
            return when (val r = store.searchProducts(q, limit = 10)) {
                is Outcome.Ok -> ToolResult(
                    r.value.joinToString("\n") { p ->
                        "- ${p.name} | SKU: ${p.sku.ifBlank { "—" }} | قیمت: ${p.price} | ${p.stockLabelFa}"
                    }.ifBlank { "محصولی پیدا نشد." },
                )
                is Outcome.Err -> ToolResult(r.error.messageFa, true)
            }
        }
    }

    private class StockBySkuTool(private val store: WooStore) : AgentTool {
        override val name = "inventory.get_by_sku"
        override val description = "استعلام موجودی و قیمت یک محصول با SKU. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("sku") { put("type", "string"); put("description", "SKU دقیق محصول") }
            }
            putJsonArray("required") { add(JsonPrimitive("sku")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val sku = args["sku"]?.jsonPrimitive?.content ?: return ToolResult("پارامتر sku لازم است.", true)
            return when (val r = store.productBySku(sku)) {
                is Outcome.Ok -> r.value?.let {
                    ToolResult("${it.name} | SKU: ${it.sku} | ${it.stockLabelFa} | قیمت: ${it.price}")
                } ?: ToolResult("محصولی با SKU $sku پیدا نشد.")
                is Outcome.Err -> ToolResult(r.error.messageFa, true)
            }
        }
    }

    private class RecentOrdersTool(private val store: WooStore) : AgentTool {
        override val name = "orders.recent"
        override val description = "فهرست پنج سفارش اخیر با وضعیت و مبلغ (بدون اطلاعات شخصی مشتری). فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }

        override suspend fun execute(args: JsonObject): ToolResult = when (val r = store.recentOrders(5)) {
            is Outcome.Ok -> ToolResult(
                r.value.joinToString("\n") {
                    "- #${it.number} | ${it.status} | ${it.total} ${it.currency} | ${it.dateCreated.take(10)} | ${it.itemsCount} قلم"
                }.ifBlank { "سفارشی نیست." },
            )
            is Outcome.Err -> ToolResult(r.error.messageFa, true)
        }
    }

    private class LedgerTool : AgentTool {
        override val name = "audit.recent"
        override val description = "آخرین رویدادهای ثبت‌شده در گزارش داخلی اپ. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }
        override suspend fun execute(args: JsonObject): ToolResult =
            ToolResult("برای مشاهده گزارش کامل، بخش تنظیمات → گزارش رویدادها را باز کن.")
    }
}

/** A deliberately harmless high-risk tool to exercise the approval path without touching the store. */
class DemoHighRiskTool : AgentTool {
    override val name = "demo.high_risk_action"
    override val description = "یک عملیات آزمایشی با ریسک بالا که هیچ تغییری در فروشگاه ایجاد نمی‌کند؛ فقط برای آزمون مسیر تأیید."
    override val risk = RiskLevel.High
    override val parameters = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("note") { put("type", "string"); put("description", "توضیح آزمایشی") }
        }
    }

    override suspend fun execute(args: JsonObject): ToolResult =
        ToolResult("عملیات آزمایشی با تأیید شما اجرا شد. هیچ تغییری در فروشگاه انجام نشد.")
}

fun List<AgentTool>.toSpecs(): List<ToolSpec> = map { ToolSpec(it.name, it.description, it.parameters) }

fun buildShopTools(container: AppContainer, storeUrl: String, currency: String): List<AgentTool> {
    val store = container.wooStore(storeUrl) ?: return listOf(DemoHighRiskTool())
    return ShopTools(store, currency).all() + DemoHighRiskTool()
}
