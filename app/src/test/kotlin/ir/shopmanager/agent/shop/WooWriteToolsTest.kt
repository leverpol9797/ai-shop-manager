package ir.shopmanager.agent.shop

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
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

    /** Records every writer call and replays a scripted [Outcome] for each operation. */
    private class FakeWriter(
        var priceOutcome: Outcome<WriteCheck> = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "450000", currentValue = "500000")),
        var stockOutcome: Outcome<WriteCheck> = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "5", currentValue = "3")),
        var orderOutcome: Outcome<WriteCheck> = Outcome.Ok(WriteCheck(confirmed = true, previousValue = "pending", currentValue = "processing")),
    ) : WooStoreWriter {
        val priceCalls = mutableListOf<PriceCall>()
        val stockCalls = mutableListOf<StockCall>()
        val orderCalls = mutableListOf<OrderCall>()

        val callCount: Int get() = priceCalls.size + stockCalls.size + orderCalls.size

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

        assertEquals(3, all.size)
        assertEquals(setOf("products.update_price", "inventory.set_stock", "orders.set_status"), all.map { it.name }.toSet())
        assertTrue(all.all { it.risk == RiskLevel.High })
    }
}
