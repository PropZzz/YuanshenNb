package app.shixu.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.theme.LocalSecondaryPalette

val SecondaryFieldShape = RoundedCornerShape(14.dp)

@Composable
fun secondaryFieldColors(): TextFieldColors {
    val palette = LocalSecondaryPalette.current
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = palette.porcelain,
        unfocusedContainerColor = palette.inset,
        focusedBorderColor = palette.accent,
        focusedLabelColor = palette.accent,
        cursorColor = palette.accent,
        unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
    )
}

@Composable
fun SecondaryPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    selected: Boolean = false,
    containerColor: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalSecondaryPalette.current
    val fill = containerColor ?: if (selected) palette.selected else palette.porcelain
    val outline = if (selected) palette.accent.copy(alpha = 0.55f) else palette.divider
    Box(modifier.clip(shape).background(fill).border(1.dp, outline, shape), content = content)
}

@Composable
fun DetailBand(fill: Color, ink: Color, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = fill, contentColor = ink, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
}

@Composable
fun SecondaryChoice(label: String, detail: String, active: Boolean, onClick: () -> Unit) {
    val colors = LocalSecondaryPalette.current
    DropdownMenuItem(
        modifier = Modifier.padding(horizontal = 6.dp).heightIn(min = 56.dp)
            .semantics { selected = active }
            .background(if (active) colors.selected else Color.Transparent, RoundedCornerShape(10.dp)),
        text = {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(label, style = MaterialTheme.typography.titleSmall,
                    color = if (active) colors.accent else MaterialTheme.colorScheme.onSurface)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingIcon = if (active) ({ Icon(Icons.Outlined.Check, null, tint = colors.accent) }) else null,
        onClick = onClick,
    )
}
