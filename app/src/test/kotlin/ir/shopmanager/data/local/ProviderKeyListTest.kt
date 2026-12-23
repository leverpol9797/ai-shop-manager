package ir.shopmanager.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Rules of the per-profile key list used for round-robin failover: keys are sanitized (RTL and
 * zero-width marks stripped, quotes removed), blanks dropped and duplicates collapsed in order.
 */
class ProviderKeyListTest {

    @Test
    fun `sanitizes blanks and duplicates keeping first occurrence order`() {
        assertEquals(
            listOf("sk-a", "sk-b"),
            ProviderProfileRepository.normalizeKeys(listOf(" sk-a ", "", "sk-b", "sk-a", "   ")),
        )
    }

    @Test
    fun `strips invisible characters and surrounding quotes`() {
        val dirty = "\u200F\"sk-abc\u200E\"\uFEFF"
        assertEquals(listOf("sk-abc"), ProviderProfileRepository.normalizeKeys(listOf(dirty)))
    }

    @Test
    fun `empty input stays empty`() {
        assertEquals(emptyList<String>(), ProviderProfileRepository.normalizeKeys(emptyList()))
        assertEquals(emptyList<String>(), ProviderProfileRepository.normalizeKeys(listOf("", "   ")))
    }

    @Test
    fun `numbered slots have a stable format`() {
        assertEquals("provider_api_key_7_0", ir.shopmanager.data.secure.SecretStore.keyOf(7, 0))
        assertEquals("provider_api_key_7_2", ir.shopmanager.data.secure.SecretStore.keyOf(7, 2))
    }
}
