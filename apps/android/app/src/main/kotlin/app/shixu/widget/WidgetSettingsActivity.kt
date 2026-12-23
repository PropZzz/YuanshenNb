package app.shixu.widget

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.shixu.R
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.ui.theme.ShixuTheme
import kotlinx.coroutines.*

internal val Kind.preview get() = when (this) {
    Kind.Overview -> R.layout.widget_preview_overview
    Kind.Today -> R.layout.widget_preview_today
    Kind.Spotlight -> R.layout.widget_spotlight
    Kind.Timeline -> R.layout.widget_preview_timeline
    Kind.Energy -> R.layout.widget_preview_energy
    Kind.Focus -> R.layout.widget_preview_focus
    Kind.Month -> R.layout.widget_preview_month
}

class WidgetSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShixuTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { WidgetSettings { finish() } }
            }
        }
    }
}

@Composable
private fun WidgetSettings(close: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { context.widgets() }
    var installed by remember { mutableStateOf(manager.installed()) }
    var current by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        installed = manager.installed()
        current = current?.takeIf { it in installed }
        onPauseOrDispose { }
    }
    val id = current
    if (id != null && id in installed) {
        androidx.activity.compose.BackHandler { current = null }
        EditWidget(id, installed.getValue(id), { current = null }) { value ->
            scope.launch {
                val result = runCatching { withContext(Dispatchers.IO) { manager.configure(id, value) } }
                if (result.isSuccess) current = null
                else Toast.makeText(context, "未能刷新，请重试", Toast.LENGTH_SHORT).show()
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("桌面小组件", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = close) { Text("返回") }
        }
        Text("长按手机桌面空白处，打开「小组件」或「窗口小工具」，找到「时序」，将卡片拖到桌面。返回这里可调整颜色和布局。")
        if (installed.isNotEmpty()) {
            Text("已添加", style = MaterialTheme.typography.titleMedium)
            installed.forEach { (key, kind) ->
                OutlinedButton(onClick = { current = key }, modifier = Modifier.fillMaxWidth()) {
                    Text("${kind.title}  #$key", Modifier.weight(1f))
                    Text("个性化设置")
                }
            }
        }
        Text("布局预览", style = MaterialTheme.typography.titleMedium)
        Text("点按放大查看示例。添加后显示当前账号的日程和数据。", style = MaterialTheme.typography.bodySmall)
        PreviewGallery()
    }
}

@Composable
private fun PreviewGallery() {
    var expanded by rememberSaveable { mutableStateOf<Kind?>(null) }
    val open: (Kind) -> Unit = { expanded = it }
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PreviewPair(Kind.Overview, Kind.Focus, open)
        PreviewTile(Kind.Spotlight, Modifier.fillMaxWidth(.75f).align(Alignment.CenterHorizontally), open)
        PreviewTile(Kind.Today, Modifier.fillMaxWidth(.75f).align(Alignment.CenterHorizontally), open)
        PreviewPair(Kind.Timeline, Kind.Month, open)
        PreviewPair(Kind.Energy, null, open)
    }
    expanded?.let { kind ->
        Dialog(onDismissRequest = { expanded = null }) {
            Surface(shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${kind.title}  ${kind.size}", Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { expanded = null }) { Text("关闭") }
                    }
                    SampleWidget(kind)
                }
            }
        }
    }
}

@Composable
private fun PreviewPair(first: Kind, second: Kind?, open: (Kind) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PreviewTile(first, Modifier.weight(1f), open)
        if (second != null) PreviewTile(second, Modifier.weight(1f), open)
        else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun PreviewTile(kind: Kind, modifier: Modifier, open: (Kind) -> Unit) {
    Column(modifier.clickable(onClickLabel = "放大预览") { open(kind) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        SampleWidget(kind)
        Text("${kind.title}  ${kind.size}", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SampleWidget(kind: Kind) {
    val frame = Modifier.fillMaxWidth().aspectRatio(if (kind == Kind.Today || kind == Kind.Spotlight) 1.5f else 1f)
    if (kind == Kind.Focus || kind == Kind.Energy) {
        // Measure at the original 2x2 size so zooming scales text and controls together.
        AndroidView(factory = { it.wellbeingPreview(kind) }, modifier = frame.layout { measurable, bounds ->
            val side = 164.dp.roundToPx()
            val child = measurable.measure(Constraints.fixed(side, side))
            val zoom = bounds.maxWidth.toFloat() / side
            layout(bounds.maxWidth, bounds.maxHeight) {
                child.placeWithLayer(0, 0) {
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    scaleX = zoom
                    scaleY = zoom
                }
            }
        })
    } else {
        AndroidView(factory = { android.view.LayoutInflater.from(it).inflate(kind.preview, null) },
            modifier = frame)
    }
}

@Composable
private fun EditWidget(id: Int, kind: Kind, cancel: () -> Unit, save: (Options) -> Unit) {
    val context = LocalContext.current
    var value by remember(id) { mutableStateOf(WidgetPrefs(context).read(id)) }
    val systemNight = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = value.theme == 2 || value.theme == 0 && systemNight
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${kind.title}  #$id", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = cancel) { Text("取消") }
            Button(onClick = { save(value) }) { Text("保存") }
        }
        val focus = kind == Kind.Focus
        val ink = if (dark || focus) Color(0xFFF4FBFA) else Color(0xFF102C2C)
        val palette = if (dark) listOf(0xFF2DD4BF, 0xFF7DD3FC, 0xFFC4B5FD) else listOf(0xFF0E4D4A, 0xFF036594, 0xFF6748A6)
        val tone = Color(palette[value.accent])
        val surface = if (dark) Color(0xFF132024) else Color.White
        val start = if (focus) Color((if (dark) listOf(0xFF123D3B, 0xFF153F57, 0xFF403258)
            else listOf(0xFF135955, 0xFF12618C, 0xFF7352A0))[value.accent]) else surface
        val end = if (focus) Color((if (dark) listOf(0xFF0A2426, 0xFF0C222F, 0xFF211930)
            else listOf(0xFF0A3333, 0xFF10364C, 0xFF392956))[value.accent]) else surface
        val opacity = value.opacity / 100f
        Column(Modifier.fillMaxWidth().background(if (dark) Color(0xFF223737) else Color(0xFFC7DEDA), RoundedCornerShape(22.dp)).padding(8.dp)
            .background(Brush.linearGradient(listOf(start.copy(alpha = opacity), end.copy(alpha = opacity))), RoundedCornerShape(18.dp))
            .padding(if (value.compact) 10.dp else 16.dp)) {
            Text("示例  ·  ${kind.title}", color = if (focus) ink else tone, style = MaterialTheme.typography.titleMedium)
            Text(when (kind) {
                Kind.Focus -> "25:00"
                Kind.Energy -> "82 分"
                else -> if (value.privateTitles) "09:00   日程安排" else "09:00   整理资料"
            }, style = if (focus || kind == Kind.Energy) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium,
                color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("外观", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                value = value.copy(theme = 1, accent = 0, opacity = 100, compact = false,
                    colors = true, progress = true)
            }) { Text("恢复样例外观") }
        }
        Choice(listOf("跟随系统", "浅色", "深色"), value.theme) { value = value.copy(theme = it) }
        Choice(listOf("松青", "湖蓝", "紫藤"), value.accent, palette) { value = value.copy(accent = it) }
        Text("背景不透明度  ${value.opacity}%")
        Slider(value.opacity.toFloat(), { value = value.copy(opacity = it.toInt()) }, valueRange = 72f..100f)
        Setting("紧凑布局", value.compact) { value = value.copy(compact = it) }
        if (kind == Kind.Focus) {
            Text("点时间进入专注页，可切换倒计时和正向计时。所有专注卡共用一次计时。")
        } else if (kind == Kind.Energy) {
            Text("点卡片查看精力详情。分数和曲线将显示在桌面上。")
        } else {
            Text("内容", style = MaterialTheme.typography.titleMedium)
            Setting("隐藏具体日程标题", value.privateTitles) { value = value.copy(privateTitles = it) }
            Setting("显示已完成日程", value.completed) { value = value.copy(completed = it) }
            Setting("显示逾期任务", value.overdue) { value = value.copy(overdue = it) }
            Setting("显示分类颜色", value.colors) { value = value.copy(colors = it) }
            Setting("显示完成进度", value.progress) { value = value.copy(progress = it) }
            Setting("显示快捷添加按钮", value.add) { value = value.copy(add = it) }
            Setting("显示剩余时间", value.countdown) { value = value.copy(countdown = it) }
            Text("日程分类", style = MaterialTheme.typography.titleMedium)
            ScheduleCategory.entries.forEach { cat ->
                val name = when (cat) {
                    ScheduleCategory.deep_work -> "深度工作"
                    ScheduleCategory.meeting -> "会议"
                    ScheduleCategory.recovery -> "恢复"
                    ScheduleCategory.routine -> "日常"
                    ScheduleCategory.urgent -> "紧急"
                }
                Setting(name, cat.value in value.categories) {
                    value = value.copy(categories = if (it) value.categories + cat.value else value.categories - cat.value)
                }
            }
        }
        Button(onClick = { save(value) }, modifier = Modifier.fillMaxWidth()) { Text("保存并刷新") }
    }
}

@Composable
private fun Choice(labels: List<String>, index: Int, palette: List<Long>? = null, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, label ->
            FilterChip(selected = index == i, onClick = { onSelect(i) }, label = {
                if (palette != null) {
                    Box(Modifier.size(11.dp).background(Color(palette[i]), CircleShape))
                    Spacer(Modifier.width(4.dp))
                }
                Text(label)
            })
        }
    }
}

@Composable
private fun Setting(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = change)
    }
}
