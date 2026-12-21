package ir.shopmanager.data.woo

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WooWriteClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client() = WooWriteClient(
        WooCredentials(server.url("/").toString(), "ck_test", "cs_test"),
    )

    private fun json(body: String) = MockResponse()
        .setBody(body)
        .setHeader("Content-Type", "application/json")

    private fun product(price: String, stock: Int? = null) = json(
        """{"id":11,"name":"کتانی","regular_price":"$price","price":"$price"""" +
            (stock?.let { ""","stock_quantity":$it""" } ?: "") + "}",
    )

    @Test
    fun `price update reads, writes one field and confirms read-back`() = runTest {
        server.enqueue(product("450000"))
        server.enqueue(json("""{"id":11,"regular_price":"500000"}"""))
        server.enqueue(product("500000"))

        val result = client().updateProductPrice(11, null, "450000", "500000")

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertTrue(check.confirmed)
        assertEquals("450000", check.previousValue)
        assertEquals("500000", check.currentValue)

        val getBefore = server.takeRequest()
        assertEquals("GET", getBefore.method)
        assertEquals("/wp-json/wc/v3/products/11", getBefore.path)
        assertEquals("Basic Y2tfdGVzdDpjc190ZXN0", getBefore.getHeader("Authorization"))

        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/wp-json/wc/v3/products/11", put.path)
        val body = Json.parseToJsonElement(put.body.readUtf8()).jsonObject
        assertEquals(setOf("regular_price"), body.keys)
        assertEquals("500000", body["regular_price"].toString().trim('"'))

        assertEquals("GET", server.takeRequest().method)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `price mismatch skips the write`() = runTest {
        server.enqueue(product("470000"))
        // Spare responses: a wrong implementation would send PUT + GET and fail on requestCount instead of hanging.
        server.enqueue(json("""{"id":11,"regular_price":"500000"}"""))
        server.enqueue(product("500000"))

        val result = client().updateProductPrice(11, null, "450000", "500000")

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertFalse(check.confirmed)
        assertEquals("450000", check.previousValue)
        assertEquals("470000", check.currentValue)
        assertEquals(1, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun `maps 401 on the initial read to unauthorized`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        // Spare response so an incorrect retry cannot hang the test.
        server.enqueue(MockResponse().setResponseCode(401))

        val result = client().updateProductPrice(11, null, "450000", "500000")

        assertTrue(result is Outcome.Err)
        val error = (result as Outcome.Err).error
        assertTrue(error is AppError.Unauthorized)
        assertEquals("کلید یا مجوز فروشگاه نامعتبر است.", error.messageFa)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `stock update uses stock_quantity and the variation path`() = runTest {
        server.enqueue(product("450000", stock = 5))
        server.enqueue(json("""{"id":42,"stock_quantity":3}"""))
        server.enqueue(product("450000", stock = 3))

        val result = client().updateStockQuantity(10, variationId = 42, expectedQuantity = 5, newQuantity = 3)

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertTrue(check.confirmed)
        assertEquals("5", check.previousValue)
        assertEquals("3", check.currentValue)

        val getBefore = server.takeRequest()
        assertEquals("GET", getBefore.method)
        assertEquals("/wp-json/wc/v3/products/10/variations/42", getBefore.path)

        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/wp-json/wc/v3/products/10/variations/42", put.path)
        val body = Json.parseToJsonElement(put.body.readUtf8()).jsonObject
        assertEquals(setOf("stock_quantity"), body.keys)
        assertEquals("3", body["stock_quantity"].toString())
    }

    @Test
    fun `order status update writes only status`() = runTest {
        server.enqueue(json("""{"id":77,"status":"pending"}"""))
        server.enqueue(json("""{"id":77,"status":"processing"}"""))
        server.enqueue(json("""{"id":77,"status":"processing"}"""))

        val result = client().updateOrderStatus(77, "pending", "processing")

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertTrue(check.confirmed)
        assertEquals("pending", check.previousValue)
        assertEquals("processing", check.currentValue)

        assertEquals("GET", server.takeRequest().method)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/wp-json/wc/v3/orders/77", put.path)
        val body = Json.parseToJsonElement(put.body.readUtf8()).jsonObject
        assertEquals(setOf("status"), body.keys)
    }

    @Test
    fun `read-back mismatch after PUT is not confirmed`() = runTest {
        server.enqueue(product("450000"))
        server.enqueue(json("""{"id":11,"regular_price":"500000"}"""))
        // The store still reports the old price, e.g. a plugin rejected the change.
        server.enqueue(product("450000"))

        val result = client().updateProductPrice(11, null, "450000", "500000")

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertFalse(check.confirmed)
        assertEquals("450000", check.previousValue)
        assertEquals("450000", check.currentValue)
        assertEquals(3, server.requestCount)
    }
}
