package app.shixu.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.ui.components.*

@Composable
internal fun SettingsIdentityCard(
    displayName: String,
    email: String,
    timezone: String,
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    editor: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    WorkbenchCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LiquidGlassOrb(
                    onToggle,
                    "个人资料",
                    size = 52.dp,
                    containerColor = colors.primaryContainer,
                    contentColor = colors.primary,
                ) {
                    Text(
                        displayName.trim().take(1).ifEmpty { "时" },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        displayName.ifBlank { "时序用户" },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOf(email, timezone).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = onToggle) { Text(if (expanded) "收起" else "编辑") }
            }
            WorkbenchSegments(
                listOf(
                    ThemeMode.system to "跟随系统",
                    ThemeMode.light to "浅色模式",
                    ThemeMode.dark to "深色模式",
                ),
                theme,
                onTheme,
            )
            if (expanded) {
                HairlineDivider()
                editor()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsFocusPreferenceCard(
    autoStart: Boolean,
    leadMinutes: Long,
    loaded: Boolean,
    saving: Boolean,
    error: String?,
    onSave: (Boolean, Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val enabled = loaded && !saving
    WorkbenchCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "专注与提醒偏好",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("日程到点自动开始专注", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "恢复缓冲除外，会议可一键跳过",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(autoStart, { onSave(it, leadMinutes) }, enabled = enabled)
            }
            HairlineDivider()
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "提前提示时长",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(.75f),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1.9f),
                ) {
                    (listOf(3L, 5L, 10L, 15L) +
                            listOf(leadMinutes).filter { it !in listOf(3L, 5L, 10L, 15L) })
                        .forEach { minutes ->
                            GlacierChoicePill(
                                "${minutes}分",
                                leadMinutes == minutes,
                                { onSave(autoStart, minutes) },
                                enabled = enabled,
                            )
                        }
                }
            }
            error?.let {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        null,
                        Modifier.size(16.dp),
                        tint = colors.error,
                    )
                    Text(it, color = colors.error, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (!loaded)
                Text(
                    "尚未读取云端偏好，联网后可保存",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
        }
    }
}
