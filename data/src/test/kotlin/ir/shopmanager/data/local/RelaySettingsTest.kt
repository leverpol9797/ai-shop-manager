package ir.shopmanager.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The relay switch: the URL is kept while the relay is off, so the effective relay is blank
 * (the provider host is used) but the address survives for turning it back on.
 */
class RelaySettingsTest {

    @Test
    fun `enabled relay is the trimmed url`() {
        assertEquals("https://worker.example", effectiveRelayUrl(" https://worker.example ", true))
    }

    @Test
    fun `disabled relay is blank and keeps the stored url untouched`() {
        val settings = ShopSettings(relayUrl = "https://worker.example", relayEnabled = false)
        assertEquals("", effectiveRelayUrl(settings.relayUrl, settings.relayEnabled))
        // The address itself is never cleared by the switch.
        assertEquals("https://worker.example", settings.relayUrl)
    }

    @Test
    fun `no url means no relay even when enabled`() {
        assertEquals("", effectiveRelayUrl("", true))
        assertEquals("", effectiveRelayUrl("   ", true))
    }

    @Test
    fun `relay enabled defaults to true so a saved url keeps working`() {
        // A user who saved a relay before the switch existed keeps routing through it.
        assertTrue(ShopSettings(relayUrl = "https://worker.example").relayEnabled)
        assertTrue(ShopSettings().relayEnabled)
    }

    @Test
    fun `the switch is only usable with a saved url`() {
        assertFalse(relaySwitchAllowed(""))
        assertFalse(relaySwitchAllowed("   "))
        assertTrue(relaySwitchAllowed("https://worker.example"))
    }
}
