package app.shixu.feature.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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

@Composable
fun AuthScreen(
    sessionAlertMessage: String?,
    onDismissSessionAlert: () -> Unit,
    viewModel: AuthViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showPassword by remember(state.isRegisterMode) { mutableStateOf(false) }
    val palette = MaterialTheme.colorScheme

    GlacierAuraBackdrop {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "时序",
                        fontSize = 36.sp,
                        lineHeight = 42.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-1.0).sp,
                        color = palette.onBackground,
                    )
                    Text(
                        text = "顺应精力，从容安排",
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
                    prismEdge = true,
                    elevation = 10.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        WorkbenchSegments(
                            options = listOf(false to "登录", true to "注册"),
                            selection = state.isRegisterMode,
                            onSelect = viewModel::toggleMode,
                        )

                        OutlinedTextField(
                            value = state.email,
                            onValueChange = viewModel::updateEmail,
                            label = { Text("邮箱") },
                            placeholder = { Text("name@example.com") },
                            singleLine = true,
                            isError = state.emailError != null,
                            supportingText = state.emailError?.let { err -> { Text(err) } },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        AnimatedVisibility(
                            visible = state.isRegisterMode,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            OutlinedTextField(
                                value = state.displayName,
                                onValueChange = viewModel::updateDisplayName,
                                label = { Text("昵称") },
                                singleLine = true,
                                isError = state.displayNameError != null,
                                supportingText = state.displayNameError?.let { err -> { Text(err) } },
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        OutlinedTextField(
                            value = state.password,
                            onValueChange = viewModel::updatePassword,
                            label = { Text("密码") },
                            placeholder = { Text("至少 8 位字符") },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = state.passwordError != null,
                            supportingText = state.passwordError?.let { err -> { Text(err) } },
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (!state.errorMessage.isNullOrBlank()) {
                            StateBanner(
                                tone = TagTone.warning,
                                icon = Icons.Outlined.WarningAmber,
                                title = "无法完成",
                                message = state.errorMessage!!,
                            )
                        }

                        Button(
                            onClick = viewModel::submit,
                            enabled = !state.isSubmitting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .liquidPressScale(enabled = !state.isSubmitting),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.primary,
                                contentColor = palette.onPrimary,
                            ),
                        ) {
                            if (state.isSubmitting) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = palette.onPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text(
                                    text = if (state.isRegisterMode) "注册" else "登录",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
