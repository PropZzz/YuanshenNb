package app.shixu.feature.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.BuildConfig
import app.shixu.R
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    sessionAlertMessage: String?,
    onDismissSessionAlert: () -> Unit,
    viewModel: AuthViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showPassword by remember(state.isRegisterMode) { mutableStateOf(false) }
    val palette = MaterialTheme.colorScheme

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(palette.surfaceDim, palette.background, palette.primaryContainer.copy(alpha = 0.55f))))
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                if (!sessionAlertMessage.isNullOrBlank()) {
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.WarningAmber,
                        title = "会话需要重新认证",
                        message = sessionAlertMessage,
                        actionLabel = "知道了",
                        onAction = onDismissSessionAlert,
                    )
                }

                WorkbenchCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Image(
                                painterResource(R.drawable.shixu_brand),
                                contentDescription = null,
                                modifier = Modifier.size(38.dp).clip(MaterialTheme.shapes.small),
                            )
                            Column {
                                Text("时序智配", style = MaterialTheme.typography.titleMedium, color = palette.primary)
                                Text("时间地图工作台", style = MaterialTheme.typography.labelMedium, color = palette.onSurfaceVariant)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("账户通行证", style = MaterialTheme.typography.headlineMedium)
                            Text("登录后查看个人日历、穿戴精力曲线与团队排会。", style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
                        }
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf(false to "登录", true to "注册").forEachIndexed { index, (register, label) ->
                                SegmentedButton(
                                    selected = state.isRegisterMode == register,
                                    onClick = { viewModel.toggleMode(register) },
                                    shape = SegmentedButtonDefaults.itemShape(index, 2, MaterialTheme.shapes.small),
                                    label = { Text(label) },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = state.email,
                            onValueChange = viewModel::updateEmail,
                            label = { Text("邮箱地址") },
                            placeholder = { Text("name@example.com") },
                            singleLine = true,
                            isError = state.emailError != null,
                            supportingText = state.emailError?.let { err -> { Text(err) } },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (state.isRegisterMode) {
                            OutlinedTextField(
                                value = state.displayName,
                                onValueChange = viewModel::updateDisplayName,
                                label = { Text("成员昵称") },
                                singleLine = true,
                                isError = state.displayNameError != null,
                                supportingText = state.displayNameError?.let { err -> { Text(err) } },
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
                                        if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        if (showPassword) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (state.isRegisterMode) {
                            OutlinedTextField(
                                value = state.timezone,
                                onValueChange = viewModel::updateTimezone,
                                label = { Text("IANA 时区（用于本地昼夜节律）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (!state.errorMessage.isNullOrBlank()) {
                            StateBanner(
                                tone = TagTone.warning,
                                icon = Icons.Outlined.WarningAmber,
                                title = "认证未完成",
                                message = state.errorMessage!!,
                            )
                        }

                        Button(
                            onClick = viewModel::submit,
                            enabled = !state.isSubmitting,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            if (state.isSubmitting) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.height(18.dp),
                                )
                            } else {
                                Text(if (state.isRegisterMode) "注册并进入工作台" else "登录并进入工作台")
                            }
                        }
                        HorizontalDivider(color = palette.outlineVariant.copy(alpha = 0.5f))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
                            Text("加密会话保护 · 穿戴原始数据仅本人可见", style = MaterialTheme.typography.labelMedium, color = palette.onSurfaceVariant)
                        }
                    }
                }

                if (BuildConfig.DEBUG) Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("后端联调地址", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    text = BuildConfig.API_BASE_URL,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = viewModel::probeHealth,
                                enabled = !state.isCheckingHealth,
                            ) {
                                Icon(Icons.Outlined.NetworkCheck, contentDescription = null)
                                Text(
                                    text = if (state.isCheckingHealth) "探测中" else "健康探针",
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        }
                        state.healthCheckMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}
