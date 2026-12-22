package app.shixu.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AuthRepository
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.ErrorCode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId
import javax.inject.Inject

data class AuthUiState(
    val resetting: Boolean = false,
    val confirmation: String = "",
    val resetDone: Boolean = false,
    val isRegisterMode: Boolean = false,
    val email: String = "",
    val displayName: String = "",
    val password: String = "",
    val timezone: String = ZoneId.systemDefault().id,
    val verificationCode: String = "",
    val sendingCode: Boolean = false,
    val cooldown: Int = 0,
    val sentTo: String? = null,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val emailError: String? = null,
    val displayNameError: String? = null,
    val passwordError: String? = null,
    val isCheckingHealth: Boolean = false,
    val healthCheckMessage: String? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    fun toggleMode(registerMode: Boolean) = changeMode(registerMode, false)
    fun forgot() = changeMode(false, true)
    fun confirm(value: String) {
        _uiState.update { it.copy(confirmation = value, passwordError = null, errorMessage = null) }
    }

    private fun changeMode(registerMode: Boolean, reset: Boolean) {
        if (_uiState.value.isSubmitting || _uiState.value.sendingCode) return
        _uiState.update {
            it.copy(
                isRegisterMode = registerMode, resetting = reset, resetDone = false,
                confirmation = "", password = "", sentTo = null,
                verificationCode = "",
                errorMessage = null,
                emailError = null,
                displayNameError = null,
                passwordError = null,
            )
        }
    }

    fun updateEmail(value: String) {
        _uiState.update { it.copy(email = value, resetDone = false, verificationCode = "", emailError = null, errorMessage = null) }
    }

    fun updateCode(value: String) {
        _uiState.update { it.copy(verificationCode = value.filter { c -> c in '0'..'9' }.take(6), errorMessage = null) }
    }

    fun sendCode() {
        val state = _uiState.value
        if ((!state.isRegisterMode && !state.resetting) || state.sendingCode || state.isSubmitting || state.cooldown > 0) return
        val email = state.email.trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            _uiState.update { it.copy(emailError = "请先填写正确的邮箱") }
            return
        }
        _uiState.update { it.copy(sendingCode = true, emailError = null, errorMessage = null) }
        viewModelScope.launch {
            when (val result = if (state.resetting) authRepository.sendResetCode(email) else authRepository.sendRegistrationCode(email)) {
                is ApiResult.Success -> {
                    val seconds = result.data.retryAfterSeconds.coerceIn(1, 600).toInt()
                    _uiState.update { it.copy(sendingCode = false, verificationCode = "", sentTo = email, cooldown = seconds) }
                    val end = android.os.SystemClock.elapsedRealtime() + seconds * 1000L
                    while (_uiState.value.cooldown > 0) {
                        kotlinx.coroutines.delay(1000)
                        val left = (end - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
                        _uiState.update { it.copy(cooldown = ((left + 999) / 1000).toInt()) }
                    }
                }
                is ApiResult.HttpError -> _uiState.update {
                    it.copy(sendingCode = false, errorMessage = when (result.httpCode) {
                        422 -> "请检查邮箱地址"
                        429 -> "发送过于频繁，请稍后重试"
                        404, 405, 503 -> "邮箱验证码服务暂不可用，请稍后再试"
                        else -> "验证码发送失败，请稍后重试"
                    })
                }
                is ApiResult.NetworkError -> _uiState.update {
                    it.copy(sendingCode = false, errorMessage = "无法确认是否发送成功，请检查网络和收件箱")
                }
            }
        }
    }

    fun updateDisplayName(value: String) {
        _uiState.update { it.copy(displayName = value, displayNameError = null, errorMessage = null) }
    }

    fun updatePassword(value: String) {
        _uiState.update { it.copy(password = value, passwordError = null, errorMessage = null) }
    }

    fun updateTimezone(value: String) {
        _uiState.update { it.copy(timezone = value, errorMessage = null) }
    }

    fun submit() {
        val current = _uiState.value
        if (current.isSubmitting || current.sendingCode) return
        val trimmedEmail = current.email.trim()
        val emailErr = when {
            trimmedEmail.isEmpty() -> "请输入邮箱"
            !trimmedEmail.contains("@") || !trimmedEmail.contains(".") -> "邮箱格式不正确"
            else -> null
        }
        val nameErr = if (current.isRegisterMode && current.displayName.trim().isEmpty()) {
            "请输入显示昵称"
        } else {
            null
        }
        val pwdErr = if (current.resetting && current.password != current.confirmation) {
            "两次输入的密码不一致"
        } else if (current.password.codePointCount(0, current.password.length) > 128) {
            "密码最多 128 位"
        } else if (current.password.codePointCount(0, current.password.length) < 8) {
            "密码长度至少需要 8 位"
        } else {
            null
        }

        if (emailErr != null || nameErr != null || pwdErr != null) {
            _uiState.update {
                it.copy(
                    emailError = emailErr,
                    displayNameError = nameErr,
                    passwordError = pwdErr,
                )
            }
            return
        }

        if ((current.isRegisterMode || current.resetting) && current.verificationCode.length != 6) {
            _uiState.update { it.copy(errorMessage = "请输入邮箱收到的 6 位验证码") }
            return
        }
        _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
        viewModelScope.launch {
            val result = if (current.resetting) {
                authRepository.resetPassword(trimmedEmail, current.verificationCode, current.password)
            } else if (current.isRegisterMode) {
                authRepository.register(
                    verificationCode = current.verificationCode,
                    email = trimmedEmail,
                    displayName = current.displayName.trim(),
                    password = current.password,
                    timezone = current.timezone.trim().ifEmpty { ZoneId.systemDefault().id },
                )
            } else {
                authRepository.login(email = trimmedEmail, password = current.password)
            }

            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(resetting = false, resetDone = current.resetting, confirmation = "", isSubmitting = false, errorMessage = null, verificationCode = "", password = "", sentTo = null) }
                }

                is ApiResult.HttpError -> {
                    val code = result.problem?.code
                    val msg = if ((current.isRegisterMode || current.resetting) && result.problem?.detail == "invalid or expired verification code")
                        "验证码错误或已失效，请检查或重新获取" else ErrorMessageMapper.messageFor(result)
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = msg,
                            emailError = if (code == ErrorCode.EMAIL_ALREADY_EXISTS) msg else it.emailError,
                        )
                    }
                }

                is ApiResult.NetworkError -> {
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = ErrorMessageMapper.messageFor(result),
                        )
                    }
                }
            }
        }
    }

    fun probeHealth() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingHealth = true, healthCheckMessage = null) }
            when (val res = authRepository.checkHealth()) {
                is ApiResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isCheckingHealth = false,
                            healthCheckMessage = "网络连接正常",
                        )
                    }
                }

                is ApiResult.HttpError -> {
                    _uiState.update {
                        it.copy(
                            isCheckingHealth = false,
                            healthCheckMessage = ErrorMessageMapper.messageFor(res),
                        )
                    }
                }

                is ApiResult.NetworkError -> {
                    _uiState.update {
                        it.copy(
                            isCheckingHealth = false,
                            healthCheckMessage = "无法连接网络，请稍后重试",
                        )
                    }
                }
            }
        }
    }
}
