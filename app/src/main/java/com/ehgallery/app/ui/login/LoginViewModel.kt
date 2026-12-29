package com.ehgallery.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.model.AuthState
import com.ehgallery.app.data.net.EhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State of the native login form. Passwords only live in memory for the
 * duration of a login attempt and are never persisted, logged or saved.
 */
data class LoginUiState(
    val username: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    /** True when the failure was Cloudflare / risk-control and web login is the recommended next step. */
    val webLoginRecommended: Boolean = false,
    val success: Boolean = false,
    val loggingOut: Boolean = false,
)

class LoginViewModel(private val repository: EhRepository) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /** Current account, so the screen can show the logged-in state instead of the form. */
    val auth: StateFlow<AuthState> = repository.auth

    /** One-off messages for the snackbar (e.g. logout result). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun onUsernameChange(value: String) {
        _state.update { it.copy(username = value, error = null, webLoginRecommended = false) }
    }

    fun onPasswordChange(value: String) {
        _state.update { it.copy(password = value, error = null, webLoginRecommended = false) }
    }

    fun togglePasswordVisibility() {
        _state.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    /**
     * Validates locally, then calls [EhRepository.login]. Sets [LoginUiState.loading]
     * synchronously on the main thread so repeated taps / IME Done cannot submit twice.
     */
    fun submit() {
        val current = _state.value
        if (current.loading || current.loggingOut || current.success) return
        val username = current.username.trim()
        val password = current.password
        if (username.isEmpty()) {
            _state.update { it.copy(error = "请输入用户名。", webLoginRecommended = false) }
            return
        }
        if (password.isEmpty()) {
            _state.update { it.copy(error = "请输入密码。", webLoginRecommended = false) }
            return
        }
        _state.update { it.copy(loading = true, error = null, webLoginRecommended = false) }
        viewModelScope.launch {
            try {
                repository.login(username, password)
                // Drop the password from memory as soon as the attempt succeeds.
                _state.update {
                    it.copy(
                        loading = false,
                        success = true,
                        password = "",
                        error = null,
                        webLoginRecommended = false,
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(loading = false) }
                throw e
            } catch (e: EhException.Validation) {
                _state.update {
                    it.copy(
                        loading = false,
                        error = e.message ?: "输入内容有误。",
                        webLoginRecommended = false,
                    )
                }
            } catch (e: Throwable) {
                // Cloudflare challenges / 403 risk control cannot be solved by the native
                // form reliably; surface a direct "使用网页登录" action inside the error card.
                val message = e.toUserMessage()
                val recommendWebLogin = e is EhException.Cloudflare || message.contains("网页登录")
                _state.update {
                    it.copy(
                        loading = false,
                        error = message,
                        webLoginRecommended = recommendWebLogin,
                    )
                }
            }
        }
    }

    /** Called by the screen right before navigating back after a successful login. */
    fun onSuccessHandled() {
        _state.update { it.copy(success = false) }
    }

    fun logout() {
        if (_state.value.loggingOut) return
        _state.update { it.copy(loggingOut = true, error = null) }
        viewModelScope.launch {
            try {
                repository.logout()
                _messages.emit("已退出登录")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _messages.emit("退出登录失败：${e.toUserMessage()}")
            } finally {
                _state.update { it.copy(loggingOut = false) }
            }
        }
    }
}
