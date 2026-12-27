package app.shixu.feature.auth

import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.GlacierAuraBackdrop
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuGlassTokens

@Composable
fun AuthScreen(
    sessionAlertMessage: String?,
    onDismissSessionAlert: () -> Unit,
    viewModel: AuthViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AuthContent(
        state,
        sessionAlertMessage,
        onDismissSessionAlert,
        viewModel::toggleMode,
        viewModel::updateEmail,
        viewModel::updateDisplayName,
        viewModel::updatePassword,
        viewModel::submit,
        viewModel::updateCode,
        viewModel::sendCode,
        viewModel::forgot,
        viewModel::confirm,
    )
}

@Composable
internal fun AuthContent(
    state: AuthUiState,
    sessionAlertMessage: String?,
    onDismissSessionAlert: () -> Unit,
    onToggleMode: (Boolean) -> Unit,
    onEmail: (String) -> Unit,
    onDisplayName: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSubmit: () -> Unit,
    onCode: (String) -> Unit = {},
    onSendCode: () -> Unit = {},
    onForgot: () -> Unit = {},
    onConfirm: (String) -> Unit = {},
) {
    var showPassword by remember(state.isRegisterMode, state.resetting) { mutableStateOf(false) }
    val palette = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val reducedMotion = rememberReducedMotion()

    GlacierAuraBackdrop {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier.widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        Modifier.size(52.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(glass.heroGradientStart, glass.heroGradientEnd)
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(27.dp)) {
                            val heights = listOf(.40f, .72f, 1f, .62f)
                            val bar = size.width / 7f
                            heights.forEachIndexed { i, h ->
                                drawLine(
                                    if (i == 2) Color.White
                                    else glass.heroAccent.copy(alpha = .55f + i * .12f),
                                    Offset(bar / 2 + i * bar * 2, size.height),
                                    Offset(bar / 2 + i * bar * 2, size.height * (1 - h)),
                                    bar,
                                    androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "时序",
                        fontSize = 34.sp,
                        lineHeight = 42.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-1.0).sp,
                        color = palette.onBackground,
                    )
                    Text(
                        text = "顺应生理节律，从容安排专注与团队协作",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onSurfaceVariant,
                    )
                }

                if (!sessionAlertMessage.isNullOrBlank()) {
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.WarningAmber,
                        title = "请重新登录",
                        message = sessionAlertMessage,
                        actionLabel = "知道了",
                        onAction = onDismissSessionAlert,
                    )
                }

                LiquidGlassSurface(
                    shape = MaterialTheme.shapes.extraLarge,
                    strong = true,
                    prismEdge = false,
                    elevation = 3.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (state.resetting) {
                            androidx.activity.compose.BackHandler { onToggleMode(false) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text("重置密码", style = MaterialTheme.typography.titleLarge)
                                androidx.compose.material3.TextButton(onClick = { onToggleMode(false) }) { Text("返回登录") }
                            }
                        } else WorkbenchSegments(
                            options = listOf(false to "登录账号", true to "注册新账号"),
                            selection = state.isRegisterMode,
                            onSelect = onToggleMode,
                        )

                        if (state.resetDone) Text("密码已重置，请使用新密码登录", color = palette.primary)
                        Text(
                            "工作或个人邮箱",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = state.email,
                            onValueChange = onEmail,
                            enabled = !state.sendingCode && !state.isSubmitting,
                            placeholder = { Text("name@example.com") },
                            singleLine = true,
                            isError = state.emailError != null,
                            supportingText = state.emailError?.let { err -> { Text(err) } },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth(),
                            shape = SecondaryFieldShape,
                            colors = secondaryFieldColors(),
                        )

                        if (state.isRegisterMode || state.resetting) {
                            OutlinedTextField(
                                value = state.verificationCode,
                                onValueChange = onCode,
                                enabled = !state.isSubmitting && !state.sendingCode,
                                label = { Text("邮箱验证码") },
                                placeholder = { Text("6 位数字") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                trailingIcon = {
                                    androidx.compose.material3.TextButton(
                                        onClick = onSendCode,
                                        enabled = !state.isSubmitting && !state.sendingCode && state.cooldown == 0,
                                    ) {
                                        Text(when {
                                            state.sendingCode -> "发送中…"
                                            state.cooldown > 0 -> "${state.cooldown} 秒后重发"
                                            state.sentTo == state.email.trim() -> "重新发送"
                                            else -> "发送验证码"
                                        })
                                    }
                                },
                                supportingText = if (state.sentTo == state.email.trim())
                                    ({ Text(if (state.resetting) "若邮箱已注册，请在 5 分钟内输入重置验证码" else "验证码已发送，5 分钟内有效，请查看收件箱或垃圾邮件") }) else null,
                                shape = SecondaryFieldShape,
                                colors = secondaryFieldColors(),
                            )
                        }
                        AnimatedVisibility(
                            visible = state.isRegisterMode,
                            enter =
                                if (reducedMotion) androidx.compose.animation.EnterTransition.None
                                else expandVertically() + fadeIn(),
                            exit =
                                if (reducedMotion) androidx.compose.animation.ExitTransition.None
                                else shrinkVertically() + fadeOut(),
                        ) {
                            OutlinedTextField(
                                value = state.displayName,
                                onValueChange = onDisplayName,
                                label = { Text("昵称") },
                                singleLine = true,
                                isError = state.displayNameError != null,
                                supportingText =
                                    state.displayNameError?.let { err -> { Text(err) } },
                                modifier = Modifier.fillMaxWidth(),
                                shape = SecondaryFieldShape,
                                colors = secondaryFieldColors(),
                            )
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                if (state.resetting) "新密码" else "登录密码",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (!state.isRegisterMode && !state.resetting) {
                                androidx.compose.material3.TextButton(onClick = onForgot) { Text("忘记密码？") }
                            } else Text(
                                "至少 8 位字符",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onSurfaceVariant,
                            )
                        }
                        OutlinedTextField(
                            value = state.password,
                            onValueChange = onPassword,
                            placeholder = { Text("至少 8 位字符") },
                            singleLine = true,
                            visualTransformation =
                                if (showPassword) VisualTransformation.None
                                else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = state.passwordError != null,
                            supportingText = state.passwordError?.let { err -> { Text(err) } },
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector =
                                            if (showPassword) Icons.Outlined.VisibilityOff
                                            else Icons.Outlined.Visibility,
                                        contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = SecondaryFieldShape,
                            colors = secondaryFieldColors(),
                        )

                        if (state.resetting) {
                            OutlinedTextField(
                                value = state.confirmation, onValueChange = onConfirm,
                                label = { Text("确认新密码") }, singleLine = true,
                                enabled = !state.isSubmitting,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                 modifier = Modifier.fillMaxWidth(),
                                shape = SecondaryFieldShape,
                                colors = secondaryFieldColors(),
                            )
                        }
                        if (!state.errorMessage.isNullOrBlank()) {
                            StateBanner(
                                tone = TagTone.warning,
                                icon = Icons.Outlined.WarningAmber,
                                title = "无法完成",
                                message = state.errorMessage!!,
                            )
                        }

                        Button(
                            onClick = onSubmit,
                            enabled = !state.isSubmitting && !state.sendingCode,
                            modifier =
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .liquidPressScale(enabled = !state.isSubmitting),
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                        ) {
                            if (state.isSubmitting) {
                                androidx.compose.material3.LinearProgressIndicator(
                                    color = palette.onPrimary,
                                    trackColor = palette.onPrimary.copy(alpha = .2f),
                                    modifier = Modifier.width(42.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("正在验证…")
                            } else {
                                Text(
                                    text = if (state.resetting) "重置密码" else if (state.isRegisterMode) "注册并进入工作台" else "进入工作台",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(Icons.Outlined.Shield, null, Modifier.size(16.dp), tint = palette.primary)
                    Text(
                        "健康与心率数据需授权读取，团队按可见范围脱敏共享",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
