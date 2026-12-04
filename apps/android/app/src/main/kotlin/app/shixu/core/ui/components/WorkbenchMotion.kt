package app.shixu.core.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val WorkbenchEasing = CubicBezierEasing(0.18f, 0.75f, 0.22f, 1f)

internal fun workbenchSlideIn(direction: Int, distance: Float = 0.18f): EnterTransition =
    slideInHorizontally(tween(300, easing = WorkbenchEasing)) { (it * distance * direction).roundToInt() } +
        fadeIn(tween(205, delayMillis = 24))

internal fun workbenchSlideOut(direction: Int, distance: Float = 0.10f): ExitTransition =
    slideOutHorizontally(tween(230, easing = WorkbenchEasing)) { (-it * distance * direction).roundToInt() } +
        fadeOut(tween(145))

@Composable
internal fun <T> WorkbenchSegments(
    options: List<Pair<T, String>>,
    selection: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    track: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    indicator: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    activeText: Color = MaterialTheme.colorScheme.primary,
    inactiveText: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val selectedIndex = options.indexOfFirst { it.first == selection }.coerceAtLeast(0)
    val shape = MaterialTheme.shapes.medium
    BoxWithConstraints(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(track)
            .selectableGroup().padding(horizontal = 4.dp),
    ) {
        val itemWidth = maxWidth / options.size
        val indicatorOffset by animateDpAsState(
            targetValue = itemWidth * selectedIndex,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 480f),
            label = "Segment indicator",
        )
        // The overlay matches the tallest label when the system font is enlarged.
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                    .width(itemWidth).fillMaxHeight().padding(vertical = 4.dp)
                    .clip(MaterialTheme.shapes.small).background(indicator),
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            options.forEach { (value, label) ->
                val selected = value == selection
                val color by animateColorAsState(if (selected) activeText else inactiveText, tween(165), label = "Segment text")
                Box(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                        .selectable(selected, role = Role.Tab, onClick = { if (!selected) onSelect(value) })
                        .padding(horizontal = 3.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        color = color,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
