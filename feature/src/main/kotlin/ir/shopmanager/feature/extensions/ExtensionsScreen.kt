package ir.shopmanager.feature.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.agent.plugin.InstalledPlugin
import ir.shopmanager.agent.plugin.PluginManifest
import ir.shopmanager.agent.plugin.PluginRegistry
import ir.shopmanager.agent.skill.Skill
import ir.shopmanager.agent.skill.SkillCatalog
import ir.shopmanager.agent.skill.SkillMeta

/**
 * Extension management: installed/available plugins and the skill catalog.
 *
 * Plugins run inside the app process with the permissions listed on their card;
 * nothing is downloaded at runtime, so "install" only registers what already
 * ships with the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionsScreen(registry: PluginRegistry, skills: SkillCatalog) {
    val vm: ExtensionsViewModel = viewModel { ExtensionsViewModel(registry, skills) }
    val ui by vm.ui.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    // Kept separate from ui.messageIsError so a later action cannot recolor a
    // snackbar that is still on screen.
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(ui.message) {
        val message = ui.message ?: return@LaunchedEffect
        error = ui.messageIsError
        snackbar.showSnackbar(message)
        vm.dismissMessage()
    }

    // One confirmation dialog at a time; ids are unique across plugins and skills.
    var installTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var uninstallTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteSkillTarget by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = if (error) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        SnackbarDefaults.color
                    },
                    contentColor = if (error) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        SnackbarDefaults.contentColor
                    },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "about") { AboutCard() }

            if (!ui.loaded) {
                item(key = "loading") {
                    Row(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                return@LazyColumn
            }

            // ---- plugins ----
            item(key = "plugins-title") { SectionTitle("افزونه‌ها") }

            if (ui.plugins.isEmpty() && ui.available.isEmpty()) {
                item(key = "plugins-empty") {
                    EmptyCard(
                        title = "افزونه‌ای در دسترس نیست",
                        detail = "افزونه‌ها قابلیت‌های اضافه (ابزار، سرویس مدل یا مهارت) را بدون تغییر هسته اضافه می‌کنند.",
                    )
                }
            }

            if (ui.plugins.isNotEmpty()) {
                item(key = "plugins-installed-title") { SubTitle("نصب‌شده") }
                items(ui.plugins, key = { "installed-${it.manifest.id}" }) { plugin ->
                    InstalledPluginCard(
                        plugin = plugin,
                        busy = plugin.manifest.id in ui.busy,
                        onToggle = { enabled ->
                            if (enabled) vm.enable(plugin.manifest.id) else vm.disable(plugin.manifest.id)
                        },
                        onUninstall = { uninstallTarget = plugin.manifest.id },
                    )
                }
            }

            if (ui.available.isNotEmpty()) {
                item(key = "plugins-available-title") { SubTitle("قابل نصب") }
                items(ui.available, key = { "available-${it.id}" }) { manifest ->
                    AvailablePluginCard(
                        manifest = manifest,
                        busy = manifest.id in ui.busy,
                        onInstall = { installTarget = manifest.id },
                    )
                }
            }

            item(key = "plugins-divider") { HorizontalDivider() }

            // ---- skills ----
            item(key = "skills-title") { SectionTitle("مهارت‌ها (Skills)") }
            item(key = "skills-hint") {
                Text(
                    "مهارت یک دستورالعمل آماده است که دستیار در صورت نیاز آن را می‌خواند. متن مهارت‌های همراه اپ را می‌توانی ویرایش کنی؛ ویرایش یک مهارت داخلی نسخهٔ اصلی را تا «بازگردانی پیش‌فرض» جایگزین می‌کند. مهارت‌های غیرساخته‌شده هم قابل حذف‌اند.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (ui.skills.isEmpty()) {
                item(key = "skills-empty") {
                    EmptyCard(
                        title = "مهارتی ثبت نشده",
                        detail = "مهارت‌های همراه اپ یا افزونه‌های نصب‌شده این‌جا فهرست می‌شوند.",
                    )
                }
            }

            items(ui.skills, key = { "skill-${it.id}" }) { skill ->
                SkillCard(
                    skill = skill,
                    builtin = skill.id in ui.builtinSkillIds,
                    overridden = skill.id in ui.overriddenSkillIds,
                    busy = skill.id in ui.busy,
                    onShow = { vm.loadSkill(skill.id) },
                    onEdit = { vm.editSkill(skill.id) },
                    onReset = { vm.resetSkill(skill.id) },
                    onDelete = { deleteSkillTarget = skill.id },
                )
            }
        }
    }

    installTarget?.let { id ->
        val manifest = ui.available.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { installTarget = null },
            title = { Text("نصب افزونه") },
            text = {
                Text(
                    "افزونه «${manifest?.name ?: id}» نصب شود؟ این افزونه داخل اپ اجرا می‌شود و فقط دسترسی‌هایی را دارد که در کارت آن فهرست شده‌اند.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    installTarget = null
                    vm.install(id)
                }) { Text("نصب") }
            },
            dismissButton = {
                TextButton(onClick = { installTarget = null }) { Text("انصراف") }
            },
        )
    }

    uninstallTarget?.let { id ->
        val plugin = ui.plugins.firstOrNull { it.manifest.id == id }
        AlertDialog(
            onDismissRequest = { uninstallTarget = null },
            title = { Text("حذف افزونه") },
            text = {
                Text("افزونه «${plugin?.manifest?.name ?: id}» حذف شود؟ ابزارها و مهارت‌های آن دیگر در دسترس نخواهند بود.")
            },
            confirmButton = {
                TextButton(onClick = {
                    uninstallTarget = null
                    vm.uninstall(id)
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { uninstallTarget = null }) { Text("انصراف") }
            },
        )
    }

    deleteSkillTarget?.let { id ->
        val skill = ui.skills.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { deleteSkillTarget = null },
            title = { Text("حذف مهارت") },
            text = { Text("مهارت «${skill?.name ?: id}» حذف شود؟ این کار قابل بازگشت نیست.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteSkillTarget = null
                    vm.deleteSkill(id)
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteSkillTarget = null }) { Text("انصراف") }
            },
        )
    }

    ui.skillDialog?.let { dialog ->
        SkillInstructionsDialog(dialog = dialog, onDismiss = vm::dismissSkillDialog)
    }

    ui.skillEditor?.let { editor ->
        SkillEditDialog(
            editor = editor,
            onSave = vm::saveSkill,
            onDismiss = vm::dismissSkillEditor,
        )
    }
}

@Composable
private fun AboutCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("افزونه‌ها و مهارت‌ها", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "افزونه‌ها داخل خود اپ اجرا می‌شوند و هر کدام فقط دسترسی‌های صریحی را که تأیید می‌کنی دارند. هیچ کدی از اینترنت دانلود نمی‌شود؛ نصب فقط چیزی را که همراه اپ است فعال می‌کند.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun InstalledPluginCard(
    plugin: InstalledPlugin,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
    val manifest = plugin.manifest
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(manifest.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (manifest.description.isNotBlank()) {
                        Text(
                            manifest.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(checked = plugin.enabled, onCheckedChange = onToggle, enabled = !busy)
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetaText("نسخه ${manifest.version}")
                if (manifest.author.isNotBlank()) MetaText("سازنده: ${manifest.author}")
                MetaText(if (plugin.enabled) "فعال" else "غیرفعال")
            }
            PermissionChips(manifest.permissions)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onUninstall, enabled = !busy) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(6.dp))
                    Text("حذف")
                }
                if (busy) CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun AvailablePluginCard(
    manifest: PluginManifest,
    busy: Boolean,
    onInstall: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(manifest.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (manifest.description.isNotBlank()) {
                Text(
                    manifest.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetaText("نسخه ${manifest.version}")
                if (manifest.author.isNotBlank()) MetaText("سازنده: ${manifest.author}")
            }
            PermissionChips(manifest.permissions)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onInstall, enabled = !busy) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("نصب")
                }
                if (busy) CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillCard(
    skill: SkillMeta,
    builtin: Boolean,
    overridden: Boolean,
    busy: Boolean,
    onShow: () -> Unit,
    onEdit: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(skill.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (skill.description.isNotBlank()) {
                        Text(
                            skill.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (builtin) {
                    Text(
                        if (overridden) "همراه اپ · ویرایش‌شده" else "همراه اپ",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (overridden) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TagChips(skill.tags)
            Spacer(Modifier.height(8.dp))
            // FlowRow so the long Persian labels («بازگردانی پیش‌فرض») wrap instead of clipping.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(onClick = onShow, enabled = !busy) { Text("نمایش متن") }
                OutlinedButton(onClick = onEdit, enabled = !busy) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("ویرایش")
                }
                if (builtin) {
                    if (overridden) {
                        OutlinedButton(onClick = onReset, enabled = !busy) { Text("بازگردانی پیش‌فرض") }
                    }
                } else {
                    OutlinedButton(onClick = onDelete, enabled = !busy) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("حذف")
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/**
 * Edits the guidance text of one skill. Id and name are shown read-only so a built-in keeps its
 * stable identity; for a built-in the note explains that the edit overrides the shipped text.
 */
@Composable
private fun SkillEditDialog(editor: SkillEditor, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember(editor.id) { mutableStateOf(editor.instructions) }
    val tooLong = text.length > Skill.MAX_INSTRUCTION_CHARS

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ویرایش مهارت: ${editor.name}") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (editor.builtin) {
                    Text(
                        "این مهارت همراه اپ نصب شده است. با ذخیره، نسخهٔ ویرایش‌شده جای نسخهٔ اصلی را می‌گیرد و تا «بازگردانی پیش‌فرض» استفاده می‌شود. شناسه و نام ثابت می‌مانند.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                    label = { Text("متن راهنما") },
                    isError = tooLong,
                    supportingText = {
                        Text(
                            "${text.length} از ${Skill.MAX_INSTRUCTION_CHARS} نویسه" +
                                if (tooLong) "؛ متن بیش از حد بلند است." else "",
                        )
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank() && !tooLong) { Text("ذخیره") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("انصراف") }
        },
    )
}

@Composable
private fun SkillInstructionsDialog(dialog: SkillInstructions, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(dialog.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialog.name) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(dialog.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(dialog.text))
                copied = true
            }) { Text(if (copied) "کپی شد ✓" else "کپی متن") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("بستن") }
        },
    )
}

@Composable
private fun PermissionChips(permissions: Iterable<String>) {
    ChipRow(permissions)
}

@Composable
private fun TagChips(tags: Iterable<String>) {
    ChipRow(tags)
}

/** Read-only chips (permissions, tags) that wrap in RTL like the settings screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(labels: Iterable<String>) {
    val list = labels.toList()
    if (list.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        list.forEach { label ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}

@Composable
private fun SubTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MetaText(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun EmptyCard(title: String, detail: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
