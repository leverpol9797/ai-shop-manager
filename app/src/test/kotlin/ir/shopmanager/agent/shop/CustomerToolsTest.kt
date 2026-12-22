package ir.shopmanager.agent.shop

import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Customer
import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.SalesReport
import ir.shopmanager.core.model.StoreInfo
import ir.shopmanager.data.woo.WooStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerToolsTest {

    /** Full [WooStore] fake: customer calls are scripted and recorded, the rest is inert. */
    private class FakeStore(
        var customersOutcome: Outcome<List<Customer>> = Outcome.Ok(emptyList()),
        var customerOutcome: Outcome<Customer> = Outcome.Err(AppError.NotFound()),
    ) : WooStore {
        val searches = mutableListOf<Pair<Int, String>>()
        val customerIds = mutableListOf<Long>()

        override suspend fun testConnection(): Outcome<StoreInfo> = Outcome.Err(AppError.Unknown())

        override suspend fun salesReport(): Outcome<SalesReport> = Outcome.Err(AppError.Unknown())

        override suspend fun recentOrders(limit: Int): Outcome<List<OrderSummary>> = Outcome.Ok(emptyList())

        override suspend fun searchProducts(query: String, limit: Int): Outcome<List<Product>> = Outcome.Ok(emptyList())

        override suspend fun lowStockProducts(threshold: Int, limit: Int): Outcome<List<Product>> = Outcome.Ok(emptyList())

        override suspend fun productBySku(sku: String): Outcome<Product?> = Outcome.Ok(null)

        override suspend fun product(id: Long): Outcome<Product> = Outcome.Err(AppError.NotFound())

        override suspend fun orderDetail(id: Long): Outcome<OrderDetail> = Outcome.Err(AppError.NotFound())

        override suspend fun customers(page: Int, search: String): Outcome<List<Customer>> {
            searches += page to search
            return customersOutcome
        }

        override suspend fun customer(id: Long): Outcome<Customer> {
            customerIds += id
            return customerOutcome
        }
    }

    private fun tools(store: FakeStore) = CustomerTools(store).all().associateBy { it.name }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun customer(
        id: Long = 7,
        first: String = "مریم",
        last: String = "رضایی",
        email: String = "maryam@example.com",
        username: String = "maryam",
        phone: String? = "09121234567",
        orders: Int? = 4,
    ) = Customer(
        id = id,
        firstName = first,
        lastName = last,
        email = email,
        username = username,
        phone = phone,
        ordersCount = orders,
    )

    @Test
    fun `customers search prints a compact summary with masked phone`() = runTest {
        val store = FakeStore(customersOutcome = Outcome.Ok(listOf(customer())))

        val result = tools(store).getValue("customers.search").execute(json("""{"query":"مریم"}"""))

        assertFalse(result.isError)
        assertEquals(listOf(1 to "مریم"), store.searches)
        assertTrue(result.content.contains("مریم رضایی"))
        assertTrue(result.content.contains("maryam@example.com"))
        assertTrue(result.content.contains("سفارش‌ها: ۴"))
        assertTrue(result.content.contains("تلفن: 09•••••••••"))
        assertFalse(result.content.contains("09121234567"))
    }

    @Test
    fun `customers search honours the limit and reports an empty result`() = runTest {
        val store = FakeStore(
            customersOutcome = Outcome.Ok((1L..3L).map { customer(id = it, first = "مشتری$it") }),
        )
        val tool = tools(store).getValue("customers.search")

        val limited = tool.execute(json("""{"query":"مشتری","limit":2}"""))
        assertFalse(limited.isError)
        assertEquals(2, limited.content.lines().count { it.startsWith("- ") })

        store.customersOutcome = Outcome.Ok(emptyList())
        val empty = tool.execute(json("""{"query":"ناموجود"}"""))
        assertFalse(empty.isError)
        assertEquals("مشتری‌ای با «ناموجود» پیدا نشد.", empty.content)
    }

    @Test
    fun `customers search rejects a missing query or an invalid limit without calling the store`() = runTest {
        val store = FakeStore()
        val tool = tools(store).getValue("customers.search")

        for (args in listOf("{}", """{"query":"  "}""", """{"query":"x","limit":"abc"}""", """{"query":"x","limit":0}""")) {
            val result = tool.execute(json(args))
            assertTrue("args=$args", result.isError)
            assertTrue(result.content.startsWith("پارامتر"))
        }
        assertTrue(store.searches.isEmpty())
    }

    @Test
    fun `customers search maps a store error to the Persian message`() = runTest {
        val store = FakeStore(customersOutcome = Outcome.Err(AppError.Unauthorized()))

        val result = tools(store).getValue("customers.search").execute(json("""{"query":"x"}"""))

        assertTrue(result.isError)
        assertEquals(AppError.Unauthorized().messageFa, result.content)
    }

    @Test
    fun `customers get returns one customer and rejects a bad id without calling the store`() = runTest {
        val store = FakeStore(customerOutcome = Outcome.Ok(customer(orders = null, phone = null)))
        val tool = tools(store).getValue("customers.get")

        val ok = tool.execute(json("""{"customerId":7}"""))
        assertFalse(ok.isError)
        assertEquals(listOf(7L), store.customerIds)
        assertTrue(ok.content.contains("مریم رضایی"))
        assertFalse(ok.content.contains("تلفن:"))
        assertFalse(ok.content.contains("سفارش‌ها:"))

        for (args in listOf("{}", """{"customerId":"abc"}""", """{"customerId":0}""", """{"customerId":-3}""")) {
            val result = tool.execute(json(args))
            assertTrue("args=$args", result.isError)
            assertTrue(result.content.startsWith("پارامتر"))
        }
        assertEquals(listOf(7L), store.customerIds)
    }

    @Test
    fun `customers get maps a store error to the Persian message`() = runTest {
        val store = FakeStore(customerOutcome = Outcome.Err(AppError.NotFound()))

        val result = tools(store).getValue("customers.get").execute(json("""{"customerId":5}"""))

        assertTrue(result.isError)
        assertEquals(AppError.NotFound().messageFa, result.content)
    }

    @Test
    fun `customers search masks a Persian-digit phone the same way`() = runTest {
        val store = FakeStore(customersOutcome = Outcome.Ok(listOf(customer(phone = "۰۹۱۲۱۲۳۴۵۶۷"))))

        val result = tools(store).getValue("customers.search").execute(json("""{"query":"مریم"}"""))

        assertTrue(result.content.contains("تلفن: 09•••••••••"))
        assertFalse(result.content.contains("۰۹۱۲۱۲۳۴۵۶۷"))
    }

    @Test
    fun `all customer tools are read-only and low risk`() {
        val all = CustomerTools(FakeStore()).all()

        assertEquals(setOf("customers.search", "customers.get"), all.map { it.name }.toSet())
        assertTrue(all.all { it.risk == RiskLevel.Low })
    }
}
