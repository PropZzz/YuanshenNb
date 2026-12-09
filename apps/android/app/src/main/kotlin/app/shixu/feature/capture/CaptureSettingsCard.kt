package app.shixu.feature.capture

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.shixu.core.ui.components.LiquidGlassSurface

@Composable
fun CaptureSettingsCard(embedded: Boolean = false) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(OverlayPermissionHelper.canDraw(context)) }
    var enabled by remember { mutableStateOf(OverlayPermissionHelper.enabled(context) && allowed) }
    var error by remember { mutableStateOf<String?>(null) }
    fun enableOverlay() {
        allowed = OverlayPermissionHelper.canDraw(context)
        if (!allowed) {
            error = "请先在系统设置中开启悬浮窗权限"
            return
        }
        try {
            OverlayPermissionHelper.setEnabled(context, true)
            ContextCompat.startForegroundService(context, Intent(context, QuickCaptureOverlayService::class.java))
            enabled = true
            error = null
        } catch (_: RuntimeException) {
            OverlayPermissionHelper.setEnabled(context, false)
            enabled = false
            error = "暂时无法开启悬浮球，请检查系统权限"
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { enableOverlay() }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allowed = OverlayPermissionHelper.canDraw(context)
                enabled = OverlayPermissionHelper.enabled(context) && allowed
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val content: @Composable () -> Unit = {
        Column(
            modifier = if (embedded) Modifier.fillMaxWidth() else Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("全局快捷悬浮球", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(
                    checked = enabled,
                    onCheckedChange = { checked ->
                        if (checked) {
                            if (OverlayPermissionHelper.canDraw(context)) enableOverlay()
                            else runCatching { permission.launch(OverlayPermissionHelper.settingsIntent(context)) }
                                .onFailure { error = "无法打开系统授权页，请在系统设置授予悬浮窗权限。" }
                        } else {
                            OverlayPermissionHelper.setEnabled(context, false)
                            context.stopService(Intent(context, QuickCaptureOverlayService::class.java))
                            enabled = false
                        }
                    },
                )
            }
            Text(
                text = if (enabled) {
                    "已开启，可在其他应用随时呼出"
                } else {
                    "开启后可在桌面或任意应用快速记日程"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(
                onClick = { context.startActivity(Intent(context, QuickCaptureActivity::class.java)) },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("打开快捷录入")
            }
        }
    }
    if (embedded) {
        content()
    } else {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            strong = false,
            elevation = 3.dp,
        ) {
            content()
        }
    }
}
