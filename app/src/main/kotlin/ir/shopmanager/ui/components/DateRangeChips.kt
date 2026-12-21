package ir.shopmanager.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private val RangeOptions = listOf(
    0 to "همه",
    1 to "۱ روز",
    7 to "۷ روز",
    30 to "۳۰ روز",
    90 to "۹۰ روز",
)

/**
 * Row of range filter chips for the dashboard: 1/7/30/90 روز and 0 = همه.
 * RTL friendly (Row follows layout direction) and horizontally scrollable on
 * narrow screens.
 */
@Composable
fun DateRangeChips(selectedDays: Int, onSelect: (days: Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RangeOptions.forEach { (days, label) ->
            FilterChip(
                selected = selectedDays == days,
                onClick = { onSelect(days) },
                label = { Text(label) },
            )
        }
    }
}
