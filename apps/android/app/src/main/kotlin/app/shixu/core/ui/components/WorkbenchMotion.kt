package app.shixu.core.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import kotlin.math.roundToInt

internal val WorkbenchEasing = CubicBezierEasing(0.20f, 0.80f, 0.20f, 1f)

internal fun workbenchSlideIn(direction: Int, distance: Float = 0.14f): EnterTransition {
    val scaleFade =
        scaleIn(
            initialScale = 0.97f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
        ) + fadeIn(tween(220, delayMillis = 20, easing = WorkbenchEasing))
    return if (direction == 0) {
        scaleFade
    } else {
        slideInHorizontally(animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)) {
            (it * distance * direction).roundToInt()
        } + scaleFade
    }
}

internal fun workbenchSlideOut(direction: Int, distance: Float = 0.08f): ExitTransition {
    val scaleFade =
        scaleOut(targetScale = 0.985f, animationSpec = tween(190, easing = WorkbenchEasing)) +
            fadeOut(tween(145, easing = WorkbenchEasing))
    return if (direction == 0) {
        scaleFade
    } else {
        slideOutHorizontally(animationSpec = tween(210, easing = WorkbenchEasing)) {
            (-it * distance * direction).roundToInt()
        } + scaleFade
    }
}

@Composable
internal fun <T> WorkbenchSegments(
    options: List<Pair<T, String>>,
    selection: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
    indicator: Color = LocalShixuGlassTokens.current.glassFillStrong,
    activeText: Color = MaterialTheme.colorScheme.primary,
    inactiveText: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val glass = LocalShixuGlassTokens.current
    val reducedMotion = rememberReducedMotion()
    val selectedIndex = options.indexOfFirst { it.first == selection }.coerceAtLeast(0)
    val shape = CircleShape
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(shape)
            .background(track)
            .border(0.75.dp, glass.hairline, shape)
            .selectableGroup()
            .padding(horizontal = 4.dp)
    ) {
        val itemWidth = maxWidth / options.size.coerceAtLeast(1)
        val indicatorOffset by
            animateDpAsState(
                targetValue = itemWidth * selectedIndex,
                animationSpec =
                    if (reducedMotion) {
                        tween(0)
                    } else {
                        spring(dampingRatio = 0.76f, stiffness = 420f)
                    },
                label = "Segment indicator",
            )
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                    .width(itemWidth)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .shadow(
                        elevation = 2.dp,
                        shape = shape,
                        clip = false,
                        ambientColor = glass.glassShadow,
                        spotColor = glass.glassShadow,
                    )
                    .clip(shape)
                    .background(indicator)
                    .border(
                        width = 0.75.dp,
                        brush =
                            Brush.verticalGradient(
                                colors = listOf(glass.glassBorderTop, glass.glassBorderBottom)
                            ),
                        shape = shape,
                    )
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            options.forEach { (value, label) ->
                val selected = value == selection
                val color by
                    animateColorAsState(
                        targetValue = if (selected) activeText else inactiveText,
                        animationSpec = tween(if (reducedMotion) 0 else 165),
                        label = "Segment text",
                    )
                val interactionSource = remember { MutableInteractionSource() }
                Box(
                    modifier =
                        Modifier.weight(1f)
                            .heightIn(min = 46.dp)
                            .liquidPressScale(
                                enabled = !selected,
                                interactionSource = interactionSource,
                                pressedScale = 0.97f,
                            )
                            .clip(shape)
                            .selectable(
                                selected = selected,
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (!selected) onSelect(value) },
                            )
                            .padding(horizontal = 6.dp, vertical = 6.dp),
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
