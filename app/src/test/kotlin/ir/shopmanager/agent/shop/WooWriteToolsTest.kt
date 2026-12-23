package ir.shopmanager.agent.shop

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.StockStatus
import ir.shopmanager.data.local.FakeLedgerStore
import ir.shopmanager.data.local.InventoryLedger
import ir.shopmanager.data.local.LedgerKeys
import ir.shopmanager.data.woo.WooStoreWriter
import ir.shopmanager.data.woo.WriteCheck
import ir.shopmanager.agent.RiskLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WooWriteToolsTest {

    private data class PriceCall(
        val productId: Long,
        val variationId: Long?,
        val expectedPrice: String,
        val newPrice: String,
    )

    private data class StockCall(
        val productId: Long,
        val variationId: Long?,
        val expectedQuantity: Int?,
        val newQuantity: Int,
    )

    private data class OrderCall(
        val orderId: Long,
        val expectedStatus: String,
        val newStatus: String,
    )

    private data class CreateCall(
        val name: String,
        val description: String,
        val price: String,
        val regularPrice: String?,
        val stockQuantity: Int?,
        val manageStock: Boolean,
        val status: String,
    )

    private data class DetailsCall(
        val productId: Long,
        val expectedName: String?,
        val expectedDescription: String?,
        val expectedStatus: String?,
        val name: String?,
        val description: String?,
        val status: String?,
    )

    /** Records every writer call and replays a scripted [Outcome] for each operation. */
    private class FakeWriter(
        var priceOutcome: Outcome<WriteCheck> = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "450000", currentValue = "500000")),
        var stockOutcome: Outcome<WriteCheck> = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")),
        var orderOutcome: Outcome<WriteCheck> = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "pending", currentValue = "processing")),
        var createOutcome: Outcome<Product> = Outcome.Ok(
            Product(
                id = 90,
                parentId = null,
                name = "کتانی",
                sku = "",
                price = "500000",
                regularPrice = "500000",
                stockStatus = StockStatus.InStock,
                stockQuantity = 3,
                manageStock = true,
                imageUrl = null,
                type = "simple",
                status = "draft",
            ),
        ),
        var detailsOutcome: Outcome<WriteCheck> = Outcome.Ok(
            WriteCheck(confirmed = true, previousValue = "name=کتانی", currentValue = "name=کتانی چرمی"),
        ),
    ) : WooStoreWriter {
        val priceCalls = mutableListOf<PriceCall>()
        val stockCalls = mutableListOf<StockCall>()
        val orderCalls = mutableListOf<OrderCall>()
        val createCalls = mutableListOf<CreateCall>()
        val detailsCalls = mutableListOf<DetailsCall>()

        val callCount: Int
            get() = priceCalls.size + stockCalls.size + orderCalls.size + createCalls.size + detailsCalls.size

        override suspend fun updateProductPrice(
            productId: Long,
            variationId: Long?,
            expectedPrice: String,
            newPrice: String,
        ): Outcome<WriteCheck> {
            priceCalls += PriceCall(productId, variationId, expectedPrice, newPrice)
            return priceOutcome
        }

        override suspend fun updateStockQuantity(
            productId: Long,
            variationId: Long?,
            expectedQuantity: Int?,
            newQuantity: Int,
        ): Outcome<WriteCheck> {
            stockCalls += StockCall(productId, variationId, expectedQuantity, newQuantity)
            return stockOutcome
        }

        override suspend fun updateOrderStatus(
            orderId: Long,
            expectedStatus: String,
            newStatus: String,
        ): Outcome<WriteCheck> {
            orderCalls += OrderCall(orderId, expectedStatus, newStatus)
            return orderOutcome
        }

        override suspend fun createProduct(
            name: String,
            description: String,
            price: String,
            regularPrice: String?,
            stockQuantity: Int?,
            manageStock: Boolean,
            status: String,
        ): Outcome<Product> {
            createCalls += CreateCall(name, description, price, regularPrice, stockQuantity, manageStock, status)
            return createOutcome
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
            detailsCalls += DetailsCall(productId, expectedName, expectedDescription, expectedStatus, name, description, status)
            return detailsOutcome
        }
    }

    private fun tools(writer: FakeWriter) = WooWriteTools(writer, currency = "تومان").all().associateBy { it.name }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `confirmed price write returns the confirmed value`() = runTest {
        val writer = FakeWriter(
            priceOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "450000", currentValue = "500000")),
        )
        val result = tools(writer).getValue("products.update_price").execute(
            json("""{"productId":11,"expectedPrice":"450000","newPrice":"500000"}"""),
        )

        assertFalse(result.isError)
        assertEquals("انجام شد و تأیید شد. مقدار جدید: 500000", result.content)
        assertEquals(listOf(PriceCall(11, null, "450000", "500000")), writer.priceCalls)
    }

    @Test
    fun `confirmed stock write returns the confirmed value`() = runTest {
        val writer = FakeWriter(
            stockOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")),
        )
        val result = tools(writer).getValue("inventory.set_stock").execute(
            json("""{"productId":10,"expectedQuantity":5,"newQuantity":3}"""),
        )

        assertFalse(result.isError)
        assertTrue(result.content.contains("انجام شد و تأیید شد"))
        assertTrue(result.content.contains("3"))
    }

    @Test
    fun `confirmed order status write returns the confirmed value`() = runTest {
        val writer = FakeWriter(
            orderOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "pending", currentValue = "processing")),
        )
        val result = tools(writer).getValue("orders.set_status").execute(
            json("""{"orderId":77,"expectedStatus":"pending","newStatus":"processing"}"""),
        )

        assertFalse(result.isError)
        assertTrue(result.content.contains("انجام شد و تأیید شد"))
        assertTrue(result.content.contains("processing"))
        assertEquals(listOf(OrderCall(77, "pending", "processing")), writer.orderCalls)
    }

    @Test
    fun `mismatch returns an error that mentions the current value`() = runTest {
        val writer = FakeWriter(
            // The store reports 470000 while the caller expected 450000, so nothing was written.
            priceOutcome = Outcome.Ok(WriteCheck(confirmed = false, previousValue = "450000", currentValue = "470000")),
        )
        val result = tools(writer).getValue("products.update_price").execute(
            json("""{"productId":11,"expectedPrice":"450000","newPrice":"500000"}"""),
        )

        assertTrue(result.isError)
        assertTrue(result.content.contains("انجام نشد"))
        assertTrue(result.content.contains("470000"))
        assertTrue(result.content.contains("450000"))
    }

    @Test
    fun `writer error maps to the Persian message`() = runTest {
        val writer = FakeWriter(orderOutcome = Outcome.Err(AppError.Unauthorized()))
        val result = tools(writer).getValue("orders.set_status").execute(
            json("""{"orderId":77,"expectedStatus":"pending","newStatus":"processing"}"""),
        )

        assertTrue(result.isError)
        assertEquals(AppError.Unauthorized().messageFa, result.content)
    }

    @Test
    fun `invalid arguments return an error and never call the writer`() = runTest {
        val writer = FakeWriter()
        val byName = tools(writer)

        val missingProductId = byName.getValue("products.update_price")
            .execute(json("""{"expectedPrice":"100","newPrice":"120"}"""))
        val missingExpectedPrice = byName.getValue("products.update_price")
            .execute(json("""{"productId":11,"newPrice":"120"}"""))
        val nonNumericProductId = byName.getValue("inventory.set_stock")
            .execute(json("""{"productId":"abc","newQuantity":3}"""))
        val nonNumericVariationId = byName.getValue("inventory.set_stock")
            .execute(json("""{"productId":10,"variationId":"x","newQuantity":3}"""))
        val missingNewQuantity = byName.getValue("inventory.set_stock")
            .execute(json("""{"productId":10}"""))
        val missingOrderId = byName.getValue("orders.set_status")
            .execute(json("""{"expectedStatus":"pending","newStatus":"processing"}"""))
        val blankNewStatus = byName.getValue("orders.set_status")
            .execute(json("""{"orderId":77,"expectedStatus":"pending","newStatus":"  "}"""))

        val results = listOf(
            missingProductId,
            missingExpectedPrice,
            nonNumericProductId,
            nonNumericVariationId,
            missingNewQuantity,
            missingOrderId,
            blankNewStatus,
        )
        for (result in results) {
            assertTrue(result.isError)
            assertTrue(result.content.startsWith("پارامتر"))
        }
        assertEquals(0, writer.callCount)
    }

    @Test
    fun `variationId is passed through when provided`() = runTest {
        val writer = FakeWriter()
        val tool = tools(writer).getValue("inventory.set_stock")

        tool.execute(json("""{"productId":10,"variationId":42,"expectedQuantity":5,"newQuantity":3}"""))
        tool.execute(json("""{"productId":10,"newQuantity":4}"""))

        assertEquals(listOf(StockCall(10, 42, 5, 3), StockCall(10, null, null, 4)), writer.stockCalls)
    }

    @Test
    fun `all tools are high risk`() {
        val all = WooWriteTools(FakeWriter(), currency = "تومان").all()

        assertEquals(5, all.size)
        assertEquals(
            setOf(
                "products.update_price",
                "inventory.set_stock",
                "orders.set_status",
                "products.create",
                "products.update_details",
            ),
            all.map { it.name }.toSet(),
        )
        assertTrue(all.all { it.risk == RiskLevel.High })
    }

    @Test
    fun `create validates name, price, stock and status before calling the writer`() = runTest {
        val writer = FakeWriter()
        val tool = tools(writer).getValue("products.create")

        val results = listOf(
            tool.execute(json("""{"price":"1000"}""")),
            tool.execute(json("""{"name":"  ","price":"1000"}""")),
            tool.execute(json("""{"name":"کتانی"}""")),
            tool.execute(json("""{"name":"کتانی","price":"12,000 abc"}""")),
            tool.execute(json("""{"name":"کتانی","price":"1000","stockQuantity":-1}""")),
            tool.execute(json("""{"name":"کتانی","price":"1000","stockQuantity":"x"}""")),
            tool.execute(json("""{"name":"کتانی","price":"1000","status":"private"}""")),
        )

        results.forEach { assertTrue(it.isError) }
        assertTrue(results[2].content.startsWith("پارامتر price"))
        assertTrue(results[3].content.contains("قیمت"))
        assertEquals(0, writer.callCount)
    }

    @Test
    fun `create passes validated arguments and reports the created product`() = runTest {
        val writer = FakeWriter()
        val result = tools(writer).getValue("products.create").execute(
            json(
                """{"name":" کتانی ","description":"چرم طبیعی","price":"500000","stockQuantity":3,"manageStock":true,"status":"publish"}""",
            ),
        )

        assertFalse(result.isError)
        assertTrue(result.content.contains("محصول ساخته شد"))
        assertTrue(result.content.contains("کتانی"))
        assertEquals(
            listOf(CreateCall("کتانی", "چرم طبیعی", "500000", null, 3, true, "publish")),
            writer.createCalls,
        )
    }

    @Test
    fun `create defaults to draft without stock management`() = runTest {
        val writer = FakeWriter()
        tools(writer).getValue("products.create").execute(json("""{"name":"کتانی","price":"1000"}"""))

        val call = writer.createCalls.single()
        assertEquals("draft", call.status)
        assertFalse(call.manageStock)
        assertEquals(null, call.stockQuantity)
    }

    @Test
    fun `update_details requires an expected value for every changed field`() = runTest {
        val writer = FakeWriter()
        val tool = tools(writer).getValue("products.update_details")

        val noFields = tool.execute(json("""{"productId":11}"""))
        val nameWithoutExpected = tool.execute(json("""{"productId":11,"name":"جدید"}"""))
        val statusWithoutExpected = tool.execute(json("""{"productId":11,"status":"publish"}"""))
        val badStatus = tool.execute(json("""{"productId":11,"status":"private","expectedStatus":"draft"}"""))

        listOf(noFields, nameWithoutExpected, statusWithoutExpected, badStatus).forEach { assertTrue(it.isError) }
        assertTrue(nameWithoutExpected.content.contains("expectedName"))
        assertTrue(statusWithoutExpected.content.contains("expectedStatus"))
        assertTrue(badStatus.content.contains("وضعیت"))
        assertEquals(0, writer.callCount)
    }

    @Test
    fun `update_details passes the expected and new values to the writer`() = runTest {
        val writer = FakeWriter()
        val result = tools(writer).getValue("products.update_details").execute(
            json(
                """{"productId":11,"expectedName":"کتانی","name":"کتانی چرمی","expectedStatus":"draft","status":"publish"}""",
            ),
        )

        assertFalse(result.isError)
        assertEquals(
            listOf(DetailsCall(11, "کتانی", null, "draft", "کتانی چرمی", null, "publish")),
            writer.detailsCalls,
        )
    }

    @Test
    fun `details mismatch reports the current value`() = runTest {
        val writer = FakeWriter(
            detailsOutcome = Outcome.Ok(WriteCheck(confirmed = false, previousValue = "name=کتانی", currentValue = "name=کتانی قدیمی")),
        )
        val result = tools(writer).getValue("products.update_details").execute(
            json("""{"productId":11,"expectedName":"کتانی","name":"کتانی چرمی"}"""),
        )

        assertTrue(result.isError)
        assertTrue(result.content.contains("انجام نشد"))
        assertTrue(result.content.contains("کتانی قدیمی"))
    }

    @Test
    fun `price validation accepts digits with separators and rejects text`() {
        assertTrue(WooWriteValidation.isValidPrice("125000"))
        assertTrue(WooWriteValidation.isValidPrice("125,000"))
        assertTrue(WooWriteValidation.isValidPrice("125000.50"))
        assertFalse(WooWriteValidation.isValidPrice(""))
        assertFalse(WooWriteValidation.isValidPrice("abc"))
        assertFalse(WooWriteValidation.isValidPrice("-5"))
        assertFalse(WooWriteValidation.isValidPrice("12.345"))
    }

    @Test
    fun `order status allowlist contains exactly the editable core statuses`() {
        assertEquals(
            setOf("pending", "processing", "on-hold", "completed", "cancelled", "refunded"),
            WooWriteValidation.orderStatuses.toSet(),
        )
        assertTrue(WooWriteValidation.isAllowedOrderStatus("Processing"))
        assertTrue(WooWriteValidation.isAllowedOrderStatus(" on-hold "))
        assertFalse(WooWriteValidation.isAllowedOrderStatus("failed"))
        assertFalse(WooWriteValidation.isAllowedOrderStatus("trash"))
        assertFalse(WooWriteValidation.isAllowedOrderStatus(""))
    }

    @Test
    fun `product status allowlist is draft and publish`() {
        assertEquals(listOf("draft", "publish"), WooWriteValidation.productStatuses)
        assertEquals(listOf("draft", "publish"), ir.shopmanager.data.woo.ProductStatus.allowed.toList())
        assertTrue(ir.shopmanager.data.woo.ProductStatus.isAllowed("Publish"))
        assertFalse(ir.shopmanager.data.woo.ProductStatus.isAllowed("pending"))
    }

    // --- inventory ledger wiring ---

    @Test
    fun `confirmed stock write is recorded in the ledger`() = runTest {
        val store = FakeLedgerStore()
        val writer = FakeWriter(stockOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")))
        val tool = WooWriteTools(writer, "تومان", InventoryLedger(store)).all().first { it.name == "inventory.set_stock" }

        val result = tool.execute(json("""{"productId":10,"expectedQuantity":5,"newQuantity":3}"""))

        assertFalse(result.isError)
        assertTrue(result.content.contains("در دفتر موجودی ثبت شد"))
        val row = store.inserted.single()
        assertEquals(10L, row.productId)
        assertEquals(-2, row.delta)
        assertEquals(LedgerKeys.stockWrite(10, null, 5, 3, "agent"), row.idempotencyKey)
        assertEquals("AGENT", row.source)
    }

    @Test
    fun `a mismatch is not recorded in the ledger`() = runTest {
        val store = FakeLedgerStore()
        val writer = FakeWriter(stockOutcome = Outcome.Ok(WriteCheck(confirmed = false, previousValue = "5", currentValue = "7")))
        val tool = WooWriteTools(writer, "تومان", InventoryLedger(store)).all().first { it.name == "inventory.set_stock" }

        val result = tool.execute(json("""{"productId":10,"expectedQuantity":5,"newQuantity":3}"""))

        assertTrue(result.isError)
        assertEquals(0, store.insertAttempts)
    }

    @Test
    fun `a writer error is not recorded in the ledger`() = runTest {
        val store = FakeLedgerStore()
        val writer = FakeWriter(stockOutcome = Outcome.Err(AppError.Server(500)))
        val tool = WooWriteTools(writer, "تومان", InventoryLedger(store)).all().first { it.name == "inventory.set_stock" }

        val result = tool.execute(json("""{"productId":10,"newQuantity":3}"""))

        assertTrue(result.isError)
        assertEquals(0, store.insertAttempts)
    }

    @Test
    fun `replaying the same confirmed stock write records one ledger row`() = runTest {
        val store = FakeLedgerStore()
        val writer = FakeWriter(stockOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")))
        val tool = WooWriteTools(writer, "تومان", InventoryLedger(store)).all().first { it.name == "inventory.set_stock" }

        tool.execute(json("""{"productId":10,"expectedQuantity":5,"newQuantity":3}"""))
        val second = tool.execute(json("""{"productId":10,"expectedQuantity":5,"newQuantity":3}"""))

        assertEquals(1, store.inserted.size)
        assertFalse(second.isError)
        assertTrue(second.content.contains("قبلاً"))
    }

    @Test
    fun `a ledger failure never turns a confirmed write into an error`() = runTest {
        val store = FakeLedgerStore().apply { failWith = IllegalStateException("db locked") }
        val writer = FakeWriter(stockOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")))
        val tool = WooWriteTools(writer, "تومان", InventoryLedger(store)).all().first { it.name == "inventory.set_stock" }

        val result = tool.execute(json("""{"productId":10,"expectedQuantity":5,"newQuantity":3}"""))

        assertFalse(result.isError)
        assertTrue(result.content.contains("انجام شد و تأیید شد"))
        assertTrue(result.content.contains("ثبت در دفتر موجودی انجام نشد"))
    }

    @Test
    fun `without a ledger the stock tool still works`() = runTest {
        val writer = FakeWriter(stockOutcome = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")))
        val tool = WooWriteTools(writer, "تومان").all().first { it.name == "inventory.set_stock" }

        val result = tool.execute(json("""{"productId":10,"newQuantity":3}"""))

        assertFalse(result.isError)
        assertEquals("انجام شد و تأیید شد. مقدار جدید: 3", result.content)
    }
}
