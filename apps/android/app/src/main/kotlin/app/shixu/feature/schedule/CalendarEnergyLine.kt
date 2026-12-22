package app.shixu.feature.schedule

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.HourlyEnergyPoint
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.*

@Composable
internal fun CalendarEnergyLine(
    points: List<HourlyEnergyPoint>,
    zone: ZoneId,
    day: LocalDate,
    source: String?,
    score: Long?,
    referenceTime: Instant? = null,
) {
    val now = referenceTime ?: calendarNow()
    val today = now.atZone(zone).toLocalDate()
    val data = remember(points, zone, day) {
        points.filter { it.hourStartAt.atZoneSameInstant(zone).toLocalDate() == day }
            .sortedBy { it.hourStartAt.toInstant() }
    }
    val start = day.atStartOfDay(zone).toEpochSecond()
    val last = day.plusDays(1).atStartOfDay(zone).toEpochSecond() - 3600
    val span = (last - start).coerceAtLeast(3600)
    val hours = (span / 3600).toInt()
    var cursor by remember(day, zone) { mutableIntStateOf(-1) }
    val current = if (cursor >= 0) start + cursor * 3600L else now.epochSecond
    val picked = data.firstOrNull { it.hourStartAt.toEpochSecond() == current }
    val clock = Instant.ofEpochSecond(current).atZone(zone).hour
    val label = when {
        cursor >= 0 -> "%02d:00".format(clock)
        day == today -> "今日精力"
        else -> "当日精力"
    }
    val value = if (cursor >= 0) picked?.score else score
    val hint = when (source) {
        "replay_demo" -> "演示回放"
        "live_wearable" -> "穿戴数据"
        "recent_wearable" -> "近期穿戴数据"
        "baseline_only" -> "作息估算"
        else -> if (data.isEmpty()) "暂无数据" else "分时估算"
    }
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    val muted = colors.onSurfaceVariant
    val orange = Color(0xFFFF7849)
    val paper = if (colors.background.luminance() > .5f) Color.White else colors.surface
    Surface(color = paper, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle), fontWeight = FontWeight.SemiBold)
                Text("   ${value ?: "—"}", style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle), color = accent)
                Spacer(Modifier.weight(1f))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (data.isEmpty()) {
                Text("当日暂无分时数据", style = MaterialTheme.typography.bodySmall, color = muted)
                return@Column
            }
            Canvas(Modifier.fillMaxWidth().height(64.dp)
                .semantics {
                    contentDescription = "精力走势，$label，${value ?: "无数据"}，实线为分时估算，虚线为预测"
                    customActions = listOf(
                        CustomAccessibilityAction("上一小时") { cursor = if (cursor < 0) hours else (cursor-1).coerceAtLeast(0); true },
                        CustomAccessibilityAction("下一小时") { cursor = (cursor+1).coerceAtMost(hours); true },
                        CustomAccessibilityAction("返回概览") { cursor = -1; true })
                }
                .pointerInput(day,zone) {
                    detectTapGestures { pos ->
                        val index = (((pos.x - 6.dp.toPx()) / (size.width - 12.dp.toPx())) * hours + .5f).toInt().coerceIn(0,hours)
                        cursor = if (index == cursor) -1 else index
                    }
                }
                .pointerInput(day,zone) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        cursor = (((change.position.x - 6.dp.toPx()) / (size.width - 12.dp.toPx())) * hours + .5f).toInt().coerceIn(0,hours)
                    }
                }) {
                val side = 6.dp.toPx()
                val base = size.height - 5.dp.toPx()
                fun x(time: Long) = side + (size.width - 2*side) * ((time - start).toFloat() / span).coerceIn(0f,1f)
                fun y(point: HourlyEnergyPoint) = base - (base - 6.dp.toPx()) * point.score.coerceIn(0,100) / 100f
                var marker: Offset? = null
                data.forEachIndexed { index, point ->
                    val a = point.hourStartAt.toEpochSecond()
                    val origin = Offset(x(a), y(point))
                    if (a == current) marker = origin
                    val next = data.getOrNull(index + 1)
                    if (next == null || next.hourStartAt.toEpochSecond() - a !in 1L..3600L) {
                        drawCircle(if (a <= now.epochSecond) accent else muted, 1.5.dp.toPx(), origin)
                        return@forEachIndexed
                    }
                    val end = next.hourStartAt.toEpochSecond()
                    val dx = x(end) - origin.x
                    fun position(t: Float) = Offset(origin.x + dx*t, origin.y + (y(next)-origin.y)*t*t*(3-2*t))
                    val split = ((now.epochSecond-a).toFloat()/(end-a)).coerceIn(0f,1f)
                    if (current in a..end) marker = position((current-a).toFloat()/(end-a))
                    val count = (dx / 3.dp.toPx()).toInt().coerceAtLeast(1)
                    repeat(count) { i ->
                        val t = i.toFloat()/count
                        val pos = position(t)
                        drawLine(if (t < split) accent.copy(alpha=.36f) else muted.copy(alpha=.18f),
                            pos, Offset(pos.x,base), 1.15.dp.toPx())
                    }
                    fun drawSection(from: Float, to: Float, future: Boolean) {
                        if (to <= from) return
                        val path = Path()
                        val left = position(from)
                        path.moveTo(left.x,left.y)
                        for (i in 1..12) {
                            val pt = position(from+(to-from)*i/12)
                            path.lineTo(pt.x,pt.y)
                        }
                        drawPath(path, if (future) muted else accent, style = Stroke(
                            width = if (future) 1.15.dp.toPx() else 1.9.dp.toPx(), cap = StrokeCap.Round,
                            pathEffect = if (future) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())) else null))
                    }
                    drawSection(0f,split,false)
                    drawSection(split,1f,true)
                }
                if (day == today || cursor >= 0) {
                    val color = if (cursor < 0) orange else accent
                    val px = x(current)
                    drawLine(color, Offset(px,0f), Offset(px,base), 1.2.dp.toPx())
                    marker?.let { drawCircle(paper, 5.5.dp.toPx(),it); drawCircle(color,4.dp.toPx(),it) }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val sparse = maxWidth.value < 230 * androidx.compose.ui.platform.LocalDensity.current.fontScale
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    (if (sparse) listOf(0,12,23) else listOf(0,6,12,18,23)).forEach {
                        Text("%02d:00".format(it), style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle), color = muted)
                    }
                }
            }
        }
    }
}
