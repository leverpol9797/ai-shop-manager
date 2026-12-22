package ir.shopmanager.agent.shop

import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Customer
import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderLine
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

class OrderToolsTest {

    /** Full [WooStore] fake: order calls are scripted and recorded, the rest is inert. */
    private class FakeStore(
        var orderDetailOutcome: Outcome<OrderDetail> = Outcome.Err(AppError.NotFound()),
        var recentOrdersOutcome: Outcome<List<OrderSummary>> = Outcome.Ok(emptyList()),
    ) : WooStore {
        val detailIds = mutableListOf<Long>()
        val recentLimits = mutableListOf<Int>()

        override suspend fun testConnection(): Outcome<StoreInfo> = Outcome.Err(AppError.Unknown())

        override suspend fun salesReport(): Outcome<SalesReport> = Outcome.Err(AppError.Unknown())

        override suspend fun recentOrders(limit: Int): Outcome<List<OrderSummary>> {
            recentLimits += limit
            return recentOrdersOutcome
        }

        override suspend fun searchProducts(query: String, limit: Int): Outcome<List<Product>> = Outcome.Ok(emptyList())

        override suspend fun lowStockProducts(threshold: Int, limit: Int): Outcome<List<Product>> = Outcome.Ok(emptyList())

        override suspend fun productBySku(sku: String): Outcome<Product?> = Outcome.Ok(null)

        override suspend fun product(id: Long): Outcome<Product> = Outcome.Err(AppError.NotFound())

        override suspend fun orderDetail(id: Long): Outcome<OrderDetail> {
            detailIds += id
            return orderDetailOutcome
        }

        override suspend fun customers(page: Int, search: String): Outcome<List<Customer>> = Outcome.Ok(emptyList())

        override suspend fun customer(id: Long): Outcome<Customer> = Outcome.Err(AppError.NotFound())
    }

    private fun tools(store: FakeStore) =
        OrderTools(store, currency = "تومان").all().associateBy { it.name }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val sampleOrder = OrderDetail(
        id = 1042,
        number = "1042",
        status = "processing",
        currency = "IRT",
        total = "1200000",
        dateCreated = "2026-12-20T10:15:30",
        lines = listOf(
            OrderLine(id = 1, name = "کتانی سایز ۴۲ - تماس 09121234567", quantity = 2, total = "900000"),
            OrderLine(id = 2, name = "پیراهن - ali@example.com", quantity = 1, total = "300000"),
        ),
    )

    @Test
    fun `orders get returns a masked summary without phone or email`() = runTest {
        val store = FakeStore(orderDetailOutcome = Outcome.Ok(sampleOrder))

        val result = tools(store).getValue("orders.get").execute(json("""{"orderId":1042}"""))

        assertFalse(result.isError)
        assertEquals(listOf(1042L), store.detailIds)
        assertTrue(result.content.contains("سفارش #1042"))
        assertTrue(result.content.contains("در حال انجام"))
        assertTrue(result.content.contains("تاریخ:"))
        assertTrue(result.content.contains("× ۲"))
        assertTrue(result.content.contains("جمع کل: ۱,۲۰۰,۰۰۰ تومان"))
        assertFalse(result.content.contains("09121234567"))
        assertFalse(result.content.contains("ali@example.com"))
        assertTrue(result.content.contains(PiiMasker.MASKED_MOBILE))
        assertTrue(result.content.contains(PiiMasker.MASKED_EMAIL))
    }

    @Test
    fun `orders get invalid orderId returns Persian error without calling the store`() = runTest {
        val store = FakeStore(orderDetailOutcome = Outcome.Ok(sampleOrder))
        val tool = tools(store).getValue("orders.get")

        val results = listOf(
            tool.execute(json("{}")),
            tool.execute(json("""{"orderId":"abc"}""")),
            tool.execute(json("""{"orderId":0}""")),
            tool.execute(json("""{"orderId":-7}""")),
        )

        for (result in results) {
            assertTrue(result.isError)
            assertTrue(result.content.startsWith("پارامتر"))
        }
        assertTrue(store.detailIds.isEmpty())
    }

    @Test
    fun `orders get maps a store error to the Persian message`() = runTest {
        val store = FakeStore(orderDetailOutcome = Outcome.Err(AppError.Unauthorized()))

        val result = tools(store).getValue("orders.get").execute(json("""{"orderId":5}"""))

        assertTrue(result.isError)
        assertEquals(AppError.Unauthorized().messageFa, result.content)
    }

    @Test
    fun `orders status_counts aggregates statuses`() = runTest {
        val store = FakeStore(
            recentOrdersOutcome = Outcome.Ok(
                listOf(
                    summary(1, "pending"),
                    summary(2, "pending"),
                    summary(3, "processing"),
                    summary(4, "completed"),
                ),
            ),
        )

        val result = tools(store).getValue("orders.status_counts").execute(json("{}"))

        assertFalse(result.isError)
        assertEquals(listOf(50), store.recentLimits)
        assertTrue(result.content.contains("۴ سفارش"))
        assertTrue(result.content.contains("در انتظار پرداخت: ۲"))
        assertTrue(result.content.contains("در حال انجام: ۱"))
        assertTrue(result.content.contains("تکمیل‌شده: ۱"))
        // Highest count comes first.
        val firstRow = result.content.lines().first { it.startsWith("- ") }
        assertTrue(firstRow.contains("در انتظار پرداخت"))
        assertFalse(result.content.contains("لغو شده"))
    }

    @Test
    fun `orders status_counts reports an empty store`() = runTest {
        val store = FakeStore(recentOrdersOutcome = Outcome.Ok(emptyList()))

        val result = OrderTools(store, currency = "تومان").all()
            .first { it.name == "orders.status_counts" }
            .execute(json("{}"))

        assertFalse(result.isError)
        assertEquals("سفارشی برای شمارش نیست.", result.content)
    }

    @Test
    fun `PiiMasker masks mobile numbers and emails but keeps text intact`() {
        val input = "تماس: 09121234567 یا +989121234567، ایمیل ali@example.com، کد پستی 1234567890، مبلغ 120000 تومان"
        val masked = PiiMasker.mask(input)

        assertFalse(masked.contains("09121234567"))
        assertFalse(masked.contains("+989121234567"))
        assertFalse(masked.contains("ali@example.com"))
        assertTrue(masked.contains(PiiMasker.MASKED_MOBILE))
        assertTrue(masked.contains(PiiMasker.MASKED_EMAIL))
        assertTrue(masked.contains("کد پستی 1234567890"))
        assertTrue(masked.contains("مبلغ 120000 تومان"))
        assertEquals("سلام دنیا", PiiMasker.mask("سلام دنیا"))
    }

    @Test
    fun `PiiMasker masks Persian digit mobile numbers`() {
        val masked = PiiMasker.mask("شماره ۰۹۱۲۱۲۳۴۵۶۷ را ذخیره کن")

        assertFalse(masked.contains("۰۹۱۲۱۲۳۴۵۶۷"))
        assertTrue(masked.contains(PiiMasker.MASKED_MOBILE))
    }

    @Test
    fun `PiiMasker cleans order line names only`() {
        val cleaned = PiiMasker.maskOrderDetail(sampleOrder)

        assertEquals(sampleOrder.number, cleaned.number)
        assertEquals(sampleOrder.total, cleaned.total)
        assertFalse(cleaned.lines.any { it.name.contains("09121234567") })
        assertFalse(cleaned.lines.any { it.name.contains("ali@example.com") })
        assertTrue(cleaned.lines[0].name.contains("کتانی"))
    }

    @Test
    fun `all tools are low risk`() {
        val all = OrderTools(FakeStore(), currency = "تومان").all()

        assertEquals(2, all.size)
        assertEquals(setOf("orders.get", "orders.status_counts"), all.map { it.name }.toSet())
        assertTrue(all.all { it.risk == RiskLevel.Low })
    }

    private fun summary(id: Long, status: String) = OrderSummary(
        id = id,
        number = id.toString(),
        status = status,
        total = "100000",
        currency = "IRT",
        dateCreated = "2026-12-19T08:00:00",
        itemsCount = 1,
    )
}
