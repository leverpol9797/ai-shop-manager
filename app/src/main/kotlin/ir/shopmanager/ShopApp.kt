package ir.shopmanager

import kotlinx.coroutines.launch

/** Android entry point: builds the composition root once and restores the plugins. */
class ShopApp : android.app.Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Static plugin discovery: compiled-in extensions, no code is loaded from disk or network.
        container.pluginDiscovery.registerAll()
        container.appScope.launch { container.pluginDiscovery.restore() }
    }
}
