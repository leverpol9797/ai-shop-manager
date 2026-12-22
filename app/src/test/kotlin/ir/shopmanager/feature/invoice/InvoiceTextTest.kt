package ir.shopmanager.feature.invoice

import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceTextTest {

    private val order = OrderDetail(
        id = 42,
        number = "1042",
        status = "processing",
        currency = "IRT",
        total = "250000.00",
        dateCreated = "2026-12-20T10:00:00Z",
        lines = listOf(
            OrderLine(id = 1, name = "گوشی سامسونگ", quantity = 1, total = "200000.00"),
            OrderLine(id = 2, name = "قاب محافظ", quantity = 2, total = "50000.00"),
        ),
    )

    @Test
    fun `header contains the store order number and Persian status`() {
        val text = InvoiceText.format(order, "فروشگاه من", "IRT")
        assertTrue(text.startsWith("فروشگاه من"))
        assertTrue(text.contains("فاکتور سفارش #۱۰۴۲"))
        assertTrue(text.contains("وضعیت: ${orderStatusLabelFa("processing")}"))
    }

    @Test
    fun `blank store name falls back to the generic label`() {
        assertTrue(InvoiceText.format(order, "  ", "IRT").startsWith("فروشگاه\n"))
    }

    @Test
    fun `every line is listed with quantity and money`() {
        val text = InvoiceText.format(order, "فروشگاه", "IRT")
        assertTrue(text.contains("گوشی سامسونگ × ۱: ۲۰۰,۰۰۰ تومان"))
        assertTrue(text.contains("قاب محافظ × ۲: ۵۰,۰۰۰ تومان"))
    }

    @Test
    fun `total is the last line`() {
        val text = InvoiceText.format(order, "فروشگاه", "IRT")
        assertEquals("جمع کل: ۲۵۰,۰۰۰ تومان", text.lines().last())
    }

    @Test
    fun `order currency wins over the screen currency`() {
        val usd = order.copy(currency = "USD", lines = emptyList(), total = "10.00")
        val text = InvoiceText.format(usd, "Shop", "IRT")
        assertTrue(text.contains("جمع کل: ۱۰ دلار"))
    }

    @Test
    fun `blank order currency falls back to the screen currency`() {
        val text = InvoiceText.format(order.copy(currency = ""), "Shop", "IRR")
        assertTrue(text.contains("جمع کل: ۲۵۰,۰۰۰ ریال"))
    }

    @Test
    fun `empty lines say so instead of listing nothing`() {
        val text = InvoiceText.format(order.copy(lines = emptyList()), "فروشگاه", "IRT")
        assertTrue(text.contains("قلمی در این سفارش ثبت نشده."))
    }
}
