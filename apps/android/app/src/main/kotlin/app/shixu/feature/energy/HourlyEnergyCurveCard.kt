package app.shixu.feature.energy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.*
import app.shixu.core.ui.theme.*
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs

@Composable
internal fun HourlyEnergyCurveCard(
    points: List<HourlyEnergyPoint>,
    shields: List<FocusShieldWindow>,
    zoneId: ZoneId,
) {
    val data = remember(points) { points.sortedBy { it.hourStartAt.toInstant() } }
    if (data.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val accent = colors.secondary
    var scrubbedIndex by
        remember(data) {
            mutableIntStateOf(
                data.indices.minByOrNull {
                    abs(
                        data[it].hourStartAt.toInstant().epochSecond -
                            OffsetDateTime.now(zoneId).toEpochSecond()
                    )
                } ?: 0
            )
        }
    var keyboardFocus by remember { mutableStateOf(false) }
    val selected = data[scrubbedIndex.coerceIn(data.indices)]
    val measurer = rememberTextMeasurer()
    val labelStyle =
        MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle).copy(color = colors.tertiary)
    val first = data.first().hourStartAt.toInstant().epochSecond
    val last = data.last().hourStartAt.toInstant().epochSecond
    val span = (last - first).coerceAtLeast(1).toFloat()
    fun fraction(time: Long) = ((time - first) / span).coerceIn(0f, 1f)
    WorkbenchCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "精力节律 · ${data.size} 个时点",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "%02d:00 · ${selected.score} 分"
                        .format(selected.hourStartAt.atZoneSameInstant(zoneId).hour),
                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                    color = colors.primary,
                    modifier =
                        Modifier.clip(CircleShape)
                            .background(colors.primaryContainer)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            Text(
                "点按、滑动或用左右方向键查看预测，缺测时段留空。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Canvas(
                Modifier.fillMaxWidth()
                    .height(166.dp)
                    .onFocusChanged { keyboardFocus = it.isFocused }
                    .then(if (keyboardFocus) Modifier.border(2.dp, colors.primary) else Modifier)
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        scrubbedIndex = when (event.key) {
                            Key.DirectionLeft -> (scrubbedIndex - 1).coerceAtLeast(0)
                            Key.DirectionRight -> (scrubbedIndex + 1).coerceAtMost(data.lastIndex)
                            Key.MoveHome -> 0
                            Key.MoveEnd -> data.lastIndex
                            else -> return@onKeyEvent false
                        }
                        true
                    }
                    .focusable()
                    .semantics {
                        contentDescription =
                            "${selected.hourStartAt.atZoneSameInstant(zoneId).hour} 点，精力 ${selected.score} 分"
                        customActions =
                            listOf(
                                CustomAccessibilityAction("上一时点") {
                                    scrubbedIndex = (scrubbedIndex - 1).coerceAtLeast(0)
                                    true
                                },
                                CustomAccessibilityAction("下一时点") {
                                    scrubbedIndex = (scrubbedIndex + 1).coerceAtMost(data.lastIndex)
                                    true
                                },
                            )
                    }
                    .pointerInput(data) {
                        detectTapGestures { pos ->
                            val target =
                                first +
                                    ((pos.x - 6.dp.toPx()) /
                                            (size.width - 12.dp.toPx()).coerceAtLeast(1f))
                                        .coerceIn(0f, 1f) * span
                            scrubbedIndex =
                                data.indices.minByOrNull {
                                    abs(data[it].hourStartAt.toInstant().epochSecond - target)
                                } ?: 0
                        }
                    }
                    .pointerInput(data) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val target =
                                first +
                                    ((change.position.x - 6.dp.toPx()) /
                                            (size.width - 12.dp.toPx()).coerceAtLeast(1f))
                                        .coerceIn(0f, 1f) * span
                            scrubbedIndex =
                                data.indices.minByOrNull {
                                    abs(data[it].hourStartAt.toInstant().epochSecond - target)
                                } ?: 0
                        }
                    }
            ) {
                val side = 6.dp.toPx()
                val top = 25.dp.toPx()
                val bottom = 10.dp.toPx()
                val w = size.width - side * 2
                val h = size.height - top - bottom
                fun x(time: Long) = side + fraction(time) * w
                fun y(score: Long) = top + h * (1f - score.coerceIn(0, 100) / 100f)
                shields.forEach { shield ->
                    val from = shield.startAt.toEpochSecond()
                    val to = shield.endAt.toEpochSecond()
                    if (to > first && from < last) {
                        val left = x(from)
                        val right = x(to)
                        drawRoundRect(
                            colors.tertiary.copy(alpha = .09f),
                            Offset(left, top),
                            Size((right - left).coerceAtLeast(0f), h),
                            androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()),
                        )
                        val label = measurer.measure("黄金高能窗", labelStyle)
                        drawText(
                            label,
                            topLeft =
                                Offset(
                                    left.coerceIn(
                                        0f,
                                        (size.width - label.size.width).coerceAtLeast(0f),
                                    ),
                                    0f,
                                ),
                        )
                    }
                }
                listOf(35L, 55L, 80L).forEach { score ->
                    drawLine(
                        glass.hairline,
                        Offset(side, y(score)),
                        Offset(size.width - side, y(score)),
                        1.dp.toPx(),
                        pathEffect =
                            PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                    )
                }
                // A missing hour stays a gap: never join separate observations into fabricated
                // continuity.
                val runs = mutableListOf<MutableList<HourlyEnergyPoint>>()
                data.forEach { point ->
                    if (
                        runs.isEmpty() ||
                            point.hourStartAt.toEpochSecond() -
                                runs.last().last().hourStartAt.toEpochSecond() > 3600
                    )
                        runs.add(mutableListOf())
                    runs.last().add(point)
                }
                runs.forEach { run ->
                    val path = Path()
                    val fill = Path()
                    run.forEachIndexed { index, point ->
                        val px = x(point.hourStartAt.toEpochSecond())
                        val py = y(point.score)
                        if (index == 0) {
                            path.moveTo(px, py)
                            fill.moveTo(px, size.height - bottom)
                            fill.lineTo(px, py)
                        } else {
                            val previous = run[index - 1]
                            val prevX = x(previous.hourStartAt.toEpochSecond())
                            val prevY = y(previous.score)
                            val mid = (prevX + px) / 2
                            path.cubicTo(mid, prevY, mid, py, px, py)
                            fill.cubicTo(mid, prevY, mid, py, px, py)
                        }
                    }
                    fill.lineTo(x(run.last().hourStartAt.toEpochSecond()), size.height - bottom)
                    fill.close()
                    drawPath(
                        fill,
                        Brush.verticalGradient(
                            listOf(accent.copy(alpha = .20f), Color.Transparent),
                            startY = top,
                            endY = size.height - bottom,
                        ),
                    )
                    drawPath(path, accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                    if (run.size == 1)
                        drawCircle(
                            accent,
                            3.dp.toPx(),
                            Offset(x(run[0].hourStartAt.toEpochSecond()), y(run[0].score)),
                        )
                }
                val cursorX = x(selected.hourStartAt.toEpochSecond())
                val cursorY = y(selected.score)
                drawLine(
                    colors.primary.copy(alpha = .7f),
                    Offset(cursorX, top),
                    Offset(cursorX, size.height - bottom),
                    1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                )
                drawCircle(accent.copy(alpha = .15f), 9.dp.toPx(), Offset(cursorX, cursorY))
                drawCircle(colors.surfaceContainerLowest, 5.dp.toPx(), Offset(cursorX, cursorY))
                drawCircle(colors.primary, 3.dp.toPx(), Offset(cursorX, cursorY))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(data.first(), selected, data.last()).distinct().forEach { point ->
                    Text(
                        "%02d:00".format(point.hourStartAt.atZoneSameInstant(zoneId).hour),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = if (point == selected) colors.primary else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
