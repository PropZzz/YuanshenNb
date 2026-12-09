package app.shixu.feature.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import java.time.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantDateTimePicker(initial: OffsetDateTime, zone: ZoneId, title: String, onDismiss: () -> Unit, onSelected: (OffsetDateTime) -> Unit) {
    val glass = LocalShixuGlassTokens.current
    val projected = initial.atZoneSameInstant(zone)
    val dateState = rememberDatePickerState(initialSelectedDateMillis = projected.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    val timeState = rememberTimePickerState(projected.hour, projected.minute, is24Hour = true)
    var selectedDay by remember { mutableStateOf(projected.toLocalDate()) }
    var showTime by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val pickerColors = DatePickerDefaults.colors(containerColor = glass.sheetBackground)
    if (!showTime) DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        colors = pickerColors,
        confirmButton = { TextButton(onClick = { dateState.selectedDateMillis?.let { selectedDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate(); showTime = true } }) { Text("下一步：选择时间") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) {
        DatePicker(dateState, colors = pickerColors, title = { Text(title, Modifier.padding(16.dp)) })
    }
    else GlacierAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$title · ${selectedDay.monthValue}月${selectedDay.dayOfMonth}日") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { TimePicker(timeState); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = {
            TextButton(onClick = {
                val selected = AssistantTimeFormatter.editSelection(initial, selectedDay, LocalTime.of(timeState.hour, timeState.minute), zone)
                if (selected == null) error = "此时间不存在，请选择其他时间" else onSelected(selected)
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = { showTime = false }) { Text("返回日期") } },
    )
}
