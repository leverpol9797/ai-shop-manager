package ir.shopmanager.feature.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.LogLevel
import kotlinx.datetime.Instant

@Composable
fun LogsScreen(container: AppContainer) {
    val vm: LogsViewModel = viewModel { LogsViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val entries = LogsViewModel.filtered(ui)

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(selected = ui.levelFilter == null, onClick = { vm.setLevel(null) }, label = { Text("همه") })
            LogLevel.entries.forEach { level ->
                FilterChip(
                    selected = ui.levelFilter == level,
                    onClick = { vm.setLevel(level) },
                    label = { Text(level.labelFa) },
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = ui.search,
                onValueChange = vm::setSearch,
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("جستجو در پیام یا برچسب") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            )
            IconButton(onClick = {
                copy(context, vm.exportText())
                vm.markCopied()
                Toast.makeText(context, "در کلیپ‌بورد کپی شد", Toast.LENGTH_SHORT).show()
            }) { Icon(Icons.Filled.ContentCopy, contentDescription = "کپی همه") }
            IconButton(onClick = vm::clear) { Icon(Icons.Filled.Delete, contentDescription = "پاک کردن") }
        }
        Text(
            "${entries.size} رویداد · لاگ‌ها قبل از ذخیره پاک‌سازی می‌شوند (بدون کلید)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(entries, key = { it.id }) { entry ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                        .padding(10.dp)
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        "${JalaliDate.fromInstant(Instant.fromEpochMilliseconds(entry.timestamp))} · ${entry.level} · ${entry.tag}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.level == "E") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Text(entry.message, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("logs", text))
}
