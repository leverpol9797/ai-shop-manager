package ir.shopmanager.core.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PersianFormatTest {
    @Test
    fun `jalaali conversion matches known dates`() {
        assertEquals(JalaliDate.Date(1403, 10, 1), JalaliDate.fromGregorian(2024, 12, 21))
        assertEquals(JalaliDate.Date(1404, 1, 1), JalaliDate.fromGregorian(2025, 3, 21))
        assertEquals(JalaliDate.Date(1405, 9, 30), JalaliDate.fromGregorian(2026, 12, 21))
    }

    @Test
    fun `persian digits group thousands`() {
        assertEquals("۱۲۰,۰۰۰", 120000L.toPersianDigits())
        assertEquals("۱,۲۳۴,۵۶۷", 1234567L.toPersianDigits())
        assertEquals("۰", 0.toPersianDigits())
    }

    @Test
    fun `price parsing tolerates decimals and separators`() {
        assertEquals(120000L, "120000.00".toPriceLong())
        assertEquals(1500000L, "1,500,000".toPriceLong())
        assertNull("abc".toPriceLong())
    }

    @Test
    fun `money formatting uses currency label`() {
        assertEquals("۱۲۰,۰۰۰ تومان", formatMoney("120000.00", "IRT"))
        assertEquals("۱۲۰,۰۰۰ ریال", formatMoney("120000", "IRR"))
    }
}
