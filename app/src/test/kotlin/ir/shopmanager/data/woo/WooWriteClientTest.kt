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

    @Test
    fun `create product posts the mapped payload and confirms by read-back`() = runTest {
        server.enqueue(json("""{"id":55,"name":"کتانی"}"""))
        server.enqueue(json("""{"id":55,"name":"کتانی","regular_price":"450000","price":"450000","stock_quantity":4}"""))

        val result = client().createProduct(
            name = "  کتانی  ",
            description = "کفش ورزشی",
            price = "450000",
            regularPrice = null,
            stockQuantity = 4,
            manageStock = true,
            status = "publish",
        )

        assertTrue(result is Outcome.Ok)
        assertEquals(55, (result as Outcome.Ok).value.id)

        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/wp-json/wc/v3/products", post.path)
        val body = Json.parseToJsonElement(post.body.readUtf8()).jsonObject
        assertEquals("کتانی", body["name"]?.toString()?.trim('"'))
        assertEquals("simple", body["type"]?.toString()?.trim('"'))
        assertEquals("publish", body["status"]?.toString()?.trim('"'))
        assertEquals("کفش ورزشی", body["description"]?.toString()?.trim('"'))
        assertEquals("450000", body["regular_price"]?.toString()?.trim('"'))
        assertEquals("450000", body["price"]?.toString()?.trim('"'))
        assertEquals("true", body["manage_stock"].toString())
        assertEquals("4", body["stock_quantity"].toString())

        val readBack = server.takeRequest()
        assertEquals("GET", readBack.method)
        assertEquals("/wp-json/wc/v3/products/55", readBack.path)
    }

    @Test
    fun `create product rejects invalid input before any request`() = runTest {
        val c = client()
        val blankName = c.createProduct(" ", "", "100", null, null, false, "publish")
        val badStatus = c.createProduct("کتانی", "", "100", null, null, false, "nope")
        val badPrice = c.createProduct("کتانی", "", "abc", null, null, false, "publish")
        val badStock = c.createProduct("کتانی", "", "100", null, -1, true, "publish")

        for (result in listOf(blankName, badStatus, badPrice, badStock)) {
            assertTrue(result is Outcome.Err)
            assertTrue((result as Outcome.Err).error is AppError.Unknown)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `create product with an unconfirmed read-back is an error`() = runTest {
        server.enqueue(json("""{"id":55}"""))
        // The store answers with a different name, so the creation is not trusted.
        server.enqueue(json("""{"id":55,"name":"نام دیگر"}"""))

        val result = client().createProduct("کتانی", "", "450000", null, null, false, "publish")

        assertTrue(result is Outcome.Err)
        assertEquals(WooWriteClient.PRODUCT_CREATE_UNCONFIRMED, (result as Outcome.Err).error.messageFa)
    }

    @Test
    fun `details update writes only the requested fields`() = runTest {
        server.enqueue(json("""{"id":11,"name":"کتانی","description":"قدیمی","status":"draft"}"""))
        server.enqueue(json("""{"id":11}"""))
        server.enqueue(json("""{"id":11,"name":"کتانی نو","description":"قدیمی","status":"draft"}"""))

        val result = client().updateProductDetails(
            productId = 11,
            expectedName = "کتانی",
            expectedDescription = null,
            expectedStatus = null,
            name = "کتانی نو",
            description = null,
            status = null,
        )

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertTrue(check.confirmed)

        assertEquals("GET", server.takeRequest().method)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/wp-json/wc/v3/products/11", put.path)
        val body = Json.parseToJsonElement(put.body.readUtf8()).jsonObject
        assertEquals(setOf("name"), body.keys)
    }

    @Test
    fun `details update skips the PUT on a precondition mismatch`() = runTest {
        server.enqueue(json("""{"id":11,"name":"کتانی","description":"","status":"draft"}"""))

        val result = client().updateProductDetails(
            productId = 11,
            expectedName = "نام دیگر",
            expectedDescription = null,
            expectedStatus = null,
            name = "کتانی نو",
            description = null,
            status = null,
        )

        assertTrue(result is Outcome.Ok)
        val check = (result as Outcome.Ok).value
        assertFalse(check.confirmed)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `payload helpers omit unset fields`() {
        val create = createProductPayload(
            name = "کتانی",
            description = "",
            price = "100",
            regularPrice = "100",
            stockQuantity = null,
            manageStock = false,
            status = "draft",
        )
        assertEquals(setOf("name", "type", "status", "regular_price", "price", "manage_stock"), create.keys)
        assertFalse(create.containsKey("description"))
        assertFalse(create.containsKey("stock_quantity"))

        val details = detailsPayload(name = null, description = "توضیح", status = null)
        assertEquals(setOf("description"), details.keys)
    }
}
