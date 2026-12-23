package ir.shopmanager.agent

import ir.shopmanager.AppContainer
import ir.shopmanager.data.woo.WooStore
import ir.shopmanager.agent.net.HttpFetchTool
import ir.shopmanager.agent.net.JsonTool
import ir.shopmanager.agent.shell.ShellPolicy
import ir.shopmanager.agent.shell.ShellTool
import ir.shopmanager.agent.shell.WorkspaceTools
import ir.shopmanager.agent.dev.DevTools
import ir.shopmanager.agent.diagnostics.SystemTools
import ir.shopmanager.agent.dev.DeveloperWorkspace
import ir.shopmanager.agent.profile.AgentProfile
import ir.shopmanager.agent.registry.RegisteredTool
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.agent.shop.CustomerTools
import ir.shopmanager.agent.shop.OrderTools
import ir.shopmanager.agent.self.AppEnvironment
import ir.shopmanager.agent.self.MemoryStore
import ir.shopmanager.agent.self.MemoryTools
import ir.shopmanager.agent.self.ResourceUsageTools
import ir.shopmanager.agent.self.SelfTools
import ir.shopmanager.agent.skill.SkillCatalog
import ir.shopmanager.agent.skill.SkillTools
import ir.shopmanager.agent.shop.WooWriteTools
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.local.AuditEntry
import ir.shopmanager.data.local.InventoryLedger
import ir.shopmanager.data.local.InventoryLedgerEntry
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.local.ledgerDateFa
import ir.shopmanager.data.local.ledgerDeltaFa
import ir.shopmanager.data.local.ledgerSourceFa
import ir.shopmanager.data.local.ledgerTypeFa
import ir.shopmanager.data.woo.WooStoreWriter
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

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
    fun all(): List<AgentTool> = listOf(SearchProductsTool(store), StockBySkuTool(store), RecentOrdersTool(store))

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
}

/**
 * Read-only tools over the local inventory ledger: the history of stock-affecting operations and
 * the reconciliation verdict per product. Nothing here writes to Room or to the store.
 */
class InventoryLedgerTools(private val ledger: InventoryLedger) {
    fun all(): List<AgentTool> = listOf(RecentLedgerTool(), ReconcileTool())

    private inner class RecentLedgerTool : AgentTool {
        override val name = "ledger.recent"
        override val description =
            "آخرین ردیف‌های دفتر موجودی (تاریخ، SKU، تغییر با علامت، منبع، عامل). فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("limit") {
                    put("type", "number")
                    put("description", "تعداد ردیف‌ها (پیش‌فرض ۲۰، حداکثر ۱۰۰)")
                }
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult = try {
            val limit = (args["limit"] as? JsonPrimitive)?.content?.toIntOrNull()?.coerceIn(1, 100) ?: 20
            ToolResult(formatLedgerEntries(ledger.recent(limit).first()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("خواندن دفتر موجودی با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
        }
    }

    private inner class ReconcileTool : AgentTool {
        override val name = "inventory.ledger"
        override val description =
            "مقایسه دفتر موجودی محلی با موجودی گزارش‌شده ووکامرس برای یک محصول و نمایش مغایرت. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("productId") { put("type", "number"); put("description", "شناسه محصول") }
                putJsonObject("wooStock") { put("type", "number"); put("description", "موجودی فعلی که ووکامرس گزارش می‌کند") }
            }
            putJsonArray("required") { add(JsonPrimitive("productId")); add(JsonPrimitive("wooStock")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val productId = (args["productId"] as? JsonPrimitive)?.content?.toLongOrNull()
                ?: return ToolResult("پارامتر productId لازم است و باید عدد صحیح باشد.", true)
            val wooStock = (args["wooStock"] as? JsonPrimitive)?.content?.toIntOrNull()
                ?: return ToolResult("پارامتر wooStock لازم است و باید عدد صحیح باشد.", true)
            return try {
                val check = ledger.reconcile(productId, wooStock)
                ToolResult(check.messageFa.ifBlank { "موجودی دفتر محلی با ووکامرس هم‌خوان است." })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult("مقایسه موجودی با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
            }
        }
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

/**
 * Compact Persian report of audit rows, newest first.
 *
 * An empty table is a normal state (nothing has been executed yet), so it gets an explicit
 * message instead of an empty string. Only metadata the audit table already stores is shown;
 * arguments were summarized when the row was written, so no secret is re-read here.
 */
fun formatAuditEntries(entries: List<AuditEntry>): String {
    if (entries.isEmpty()) return "هنوز رویدادی ثبت نشده است."
    return entries.joinToString("\n") { entry ->
        val date = JalaliDate.fromInstant(Instant.fromEpochMilliseconds(entry.timestamp))
        val tool = entry.toolName ?: entry.action
        "- $date | $tool | ${entry.resultStatus} | ریسک: ${entry.riskLevel} | تأیید: ${entry.approval} | ${entry.argsSummary}"
    }
}

/**
 * Compact Persian report of inventory-ledger rows, newest first.
 *
 * An empty ledger is a normal state, so it gets an explicit message. Only metadata the table
 * stores is shown (no secrets); the delta carries its sign so a sale (negative) and a return
 * (positive) cannot be confused.
 */
fun formatLedgerEntries(entries: List<InventoryLedgerEntry>): String {
    if (entries.isEmpty()) return "هنوز ردیفی در دفتر موجودی ثبت نشده است."
    return entries.joinToString("\n") { entry ->
        val date = ledgerDateFa(entry.createdAt)
        val sku = entry.sku.ifBlank { "بدون SKU" }
        val reason = entry.reason?.takeIf { it.isNotBlank() }?.let { " | دلیل: $it" }.orEmpty()
        "- $date | $sku | ${ledgerDeltaFa(entry.delta)} | ${ledgerTypeFa(entry.type)} | " +
            "منبع: ${ledgerSourceFa(entry.source)} | عامل: ${entry.actor}$reason"
    }
}

/** Tools that do not need the store, so the agent stays useful before the site is configured. */
class GeneralTools(private val auditReader: (suspend () -> List<AuditEntry>)? = null) {
    fun all(): List<AgentTool> = listOf(CurrentTimeTool(), CalculatorTool(), auditReader?.let { AuditTool(it) } ?: AuditPlaceholderTool())

    private class CurrentTimeTool : AgentTool {
        override val name = "general.current_time"
        override val description = "تاریخ و ساعت فعلی سیستم (شمسی و میلادی). فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }
        override suspend fun execute(args: JsonObject): ToolResult {
            val now = Instant.fromEpochMilliseconds(java.lang.System.currentTimeMillis())
            val zone = TimeZone.currentSystemDefault()
            val local = now.toLocalDateTime(zone)
            val jalali = ir.shopmanager.core.common.JalaliDate.fromInstant(now, zone)
            return ToolResult("میلادی: ${local.date} ${local.hour}:${local.minute} | شمسی: $jalali | منطقه: ${zone.id}")
        }
    }

    private class CalculatorTool : AgentTool {
        override val name = "general.calculate"
        override val description = "محاسبهٔ عبارت ریاضی ساده مثل 120000*3 یا (45000+15000)/2."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("expression") { put("type", "string"); put("description", "عبارت ریاضی") }
            }
            putJsonArray("required") { add(JsonPrimitive("expression")) }
        }
        override suspend fun execute(args: JsonObject): ToolResult {
            val expr = args["expression"]?.jsonPrimitive?.content ?: return ToolResult("پارامتر expression لازم است.", true)
            val result = SafeMath.evaluate(expr)
            return if (result == null) ToolResult("عبارت معتبر نیست: $expr", true) else ToolResult("$expr = $result")
        }
    }

    private class AuditTool(private val reader: suspend () -> List<AuditEntry>) : AgentTool {
        override val name = "audit.recent"
        override val description = "آخرین رویدادهای ثبت‌شده در گزارش داخلی اپ. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }

        override suspend fun execute(args: JsonObject): ToolResult = try {
            ToolResult(formatAuditEntries(reader()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("خواندن گزارش رویدادها با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
        }
    }

    private class AuditPlaceholderTool : AgentTool {
        override val name = "audit.recent"
        override val description = "گزارش داخلی اپ (در این محیط قابل خواندن نیست)."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }
        override suspend fun execute(args: JsonObject): ToolResult = ToolResult("گزارش رویدادها در صفحه لاگ اپ قابل مشاهده است.")
    }
}

/**
 * Adapter that exposes a [ToolRegistry] entry as an [AgentTool] to the agent loop.
 *
 * Execution goes back through [ToolRegistry.execute], the registry's documented single entry
 * point, so hooks, the manifest timeout, the output cap and its Persian error translation keep
 * applying to extension tools. Name and schema come from the manifest because the manifest is
 * what the registry enforces.
 */
class RegisteredAgentTool(
    private val registry: ToolRegistry,
    registered: RegisteredTool,
) : AgentTool {
    private val manifest = registered.manifest

    override val name: String = manifest.id
    override val description: String = manifest.description
    override val risk: RiskLevel = manifest.risk
    override val parameters: JsonObject = manifest.inputSchema

    override suspend fun execute(args: JsonObject): ToolResult = registry.execute(manifest.id, args)
}

/** How many audit rows the `audit.recent` tool shows; the audit page shows its own page size. */
private const val AUDIT_TOOL_LIMIT = 20

/**
 * Services the tool set is built from. The composition root implements it, so the agent layer
 * depends on this contract instead of on the app's container.
 */
interface AgentToolServices {
    /** Model list used for logging/limits; null when the app has no logger wired. */
    val logger: AppLogger
    val toolRegistry: ToolRegistry?
    val inventoryLedger: InventoryLedger
    /** Audit rows for the `audit.recent` tool. */
    suspend fun recentAudit(limit: Int): List<AuditEntry>
    fun wooStore(url: String): WooStore?
    fun wooWriter(url: String): WooStoreWriter?
    /** In-app log table, for the `logs.*` diagnostic tools; null keeps those tools off. */
    fun logReader(): ir.shopmanager.agent.diagnostics.AppLogReader?
    /** Device resource snapshot for `system.resource_usage`; null keeps the tool off. */
    fun usageProvider(): (() -> ir.shopmanager.agent.self.ResourceUsage)?
    /** Plugin runtime state for `system.modules`; null keeps the plugin list empty. */
    fun pluginRegistry(): ir.shopmanager.agent.plugin.PluginRegistry?
}

/**
 * Assembles the tool set for one agent run. Store tools need a configured store;
 * terminal/workspace tools stay off unless the user enabled them in settings.
 *
 * [toolRegistry] is the app-wide registry where plugins register their tools; when passed,
 * every registered tool becomes available under its manifest id (subject to [profile]).
 */
fun buildAgentTools(
    services: AgentToolServices,
    storeUrl: String,
    currency: String,
    terminalEnabled: Boolean = false,
    workspaceDir: File,
    extraTools: List<AgentTool> = emptyList(),
    profile: AgentProfile = AgentProfile.Consumer,
    skillCatalog: SkillCatalog? = null,
    memoryDir: File? = null,
    environment: AppEnvironment? = null,
    toolRegistry: ToolRegistry? = services.toolRegistry,
    limits: ShopSettings = ShopSettings(),
): List<AgentTool> {
    val tools = mutableListOf<AgentTool>()
    services.wooStore(storeUrl)?.let { store ->
        tools += ShopTools(store, currency).all()
        tools += OrderTools(store, currency).all()
        tools += CustomerTools(store).all()
        services.wooWriter(storeUrl)?.let { writer -> tools += WooWriteTools(writer, currency, services.inventoryLedger).all() }
    }
    // The audit trail lives in the local Room table, not in the store: read it even when no
    // store is configured, and let the tool report an empty table as such.
    tools += GeneralTools(auditReader = { services.recentAudit(AUDIT_TOOL_LIMIT) }).all()
    // The inventory ledger is local Room history too, so its read-only tools never need the store.
    tools += InventoryLedgerTools(services.inventoryLedger).all()
    tools += JsonTool()
    tools += HttpFetchTool(logger = services.logger, maxBytes = limits.httpFetchMaxBytes)
    // Reading the app's own log needs no store and no terminal: it is the agent's window
    // into why something failed, so it is available to every profile. `logs.clear` is Medium
    // risk and still goes through the approval gate.
    services.logReader()?.let { logs -> tools += ir.shopmanager.agent.diagnostics.LogTools(logs).all() }
    if (profile == AgentProfile.Developer) {
        val workspace = DeveloperWorkspace(
            workspaceDir,
            services.logger,
            maxSearchFiles = limits.devSearchMaxFiles,
            maxSearchBytes = limits.devSearchMaxBytes,
            maxPatchBytes = limits.devPatchMaxBytes,
        )
        tools += DevTools(workspace).all()
        if (terminalEnabled) {
            tools += ShellTool(
                workspaceDir,
                policy = ShellPolicy(
                    timeoutMs = limits.shellTimeoutMs,
                    maxOutputBytes = limits.shellMaxOutputBytes,
                ),
                logger = services.logger,
            )
            tools += WorkspaceTools(
                workspaceDir,
                logger = services.logger,
                maxReadBytes = limits.workspaceMaxReadBytes,
                maxWriteBytes = limits.workspaceMaxWriteBytes,
                maxOverwriteBytes = limits.workspaceMaxOverwriteBytes,
                maxEntries = limits.workspaceMaxEntries,
            ).all()
        }
    }
    skillCatalog?.let { tools += SkillTools(it).all() }
    environment?.let { env ->
        tools += SelfTools { env }.all()
    }
    // Introspection of the live app: registry/plugin counts and the same environment snapshot.
    // Every source is optional, so the tools report what is really wired instead of guessing.
    tools += SystemTools(
        tools = { toolRegistry?.list().orEmpty() },
        plugins = { services.pluginRegistry()?.installed().orEmpty() },
        environment = { environment },
    ).all()
    // Memory and storage figures the app can read without root; the Android snapshot is
    // supplied by the composition root so this package stays platform-free.
    services.usageProvider()?.let { usage -> tools += ResourceUsageTools(usage).all() }
    memoryDir?.let { dir -> tools += MemoryTools(MemoryStore(dir, maxBytes = limits.memoryMaxBytes)).all() }
    // Plugin tools live in the central registry (registered by enabled extensions); expose them
    // to the agent through the same path as caller-supplied tools.
    toolRegistry?.let { registry -> registry.list().forEach { tools += RegisteredAgentTool(registry, it) } }
    tools += extraTools
    // Keeps the approval path exercised in development builds; removed once real writes are tested.
    if (profile == AgentProfile.Developer) tools += DemoHighRiskTool()
    return tools.filter(profile::allows)
}

/** Tiny recursive-descent arithmetic evaluator: no scripting engine, no code execution. */
object SafeMath {
    fun evaluate(input: String): Double? = try {
        val tokens = tokenize(input) ?: return null
        val parser = Parser(tokens)
        val value = parser.expression()
        if (parser.pos != tokens.size) null else value
    } catch (e: Exception) {
        null
    }

    private fun tokenize(input: String): List<String>? {
        val out = mutableListOf<String>()
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c.isWhitespace() -> i++
                c.isDigit() || c == '.' -> {
                    val start = i
                    while (i < input.length && (input[i].isDigit() || input[i] == '.')) i++
                    out.add(input.substring(start, i))
                }
                c in "+-*/()%" -> { out.add(c.toString()); i++ }
                c == '×' -> { out.add("*"); i++ }
                c == '÷' -> { out.add("/"); i++ }
                c == '،' || c == ',' -> i++
                else -> return null
            }
        }
        return out
    }

    private class Parser(val tokens: List<String>) {
        var pos = 0
        fun expression(): Double {
            var value = term()
            while (pos < tokens.size && (tokens[pos] == "+" || tokens[pos] == "-")) {
                val op = tokens[pos++]
                val rhs = term()
                value = if (op == "+") value + rhs else value - rhs
            }
            return value
        }

        fun term(): Double {
            var value = factor()
            while (pos < tokens.size && (tokens[pos] == "*" || tokens[pos] == "/" || tokens[pos] == "%")) {
                val op = tokens[pos++]
                val rhs = factor()
                value = when (op) {
                    "*" -> value * rhs
                    "/" -> if (rhs == 0.0) throw ArithmeticException("divide by zero") else value / rhs
                    else -> value % rhs
                }
            }
            return value
        }

        fun factor(): Double {
            if (pos >= tokens.size) throw IllegalArgumentException("unexpected end")
            val token = tokens[pos++]
            if (token == "-") return -factor()
            if (token == "(") {
                val value = expression()
                if (pos >= tokens.size || tokens[pos] != ")") throw IllegalArgumentException("missing )")
                pos++
                return value
            }
            return token.toDouble()
        }
    }
}
