package app.shixu.core.ui.components

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.shixu.R
import app.shixu.core.ui.theme.LocalSecondaryPalette
import kotlinx.coroutines.delay

/** Render the destination immediately. Only an actual bootstrap has a mark to retire. */
@Composable
internal fun StartupTransition(loading: Boolean, content: @Composable () -> Unit) {
    var visible by remember { mutableStateOf(loading) }
    Box(Modifier.fillMaxSize()) {
        if (!loading) content()
        if (loading || visible) {
            val colors = LocalSecondaryPalette.current
            // The session may restore a different account theme during the exit.
            val initialColors = remember { colors }
            val motion = ValueAnimator.areAnimatorsEnabled()
            val nativeMark = Build.VERSION.SDK_INT >= 31
            val opacity = remember { Animatable(if (nativeMark || !motion) 1f else 0f) }
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(loading) {
                if (loading) {
                    visible = true
                    delay(600)
                    slow = true
                } else {
                    if (motion) opacity.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
                    visible = false
                }
            }
            LaunchedEffect(loading, motion) {
                if (loading && !nativeMark && motion) opacity.animateTo(1f, tween(150))
            }
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = if (loading || !motion) 1f else opacity.value
            }.background(initialColors.porcelain), contentAlignment = Alignment.Center) {
                Box(Modifier.size(144.dp).graphicsLayer {
                    val progress = if (motion) opacity.value else 1f
                    alpha = if (loading) progress else 1f
                    scaleX = if (loading) 0.96f + progress * 0.04f else 1f + (1f - progress) * 0.03f
                    scaleY = scaleX
                }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(108.dp).background(Color.White, CircleShape))
                    Image(painterResource(R.drawable.shixu_brand), "时序", Modifier.fillMaxSize())
                }
                if (slow) {
                    Row(Modifier.offset(y = 88.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (motion) CircularProgressIndicator(Modifier.size(15.dp), color = initialColors.accent, strokeWidth = 2.dp)
                        Text("正在打开时序", style = MaterialTheme.typography.bodyMedium, color = initialColors.accent)
                    }
                }
            }
        }
    }
}
