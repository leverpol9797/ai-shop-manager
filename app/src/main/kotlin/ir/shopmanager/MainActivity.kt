package ir.shopmanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.nav.ShopNavHost
import ir.shopmanager.ui.theme.ShopManagerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as ShopApp).container
        setContent {
            val settings by container.settingsRepository.settings
                .collectAsStateWithLifecycle(initialValue = ShopSettings())
            ShopManagerTheme(darkTheme = settings.darkTheme) {
                ShopNavHost(container = container, settings = settings)
            }
        }
    }
}
