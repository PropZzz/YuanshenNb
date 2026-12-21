package app.shixu.core.ui.components

import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.shixu.core.ui.theme.LocalShixuGlassTokens

/**
 * Bottom clearance provided by the floating split glass dock so scrollable screens can glide softly
 * beneath the translucent dock without clipping items.
 */
val LocalShixuDockBottomPadding = staticCompositionLocalOf { 0.dp }

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) == 0f
            }
            .getOrDefault(false)
    }
}

fun Modifier.liquidPressScale(
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    pressedScale: Float = 0.965f,
): Modifier = composed {
    val reducedMotion = rememberReducedMotion()
    var pointerPressed by remember { mutableStateOf(false) }
    val sourcePressed =
        if (interactionSource != null) {
            interactionSource.collectIsPressedAsState().value
        } else {
            false
        }
    val isPressed = enabled && !reducedMotion && (sourcePressed || pointerPressed)
    val scale by
        animateFloatAsState(
            targetValue = if (isPressed) pressedScale else 1f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
            label = "Liquid press scale",
        )
    val trackerModifier =
        if (interactionSource == null && enabled && !reducedMotion) {
            Modifier.pointerInput(enabled) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        pointerPressed = event.changes.any { it.pressed }
                    }
                }
            }
        } else {
            Modifier
        }
    this.then(trackerModifier).graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun GlacierAuraBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val glass = LocalShixuGlassTokens.current
    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush =
                    Brush.verticalGradient(colors = listOf(glass.backdropTop, glass.backdropBottom))
            )
            // Restrained top glacier morning-mist diffusion (never cartoon blobs)
            drawRect(
                brush =
                    Brush.radialGradient(
                        colors =
                            listOf(
                                glass.auraPrimary.copy(alpha = glass.auraPrimary.alpha * 0.30f),
                                Color.Transparent,
                            ),
                        center = Offset(size.width * 0.22f, -size.height * 0.04f),
                        radius = size.maxDimension * 0.68f,
                    )
            )
            drawRect(
                brush =
                    Brush.radialGradient(
                        colors =
                            listOf(
                                glass.auraSecondary.copy(alpha = glass.auraSecondary.alpha * 0.30f),
                                Color.Transparent,
                            ),
                        center = Offset(size.width * 0.88f, size.height * 0.08f),
                        radius = size.maxDimension * 0.56f,
                    )
            )
        }
        content()
    }
}

@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    strong: Boolean = false,
    prismEdge: Boolean = false,
    elevation: Dp = 3.dp,
    containerColor: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    val fillColor = containerColor ?: if (strong) glass.glassFillStrong else glass.glassFill
    val borderBrush =
        if (prismEdge) {
            Brush.linearGradient(colors = glass.prismStops)
        } else {
            Brush.verticalGradient(colors = listOf(glass.glassBorderTop, glass.glassBorderBottom))
        }
    val shadowModifier =
        if (elevation > 0.dp) {
            Modifier.shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = glass.glassShadow,
                spotColor = glass.glassShadow,
            )
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .then(shadowModifier)
                .clip(shape)
                .background(fillColor)
                .drawWithContent {
                    drawContent()
                    // Inner top specular rim highlight
                    drawRect(
                        brush =
                            Brush.verticalGradient(
                                0.0f to glass.specularTop,
                                0.14f to Color.Transparent,
                            )
                    )
                }
                .border(width = 0.85.dp, brush = borderBrush, shape = shape),
        content = content,
    )
}

@Composable
fun LiquidGlassOrb(
    onClick: () -> Unit,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    containerColor: Color? = null,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    prismEdge: Boolean = false,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    val interactionSource = remember { MutableInteractionSource() }
    val semanticsModifier =
        if (contentDescription != null) {
            Modifier.semantics { this.contentDescription = contentDescription }
        } else {
            Modifier
        }

    val clickableModifier =
        Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)
            .size(size)
            .liquidPressScale(enabled = enabled, interactionSource = interactionSource)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(semanticsModifier)

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        if (containerColor != null) {
            Box(
                modifier =
                    modifier
                        .shadow(
                            elevation = 8.dp,
                            shape = CircleShape,
                            clip = false,
                            ambientColor = glass.glassShadow,
                            spotColor = glass.glassShadow,
                        )
                        .then(clickableModifier)
                        .background(containerColor)
                        .border(
                            width = 1.dp,
                            brush =
                                Brush.verticalGradient(
                                    colors =
                                        listOf(Color.White.copy(alpha = 0.22f), Color.Transparent)
                                ),
                            shape = CircleShape,
                        ),
                contentAlignment = Alignment.Center,
                content = content,
            )
        } else {
            LiquidGlassSurface(
                modifier = modifier.then(clickableModifier),
                shape = CircleShape,
                strong = true,
                prismEdge = prismEdge,
                elevation = 4.dp,
                content = {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                        content = content,
                    )
                },
            )
        }
    }
}

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 0.75.dp,
        color = LocalShixuGlassTokens.current.hairline,
    )
}

@Composable
fun HairlineRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    showDivider: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val rowModifier =
        if (onClick != null) {
            Modifier.fillMaxWidth()
                .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.985f)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
        } else {
            Modifier.fillMaxWidth()
        }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = rowModifier.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (leading != null) {
                leading()
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (trailing != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    content = trailing,
                )
            }
        }
        if (showDivider) {
            HairlineDivider()
        }
    }
}

@Composable
fun GlacierChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val bgColor = if (selected) colors.primary else glass.glassFill
    val fgColor = if (selected) colors.onPrimary else colors.onSurface
    val borderModifier =
        if (selected) {
            Modifier
        } else {
            Modifier.border(width = 0.75.dp, color = glass.hairline, shape = CircleShape)
        }

    Row(
        modifier =
            modifier
                .heightIn(min = 44.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.48f }
                .liquidPressScale(enabled = enabled, interactionSource = interactionSource)
                .clip(CircleShape)
                .background(bgColor)
                .then(borderModifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { this.selected = selected }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun GlacierSheetHeader(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = trailing,
            )
        }
        LiquidGlassOrb(
            onClick = onDismiss,
            contentDescription = "关闭",
            size = 36.dp,
            contentColor = colors.onSurface,
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun GlacierAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = RoundedCornerShape(28.dp),
        containerColor = glass.sheetBackground,
        iconContentColor = colors.secondary,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurfaceVariant,
        properties = properties,
    )
}

/** Popup surface shared by compact actions and choice menus throughout the app. */
@Composable
fun GlacierDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    val reducedMotion = rememberReducedMotion()
    val shape = RoundedCornerShape(18.dp)
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier
            .clip(shape)
            .background(glass.glassFillStrong)
            .border(0.8.dp, glass.glassBorderTop, shape)
            .animateContentSize(if (reducedMotion) tween(0) else tween(180)),
        shape = shape,
        containerColor = glass.glassFillStrong,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
        content = content,
    )
}
