package ir.shopmanager.feature.systemsettings

import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.local.SystemLimits
import ir.shopmanager.data.local.withSystemValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests of the system settings form logic (no Compose, no DataStore):
 * settings -> rows, edit validation, dirty tracking and the pending-value diff.
 */
class SystemSettingsRowsTest {

    @Test
    fun `rows show one field per limit with the stored value`() {
        val settings = ShopSettings().withSystemValue(SystemLimits.AGENT_MAX_STEPS, 9)

        val rows = systemLimitRows(settings)

        assertEquals(SystemLimits.all.size, rows.size)
        assertEquals("9", rows.single { it.spec == SystemLimits.AGENT_MAX_STEPS }.text)
        assertTrue(rows.none { it.dirty || it.error != null })
    }

    @Test
    fun `a valid edit clears the error and marks the row dirty`() {
        val rows = systemLimitRows(ShopSettings())

        val edited = rows.withEditedText(SystemLimits.AGENT_MAX_STEPS.id, "8")

        val row = edited.single { it.spec == SystemLimits.AGENT_MAX_STEPS }
        assertEquals("8", row.text)
        assertNull(row.error)
        assertTrue(row.dirty)
    }

    @Test
    fun `an invalid edit keeps the text and sets a persian error`() {
        val rows = systemLimitRows(ShopSettings())

        val edited = rows.withEditedText(SystemLimits.AGENT_MAX_STEPS.id, "999")

        val row = edited.single { it.spec == SystemLimits.AGENT_MAX_STEPS }
        assertEquals("999", row.text)
        assertNotNull(row.error)
        assertTrue(Regex("[\u0600-\u06FF]").containsMatchIn(row.error!!))
    }

    @Test
    fun `ui canSave requires a dirty valid row and no error`() {
        val rows = systemLimitRows(ShopSettings())
        assertFalse(SystemSettingsUi(rows).canSave)

        assertTrue(SystemSettingsUi(rows.withEditedText(SystemLimits.AGENT_MAX_STEPS.id, "8")).canSave)
        assertFalse(SystemSettingsUi(rows.withEditedText(SystemLimits.AGENT_MAX_STEPS.id, "999")).canSave)
    }

    @Test
    fun `pendingValues returns only valid changed rows`() {
        val stored = ShopSettings()
        val rows = systemLimitRows(stored)
            .withEditedText(SystemLimits.AGENT_MAX_STEPS.id, "8")
            .withEditedText(SystemLimits.MCP_MAX_PAGES.id, "5")
            .withEditedText(SystemLimits.MEMORY_MAX_BYTES.id, "1") // below the minimum
            .withEditedText(SystemLimits.HTTP_FETCH_MAX_BYTES.id, SystemLimits.HTTP_FETCH_MAX_BYTES.default.toString())

        val pending = rows.pendingValues(stored)

        assertEquals(
            listOf(SystemLimits.AGENT_MAX_STEPS to 8L, SystemLimits.MCP_MAX_PAGES to 5L),
            pending,
        )
    }

    @Test
    fun `reloadedFrom refreshes text from the stored value and clears the flags`() {
        val stored = ShopSettings().withSystemValue(SystemLimits.AGENT_MAX_STEPS, 7)
        val rows = systemLimitRows(ShopSettings())
            .withEditedText(SystemLimits.AGENT_MAX_STEPS.id, "8")

        val reloaded = rows.reloadedFrom(stored)

        val row = reloaded.single { it.spec == SystemLimits.AGENT_MAX_STEPS }
        assertEquals("7", row.text)
        assertFalse(row.dirty)
        assertNull(row.error)
    }

    @Test
    fun `groups follow the catalogue order and keep every row`() {
        val ui = SystemSettingsUi(systemLimitRows(ShopSettings()))

        assertEquals(SystemLimits.all.size, ui.groups.sumOf { it.second.size })
        val order = ui.groups.flatMap { group -> group.second.map { row -> SystemLimits.all.indexOf(row.spec) } }
        assertEquals(order.sorted(), order)
    }
}
