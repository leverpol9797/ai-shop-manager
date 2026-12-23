package ir.shopmanager.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import ir.shopmanager.AppContainer
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.feature.chat.ChatScreen
import ir.shopmanager.feature.customers.CustomersScreen
import ir.shopmanager.feature.dashboard.DashboardScreen
import ir.shopmanager.feature.inventory.InventoryScreen
import ir.shopmanager.feature.logs.LogsScreen
import ir.shopmanager.feature.invoice.InvoiceScreen
import ir.shopmanager.feature.mcp.McpServersScreen
import ir.shopmanager.feature.products.ProductsScreen
import ir.shopmanager.feature.extensions.ExtensionsScreen
import ir.shopmanager.feature.permissions.AgentPermissionsScreen
import ir.shopmanager.feature.providers.ProvidersScreen
import ir.shopmanager.feature.settings.SettingsScreen
import ir.shopmanager.feature.settings.SystemSettingsScreen
import kotlinx.coroutines.launch

enum class Dest(val route: String, val labelFa: String, val icon: ImageVector) {
    Dashboard("dashboard", "داشبورد", Icons.Filled.Dashboard),
    Products("products", "محصولات", Icons.Filled.ShoppingBag),
    Customers("customers", "مشتریان", Icons.Filled.People),
    Inventory("inventory", "استعلام موجودی", Icons.Filled.Inventory2),
    Chat("chat", "دستیار", Icons.AutoMirrored.Filled.Chat),
    Logs("logs", "لاگ", Icons.Filled.Terminal),
    Settings("settings", "تنظیمات", Icons.Filled.Settings),
}

/** Screens reached from inside another screen; no drawer entry. */
object Routes {
    const val INVOICE = "invoice/{orderId}"
    const val MCP = "mcp"
    const val PROVIDERS = "providers"
    const val EXTENSIONS = "extensions"
    const val PERMISSIONS = "permissions"
    const val SYSTEM = "system"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopNavHost(container: AppContainer, settings: ShopSettings) {
    val navController: NavHostController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val backStack by navController.currentBackStackEntryAsState()
    val current = Dest.entries.firstOrNull { it.route == backStack?.destination?.route } ?: Dest.Dashboard

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    text = "مدیر فروشگاه",
                    style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(20.dp),
                )
                Text(
                    text = settings.storeName.ifBlank { "فروشگاهی متصل نشده" },
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                Dest.entries.forEach { dest ->
                    NavigationDrawerItem(
                        label = { Text(dest.labelFa) },
                        selected = dest == current,
                        onClick = {
                            scope.launch { drawerState.close() }
                            navController.navigate(dest.route) {
                                popUpTo(navController.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(dest.icon, contentDescription = null) },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(current.labelFa) },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "منو")
                        }
                    },
                )
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = Dest.Dashboard.route,
                modifier = Modifier.padding(padding),
            ) {
                composable(Dest.Dashboard.route) {
                    DashboardScreen(
                        container,
                        settings,
                        onInvoice = { order -> navController.navigate("invoice/${order.id}") },
                        onOpenSettings = { navController.navigate(Dest.Settings.route) },
                        onOpenInventory = { navController.navigate(Dest.Inventory.route) },
                        onOpenProducts = { navController.navigate(Dest.Products.route) },
                        onOpenChat = { navController.navigate(Dest.Chat.route) },
                    )
                }
                composable(Dest.Products.route) { ProductsScreen(container, settings) }
                composable(Dest.Customers.route) { CustomersScreen(container, settings) }
                composable(Dest.Inventory.route) { InventoryScreen(container, settings) }
                composable(Dest.Chat.route) { ChatScreen(container, settings) }
                composable(Dest.Logs.route) { LogsScreen(container) }
                composable(Dest.Settings.route) {
                    SettingsScreen(
                        container,
                        settings,
                        onOpenMcp = { navController.navigate(Routes.MCP) },
                        onOpenProviders = { navController.navigate(Routes.PROVIDERS) },
                        onOpenExtensions = { navController.navigate(Routes.EXTENSIONS) },
                        onOpenPermissions = { navController.navigate(Routes.PERMISSIONS) },
                        onOpenSystem = { navController.navigate(Routes.SYSTEM) },
                    )
                }
                composable(Routes.MCP) { McpServersScreen(container) }
                composable(Routes.PROVIDERS) { ProvidersScreen(container) }
                composable(Routes.EXTENSIONS) {
                    ExtensionsScreen(container.pluginRegistry, container.skillCatalog)
                }
                composable(Routes.PERMISSIONS) { AgentPermissionsScreen(container) }
                composable(Routes.SYSTEM) {
                    SystemSettingsScreen(
                        container = container,
                        settings = settings,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(
                    Routes.INVOICE,
                    arguments = listOf(androidx.navigation.navArgument("orderId") { type = androidx.navigation.NavType.LongType }),
                ) { entry ->
                    val orderId = entry.arguments?.getLong("orderId") ?: 0L
                    InvoiceScreen(
                        container = container,
                        orderId = orderId,
                        currency = settings.currency,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
