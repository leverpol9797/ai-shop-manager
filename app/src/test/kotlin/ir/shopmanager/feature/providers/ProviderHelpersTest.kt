package ir.shopmanager.feature.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for the providers helpers: key masking, model filtering and bulk toggling. */
class ProviderHelpersTest {

    // --- maskKey ---

    @Test
    fun `maskKey shows only the last four characters`() {
        assertEquals("•••• 4f2a", maskKey("sk-live-1234f2a"))
    }

    @Test
    fun `maskKey hides a short key entirely`() {
        assertEquals("••••", maskKey("short"))
        assertEquals("••••", maskKey("12345678"))
    }

    @Test
    fun `maskKey never returns the full key`() {
        val key = "abcdefghij"
        val masked = maskKey(key)
        assertFalse(masked.contains(key))
        assertTrue(masked.endsWith("ghij"))
    }

    @Test
    fun `maskKey trims and handles empty input`() {
        assertEquals("", maskKey(""))
        assertEquals("", maskKey("   "))
        assertEquals("•••• wxyz", maskKey("  012345wxyz  "))
    }

    // --- filterModels ---

    @Test
    fun `filterModels is case insensitive and keeps order`() {
        val models = listOf("gpt-4o", "GPT-4o-mini", "claude-3")
        assertEquals(listOf("gpt-4o", "GPT-4o-mini"), filterModels(models, "gpt"))
        assertEquals(listOf("gpt-4o", "GPT-4o-mini"), filterModels(models, "GPT"))
    }

    @Test
    fun `filterModels returns all on blank query`() {
        val models = listOf("a", "b")
        assertEquals(models, filterModels(models, ""))
        assertEquals(models, filterModels(models, "   "))
    }

    @Test
    fun `filterModels returns empty when nothing matches`() {
        assertTrue(filterModels(listOf("gpt-4o", "o1"), "claude").isEmpty())
    }

    // --- toggleAll ---

    @Test
    fun `toggleAll selects every model when checked`() {
        val models = listOf("m1", "m2", "m3")
        assertEquals(setOf("m1", "m2", "m3"), toggleAll(models, true))
    }

    @Test
    fun `toggleAll clears the selection when unchecked`() {
        assertTrue(toggleAll(listOf("m1", "m2"), false).isEmpty())
    }

    // --- toggleModel ---

    @Test
    fun `toggleModel adds and removes a single model`() {
        val models = listOf("a", "b", "c")
        val added = toggleModel(models, setOf("a"), "b", checked = true)
        assertEquals(setOf("a", "b"), added)
        val removed = toggleModel(models, added, "a", checked = false)
        assertEquals(setOf("b"), removed)
    }

    @Test
    fun `toggleModel ignores names outside the model list`() {
        val selected = setOf("a")
        assertEquals(selected, toggleModel(listOf("a", "b"), selected, "ghost", checked = true))
    }

    // --- selectedCount ---

    @Test
    fun `selectedCount counts only names present in the model list`() {
        assertEquals(2, selectedCount(listOf("a", "b", "c"), setOf("b", "c", "z")))
        assertEquals(0, selectedCount(emptyList(), setOf("a")))
    }
}
