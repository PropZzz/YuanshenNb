package app.shixu.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun CustomDurationInput(
    title: String,
    currentMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val initial = currentMinutes.coerceIn(1, 1440)
    val hours = rememberLazyListState(initial / 60)
    val minutes = rememberLazyListState(initial % 60)
    val height = with(LocalDensity.current) { maxOf(48.dp, 32.sp.toDp()) }
    val hour = centeredValue(hours, height, 24)
    val minute = centeredValue(minutes, height, 59)
    val total = hour * 60 + minute
    val moving = hours.isScrollInProgress || minutes.isScrollInProgress
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Spacer(Modifier.fillMaxWidth().height(height)
                .background(colors.primary.copy(alpha = 0.11f), RoundedCornerShape(14.dp)))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DurationWheel("小时", hours, hour, 24, height, Modifier.weight(1f))
                Spacer(Modifier.width(1.dp).height(20.dp).background(colors.outlineVariant))
                DurationWheel("分钟", minutes, minute, 59, height, Modifier.weight(1f))
            }
        }
        if (!moving && total !in 1..1440) {
            Text(if (total == 0) "至少选择 1 分钟" else "最长 24 小时，请将分钟调至 00",
                color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onDismiss) { Text("取消") }
            Button(enabled = !moving && total in 1..1440, onClick = { onConfirm(total) }) { Text("确定") }
        }
    }
}

@Composable
private fun centeredValue(state: LazyListState, height: Dp, last: Int): Int {
    val pixels = with(LocalDensity.current) { height.roundToPx() }
    val value by remember(state, pixels, last) {
        derivedStateOf {
            val next = state.firstVisibleItemScrollOffset * 2 >= pixels
            (state.firstVisibleItemIndex + if (next) 1 else 0).coerceIn(0, last)
        }
    }
    return value
}

@Composable
private fun DurationWheel(
    unit: String, state: LazyListState, selected: Int, last: Int, height: Dp, modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    LazyColumn(
        modifier = modifier.height(height * 3).semantics {
            contentDescription = unit
            stateDescription = "$selected $unit"
            setProgress { value ->
                scope.launch { state.scrollToItem(value.toInt().coerceIn(0, last)) }
                true
            }
            progressBarRangeInfo = ProgressBarRangeInfo(selected.toFloat(), 0f..last.toFloat(), last - 1)
        },
        state = state,
        contentPadding = PaddingValues(vertical = height),
        flingBehavior = rememberSnapFlingBehavior(lazyListState = state),
    ) {
        items(last + 1) { number ->
            val current = number == selected
            Row(
                Modifier.fillMaxWidth().height(height).clickable {
                    scope.launch { state.animateScrollToItem(number) }
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(number.toString().padStart(2, '0'),
                    color = if (current) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.65f),
                    fontSize = if (current) 24.sp else 18.sp,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Text(unit, color = if (current) colors.primary else androidx.compose.ui.graphics.Color.Transparent,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics { })
            }
        }
    }
}
