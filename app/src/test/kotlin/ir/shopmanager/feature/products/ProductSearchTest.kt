package ir.shopmanager.feature.products

import org.junit.Assert.assertEquals
import org.junit.Test

class ProductSearchTest {

    @Test
    fun `blank query clears results`() {
        assertEquals(ProductSearch.Action.Clear, ProductSearch.actionFor("", "phone"))
        assertEquals(ProductSearch.Action.Clear, ProductSearch.actionFor("   ", "phone"))
    }

    @Test
    fun `single character is too short`() {
        assertEquals(ProductSearch.Action.TooShort, ProductSearch.actionFor("p", ""))
        assertEquals(ProductSearch.Action.TooShort, ProductSearch.actionFor("  p  ", "phone"))
    }

    @Test
    fun `query already searched is unchanged`() {
        assertEquals(ProductSearch.Action.Unchanged, ProductSearch.actionFor("phone", "phone"))
        assertEquals(ProductSearch.Action.Unchanged, ProductSearch.actionFor("  phone  ", "phone"))
    }

    @Test
    fun `new query asks for a search`() {
        assertEquals(ProductSearch.Action.Search, ProductSearch.actionFor("phone", ""))
        assertEquals(ProductSearch.Action.Search, ProductSearch.actionFor("phone case", "phone"))
    }

    @Test
    fun `normalize trims and collapses inner whitespace`() {
        assertEquals("phone case", ProductSearch.normalize("  phone   case "))
        assertEquals("", ProductSearch.normalize("   "))
        assertEquals("a b", ProductSearch.normalize("a\tb"))
    }

    @Test
    fun `comparison uses the normalized form`() {
        assertEquals(
            ProductSearch.Action.Unchanged,
            ProductSearch.actionFor("phone    case", ProductSearch.normalize(" phone case ")),
        )
    }
}
