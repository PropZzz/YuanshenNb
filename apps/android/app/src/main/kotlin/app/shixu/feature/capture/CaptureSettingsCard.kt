package app.shixu.feature.capture

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.shixu.core.ui.components.WorkbenchCard

@Composable
fun CaptureSettingsCard() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(OverlayPermissionHelper.canDraw(context)) }
    var enabled by remember { mutableStateOf(OverlayPermissionHelper.enabled(context) && allowed) }
    var error by remember { mutableStateOf<String?>(null) }
    fun enableOverlay() {
        allowed = OverlayPermissionHelper.canDraw(context)
        if (!allowed) { error = "尚未授予悬浮窗权限；仍可使用快捷磁贴或系统分享。"; return }
        try {
            OverlayPermissionHelper.setEnabled(context, true)
            ContextCompat.startForegroundService(context, Intent(context, QuickCaptureOverlayService::class.java))
            enabled = true
            error = null
        } catch (_: RuntimeException) { OverlayPermissionHelper.setEnabled(context, false); enabled = false; error = "系统限制了悬浮窗，请使用快捷磁贴或系统分享。" }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { enableOverlay() }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) {
            allowed = OverlayPermissionHelper.canDraw(context)
            enabled = OverlayPermissionHelper.enabled(context) && allowed
        } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    WorkbenchCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("全局快捷悬浮球", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(enabled, { checked ->
                    if (checked) {
                        if (OverlayPermissionHelper.canDraw(context)) enableOverlay()
                        else runCatching { permission.launch(OverlayPermissionHelper.settingsIntent(context)) }.onFailure { error = "无法打开系统授权页，请在系统设置授予悬浮窗权限。" }
                    } else {
                        OverlayPermissionHelper.setEnabled(context, false)
                        context.stopService(Intent(context, QuickCaptureOverlayService::class.java))
                        enabled = false
                    }
                })
            }
            Text(if (allowed) "悬浮窗权限已授予。录音时会打开可见窗口，最长 60 秒。" else "需要系统悬浮窗权限。也可在下拉快捷设置添加“快捷录入”，或从相册、微信分享图片与文字。", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedButton(onClick = { context.startActivity(Intent(context, QuickCaptureActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) { Text("打开快捷录入") }
        }
    }
}
