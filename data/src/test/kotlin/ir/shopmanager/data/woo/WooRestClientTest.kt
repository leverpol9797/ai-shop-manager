package ir.shopmanager.data.woo

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WooRestClientTest {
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

    private fun client() = WooRestClient(
        WooCredentials(server.url("/").toString(), "ck_test", "cs_test"),
    )

    @Test
    fun `upgrades plain http for real stores but keeps loopback`() {
        assertEquals("https", WooCredentials("http://shop.example.com", "ck", "cs").normalizedBase()?.scheme)
        assertEquals("https", WooCredentials("shop.example.com", "ck", "cs").normalizedBase()?.scheme)
        assertEquals("http", WooCredentials("http://localhost:8080", "ck", "cs").normalizedBase()?.scheme)
    }

    @Test
    fun `parses products list`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """[{"id":11,"name":"کتانی","sku":"SH-1","price":"450000","stock_status":"instock","manage_stock":true,"stock_quantity":3,"type":"simple"}]""",
            ).setHeader("Content-Type", "application/json"),
        )
        val result = client().searchProducts("کتانی")
        assertTrue(result is Outcome.Ok)
        val p = (result as Outcome.Ok).value.single()
        assertEquals("SH-1", p.sku)
        assertEquals(3, p.stockQuantity)
        assertEquals("موجودی: 3", p.stockLabelFa)
        val request = server.takeRequest()
        assertTrue(request.path!!.contains("/wp-json/wc/v3/products"))
        assertEquals("Basic Y2tfdGVzdDpjc190ZXN0", request.getHeader("Authorization"))
    }

    @Test
    fun `maps 401 to unauthorized`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(client().searchProducts("x") is Outcome.Err)
    }

    @Test
    fun `finds variation by sku when parent lookup is empty`() = runTest {
        server.enqueue(MockResponse().setBody("[]"))
        server.enqueue(
            MockResponse().setBody(
                """[{"id":22,"parent_id":10,"name":"کتانی - ۴۲","sku":"SH-1-42","price":"450000","stock_status":"instock","manage_stock":true,"stock_quantity":1,"type":"variation"}]""",
            ),
        )
        val result = client().productBySku("SH-1-42")
        assertTrue(result is Outcome.Ok)
        val p = (result as Outcome.Ok).value
        assertNotNull(p)
        assertEquals(10L, p!!.parentId)
        assertTrue(p.isVariation)
        assertEquals(2, server.requestCount)
    }

    private val customerJson =
        """{"id":7,"first_name":"مریم","last_name":"رضایی","email":"maryam@example.com","username":"maryam",""" +
            """"billing":{"first_name":"مریم","phone":"09121234567","address_1":"خیابان اول","city":"تهران"},""" +
            """"shipping":{"phone":"09350000000"},"orders_count":4}"""

    @Test
    fun `parses customers and drops address fields`() = runTest {
        server.enqueue(MockResponse().setBody("[$customerJson]").setHeader("Content-Type", "application/json"))

        val result = client().customers(page = 2, search = "مریم")

        assertTrue(result is Outcome.Ok)
        val c = (result as Outcome.Ok).value.single()
        assertEquals(7L, c.id)
        assertEquals("مریم رضایی", c.displayName)
        assertEquals("maryam@example.com", c.email)
        assertEquals("09121234567", c.phone) // billing phone wins over shipping
        assertEquals(4, c.ordersCount)
        val request = server.takeRequest()
        val path = request.path!!
        assertTrue(path.contains("/wp-json/wc/v3/customers"))
        assertTrue(path.contains("page=2"))
        assertTrue(path.contains("per_page=50"))
        assertTrue(path.contains("search="))
        assertEquals("Basic Y2tfdGVzdDpjc190ZXN0", request.getHeader("Authorization"))
    }

    @Test
    fun `customer falls back to the shipping phone and keeps a missing orders count null`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"id":8,"first_name":"","last_name":"","email":"info@example.com","username":"info","billing":{"phone":""},"shipping":{"phone":"09350000000"}}""",
            ),
        )

        val c = ((client().customer(8)) as Outcome.Ok).value

        assertEquals("info", c.displayName) // username when both name parts are empty
        assertEquals("09350000000", c.phone)
        assertEquals(null, c.ordersCount)
        assertTrue(server.takeRequest().path!!.endsWith("/wp-json/wc/v3/customers/8"))
    }

    @Test
    fun `maps customer errors to the typed AppError`() = runTest {
        val cases = mapOf(
            401 to AppError.Unauthorized(),
            403 to AppError.Forbidden(),
            404 to AppError.NotFound("آدرس REST ووکامرس پیدا نشد. مسیر wp-json/wc/v3 را بررسی کن."),
            429 to AppError.RateLimited(),
            500 to AppError.Server(500),
        )
        for ((code, expected) in cases) {
            server.enqueue(MockResponse().setResponseCode(code))
            val result = client().customers()
            assertTrue("code=$code", result is Outcome.Err)
            assertEquals("code=$code", expected, (result as Outcome.Err).error)
        }
    }

    @Test
    fun `maps an unreadable customer body to Parse`() = runTest {
        server.enqueue(MockResponse().setBody("not json").setHeader("Content-Type", "application/json"))

        val result = client().customer(1)

        assertTrue(result is Outcome.Err)
        assertEquals(AppError.Parse(), (result as Outcome.Err).error)
    }
}
