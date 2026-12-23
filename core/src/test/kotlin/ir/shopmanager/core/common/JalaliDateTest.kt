package ir.shopmanager.core.common

import ir.shopmanager.ui.components.daysInJalaliMonth
import ir.shopmanager.ui.components.isJalaliLeap
import ir.shopmanager.ui.components.jalaliToGregorian
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JalaliDateTest {

    /** Twelve known dates across 1400..1405 (Gregorian <-> Jalali), including 1403/12/30 (leap day). */
    private val knownDates = listOf(
        Triple(2021, 3, 21) to JalaliDate.Date(1400, 1, 1),
        Triple(2021, 9, 22) to JalaliDate.Date(1400, 6, 31),
        Triple(2022, 3, 21) to JalaliDate.Date(1401, 1, 1),
        Triple(2023, 3, 21) to JalaliDate.Date(1402, 1, 1),
        Triple(2024, 3, 19) to JalaliDate.Date(1402, 12, 29),
        Triple(2024, 3, 20) to JalaliDate.Date(1403, 1, 1),
        Triple(2024, 12, 21) to JalaliDate.Date(1403, 10, 1),
        Triple(2025, 3, 20) to JalaliDate.Date(1403, 12, 30), // leap day of 1403
        Triple(2025, 3, 21) to JalaliDate.Date(1404, 1, 1),
        Triple(2026, 3, 20) to JalaliDate.Date(1404, 12, 29),
        Triple(2026, 3, 21) to JalaliDate.Date(1405, 1, 1),
        Triple(2026, 12, 21) to JalaliDate.Date(1405, 9, 30),
    )

    @Test
    fun `jalaliToGregorian inverts fromGregorian for known dates`() {
        knownDates.forEach { (gregorian, jalali) ->
            val (gy, gm, gd) = gregorian
            val j = JalaliDate.fromGregorian(gy, gm, gd)
            assertEquals("fromGregorian($gy-$gm-$gd)", jalali, j)

            val (by, bm, bd) = jalaliToGregorian(j.year, j.month, j.day)
            assertEquals("jalaliToGregorian roundtrip for $jalali", Triple(gy, gm, gd), Triple(by, bm, bd))
        }
    }

    @Test
    fun `roundtrip from Jalali side returns the same date`() {
        knownDates.forEach { (_, jalali) ->
            val (gy, gm, gd) = jalaliToGregorian(jalali.year, jalali.month, jalali.day)
            assertEquals(jalali, JalaliDate.fromGregorian(gy, gm, gd))
        }
    }

    @Test
    fun `leap day 1403-12-30 exists and maps to 2025-03-20`() {
        assertEquals(Triple(2025, 3, 20), jalaliToGregorian(1403, 12, 30))
        assertEquals(JalaliDate.Date(1403, 12, 30), JalaliDate.fromGregorian(2025, 3, 20))
    }

    @Test
    fun `daysInJalaliMonth for 1403 leap year`() {
        assertEquals(31, daysInJalaliMonth(1403, 1))
        assertEquals(31, daysInJalaliMonth(1403, 6))
        assertEquals(30, daysInJalaliMonth(1403, 7))
        assertEquals(30, daysInJalaliMonth(1403, 11))
        assertEquals(30, daysInJalaliMonth(1403, 12)) // leap => Esfand 30
    }

    @Test
    fun `daysInJalaliMonth for 1404 common year`() {
        assertEquals(31, daysInJalaliMonth(1404, 1))
        assertEquals(31, daysInJalaliMonth(1404, 6))
        assertEquals(30, daysInJalaliMonth(1404, 7))
        assertEquals(30, daysInJalaliMonth(1404, 11))
        assertEquals(29, daysInJalaliMonth(1404, 12)) // common => Esfand 29
    }

    @Test
    fun `isJalaliLeap`() {
        assertTrue(isJalaliLeap(1403))
        assertFalse(isJalaliLeap(1404))
        // Cross-check with the conversion: a leap year has 366 days.
        listOf(1400, 1401, 1402, 1403, 1404, 1405).forEach { jy ->
            val (gy, gm, gd) = jalaliToGregorian(jy, 1, 1)
            val (ny, nm, nd) = jalaliToGregorian(jy + 1, 1, 1)
            val yearLength = java.time.LocalDate.of(ny, nm, nd).toEpochDay() -
                java.time.LocalDate.of(gy, gm, gd).toEpochDay()
            assertEquals("length of $jy", if (isJalaliLeap(jy)) 366L else 365L, yearLength)
        }
    }

    @Test
    fun `invalid dates are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            jalaliToGregorian(1404, 12, 30) // 1404 is not leap
        }
        assertThrows(IllegalArgumentException::class.java) {
            jalaliToGregorian(1403, 13, 1)
        }
    }
}
