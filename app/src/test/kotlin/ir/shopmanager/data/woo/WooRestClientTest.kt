package ir.shopmanager.data.woo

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
}
