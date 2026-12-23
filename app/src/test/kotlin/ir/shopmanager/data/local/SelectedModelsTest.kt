package ir.shopmanager.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

/** JSON round trip of the per-profile selected models (empty list = all models). */
class SelectedModelsTest {

    @Test
    fun `round trip keeps order and dedupes`() {
        val encoded = encodeModelIds(listOf("gpt-4o", "gpt-4o-mini", "gpt-4o"))
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), decodeModelIds(encoded))
    }

    @Test
    fun `normalize trims and drops blanks`() {
        assertEquals(
            listOf("a", "b"),
            normalizeModelIds(listOf("  a ", "", "b", "   ", "a")),
        )
    }

    @Test
    fun `empty and missing values decode to all models`() {
        assertEquals(emptyList<String>(), decodeModelIds(null))
        assertEquals(emptyList<String>(), decodeModelIds(""))
        assertEquals(emptyList<String>(), decodeModelIds("[]"))
    }

    @Test
    fun `corrupted json decodes to all models instead of throwing`() {
        assertEquals(emptyList<String>(), decodeModelIds("not json"))
        assertEquals(emptyList<String>(), decodeModelIds("""{"a":1}"""))
        assertEquals(emptyList<String>(), decodeModelIds("[1,2]"))
    }

    @Test
    fun `decode also normalizes stored entries`() {
        assertEquals(listOf("m1", "m2"), decodeModelIds("""[" m1 ","","m2","m1"]"""))
    }

    @Test
    fun `persian model ids survive the round trip`() {
        val models = listOf("مدل-سریع", "مدل-دقیق")
        assertEquals(models, decodeModelIds(encodeModelIds(models)))
    }
}
