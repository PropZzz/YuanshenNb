package app.shixu.feature.assistant

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.feature.capture.CaptureMedia
import kotlinx.coroutines.delay

@Composable
internal fun rememberAssistantMotionEnabled(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { enabled = ValueAnimator.areAnimatorsEnabled() }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return enabled
}

@Composable
internal fun AssistantMediaPreview(media: CaptureMedia, label: String, onRemove: (() -> Unit)? = null, enabled: Boolean = true) {
    val bitmap = remember(media.dataBase64) {
        if (media.kind == "image") {
            runCatching {
                val bytes = Base64.decode(media.dataBase64, Base64.DEFAULT)
                val options = BitmapFactory.Options().apply { inSampleSize = 8 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            }.getOrNull()
        } else {
            null
        }
    }
    LiquidGlassSurface(
        shape = RoundedCornerShape(14.dp),
        strong = false,
        elevation = 1.dp,
    ) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (bitmap != null) {
                Image(bitmap, contentDescription = label, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            } else {
                Icon(if (media.kind == "image") Icons.Outlined.Image else Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.secondary)
            }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                if (media.kind == "audio") Text(media.durationSeconds?.let { "${it} 秒语音" } ?: "语音 · 时长未记录", style = MaterialTheme.typography.bodySmall)
            }
            if (onRemove != null) IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Close, contentDescription = "移除$label") }
        }
    }
}

@Composable
internal fun AssistantRecordingIndicator(motion: Boolean) {
    var elapsed by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (elapsed < 60) { delay(1000); elapsed++ } }
    val alpha = if (motion) {
        val pulse = rememberInfiniteTransition(label = "录音指示")
        val value by pulse.animateFloat(1f, 0.4f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "录音状态")
        value
    } else 1f
    LiquidGlassSurface(
        shape = RoundedCornerShape(14.dp),
        strong = false,
        elevation = 2.dp,
        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.86f),
    ) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).alpha(alpha).clip(CircleShape).background(MaterialTheme.colorScheme.error))
            Text("正在录音 · 剩余 ${60 - elapsed} 秒", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
internal fun AssistantThinking(motion: Boolean) {
    val alpha = if (motion) {
        val pulse = rememberInfiniteTransition(label = "助手思考")
        val value by pulse.animateFloat(0.65f, 1f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "思考状态")
        value
    } else 1f
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        strong = false,
        elevation = 2.dp,
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp).alpha(alpha), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (motion) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.secondary)
            Text("助手正在整理建议…", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
