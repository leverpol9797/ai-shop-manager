package ir.shopmanager.feature.permissions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.ShopApp
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.profile.AgentProfile

/** Width of one ✓/✗ column, shared by the header and every tool row so they stay aligned. */
private val CheckColumn: Dp = 88.dp

/**
 * Shows exactly which tool each agent profile may use.
 *
 * The matrix is read from [AgentPermissionsViewModel], which derives it from
 * [AgentProfile.allows] on sample tools, so this screen never keeps its own permission list.
 * The callback is only wiring (the route and the settings entry live in the nav host).
 */
@Composable
fun AgentPermissionsScreen(onOpenSettings: () -> Unit = {}) {
    // The route passes only the callback, so the composition root is resolved from the Application.
    val context = LocalContext.current
    val container = (context.applicationContext as ShopApp).container
    val vm: AgentPermissionsViewModel = viewModel {
        AgentPermissionsViewModel(container.settingsRepository, container.database.auditDao())
    }
    val ui by vm.ui.collectAsStateWithLifecycle()

    val allowedCount = ui.rows.sumOf { row ->
        row.tools.count { if (ui.profile == AgentProfile.Developer) it.developerAllowed else it.consumerAllowed }
    }
    val totalCount = ui.rows.sumOf { it.tools.size }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    Text("مجوز ابزارها", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "هر نقش فقط ابزارهای مجاز خودش را می‌بیند؛ فیلتر در زمان ساخت فهرست ابزار اعمال می‌شود، نه فقط در این صفحه.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AgentProfile.entries.forEach { profile ->
                        ProfileCard(
                            profile = profile,
                            selected = ui.profile == profile,
                            onClick = { vm.setProfile(profile.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (ui.profile == AgentProfile.Developer) {
                item { DeveloperWarning() }
            }

            item {
                Text(
                    "در نقش «${shortLabel(ui.profile)}» $allowedCount ابزار از $totalCount ابزار نمونه مجاز است.",
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            item { MatrixHeader() }

            items(ui.rows, key = { it.family }) { row ->
                FamilyCard(row)
            }

            item { SecurityNote() }

            item {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Settings, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("باز کردن تنظیمات")
                }
            }
        }
    }
}

/** One selectable role card; the active role is highlighted with a border and a container color. */
@Composable
private fun ProfileCard(
    profile: AgentProfile,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(
                shortLabel(profile),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                if (profile == AgentProfile.Consumer) "فروشگاه و ابزارهای عمومی" else "همهٔ ابزارها، با تأیید عملیات حساس",
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selected) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "نقش فعال",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** Shown only for the Developer role, because that role unlocks terminal, workspace, patch and web tools. */
@Composable
private fun DeveloperWarning() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    "حالت توسعه‌دهنده فعال است",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    "ترمینال، نوشتن در فضای کاری، Patch و ابزارهای وب در دسترس‌اند. این نقش را فقط وقتی روشن کن که واقعاً به آن نیاز داری.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

/** Column titles for the matrix; the fixed widths match [ToolRow]. */
@Composable
private fun MatrixHeader() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("ابزار", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Text(
            "مصرف‌کننده",
            modifier = Modifier.width(CheckColumn),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            "توسعه‌دهنده",
            modifier = Modifier.width(CheckColumn),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * One family with its sample tools. A family is marked «کامل» only when every sample tool is
 * allowed for the selected role; mixed families (e.g. Low read + High write) stay «محدود».
 */
@Composable
private fun FamilyCard(row: PermissionRow) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.family,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (row.selectedAllowed) "کامل" else "محدود",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (row.selectedAllowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            row.tools.forEach { tool -> ToolRow(tool) }
        }
    }
}

/** One sample tool with its risk and one ✓/✗ per profile. */
@Composable
private fun ToolRow(tool: ToolAccess) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                tool.name,
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                riskLabel(tool.risk),
                style = MaterialTheme.typography.labelSmall,
                color = riskColor(tool.risk),
            )
        }
        AccessMark(allowed = tool.consumerAllowed)
        AccessMark(allowed = tool.developerAllowed)
    }
}

@Composable
private fun AccessMark(allowed: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.width(CheckColumn), contentAlignment = Alignment.Center) {
        if (allowed) {
            Icon(
                Icons.Filled.Check,
                contentDescription = "مجاز",
                tint = MaterialTheme.colorScheme.primary,
            )
        } else {
            Icon(
                Icons.Filled.Close,
                contentDescription = "غیرمجاز",
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Clarifies that a ✓ is permission to be offered the tool, not permission to run it silently. */
@Composable
private fun SecurityNote() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("یادآوری امنیتی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "✓ یعنی ابزار به مدل پیشنهاد می‌شود، نه اینکه بی‌صدا اجرا شود. ابزارهای High و Critical حتی برای توسعه‌دهنده هم قبل از هر اجرا تأیید صریح کاربر می‌خواهند و در گزارش رویدادها ثبت می‌شوند.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "مصرف‌کننده همهٔ ابزارهای کم‌خطر (Low) و همهٔ ابزارهای خانواده‌های فروشگاه (محصول، سفارش، انبار، گزارش) و عمومی/JSON را دارد؛ ابزارهای متوسط‌به‌بالا از بقیهٔ خانواده‌ها برایش بسته است.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun shortLabel(profile: AgentProfile): String = when (profile) {
    AgentProfile.Consumer -> "مصرف‌کننده"
    AgentProfile.Developer -> "توسعه‌دهنده"
}

private fun riskLabel(risk: RiskLevel): String = when (risk) {
    RiskLevel.Low -> "ریسک: کم"
    RiskLevel.Medium -> "ریسک: متوسط"
    RiskLevel.High -> "ریسک: زیاد"
    RiskLevel.Critical -> "ریسک: بحرانی"
}

@Composable
private fun riskColor(risk: RiskLevel): Color = when (risk) {
    RiskLevel.Low -> MaterialTheme.colorScheme.primary
    RiskLevel.Medium -> MaterialTheme.colorScheme.tertiary
    RiskLevel.High, RiskLevel.Critical -> MaterialTheme.colorScheme.error
}
