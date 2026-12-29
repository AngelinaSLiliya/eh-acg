package com.ehgallery.app.ui.login

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.net.CookieStore
import com.ehgallery.app.data.net.EhUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

data class WebLoginUiState(
    val progress: Int = 0,
    val completing: Boolean = false,
    val error: String? = null,
    val loggedIn: Boolean = false,
)

/**
 * Watches the WebView cookie store while the user signs in through the site's
 * web form. The two auth cookie names are checked across both e-hentai.org and
 * forums.e-hentai.org; once both are present the cookie headers are handed to
 * [EhRepository.completeWebLogin] exactly once together with the best username
 * captured from the login page DOM (and its trust). Captures that arrive late or
 * improve in trust are forwarded through [EhRepository.rememberDisplayName] with
 * the session epoch, so the repository can reject stale writes from an older
 * account and never lets a generic DOM fallback overwrite a trusted/profile
 * name. Cookie values and usernames are never logged.
 */
class WebLoginViewModel(private val repository: EhRepository) : ViewModel() {
    private val _state = MutableStateFlow(WebLoginUiState())
    val state: StateFlow<WebLoginUiState> = _state.asStateFlow()

    private var pollJob: Job? = null
    private var checkJob: Job? = null
    private var lastFailureAt: Long = 0L

    /** Best username read from the login page DOM (main-thread confined). */
    private var capturedUsername: String? = null

    /** Trust of [capturedUsername]: 1 = generic user-link capture, 2 = trusted capture. */
    private var capturedTrust: Int = USERLINK_CAPTURE_TRUST

    /** Repository session epoch captured after a successful web login; null until then. */
    private var sessionEpoch: Long? = null

    /** Starts the 500 ms cookie poll. Safe to call repeatedly; only one loop runs. */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive && !_state.value.loggedIn) {
                attemptComplete()
                if (_state.value.loggedIn) break
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    /** Stops polling; called from the screen's DisposableEffect and onCleared. */
    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
        checkJob?.cancel()
        checkJob = null
    }

    /** WebViewClient.onPageFinished hook: check right away in addition to the timer. */
    fun onPageFinished() {
        if (_state.value.loggedIn) return
        if (checkJob?.isActive == true) return
        checkJob = viewModelScope.launch { attemptComplete() }
    }

    /**
     * Receives the raw JSON string returned by `WebView.evaluateJavascript`.
     * The DOM script prefixes the value with `T:` for trusted sources ("You are
     * now logged in as:" / `#profilename`, repository trust 2) and `U:` for
     * user-link fallbacks (`#userlinks a...`, repository trust 1); a plain
     * unprefixed value is treated as trust 1. The name is whitespace-collapsed,
     * capped at 64 chars and navigation labels are rejected again on the client.
     *
     * A capture only replaces [capturedUsername] when its trust is at least the
     * current [capturedTrust], so a generic link can never overwrite a trusted
     * capture (same trust may update the name). Before login completes the
     * capture is handed to the next [EhRepository.completeWebLogin] call; once
     * logged in it is persisted with the session epoch and trust through
     * [EhRepository.rememberDisplayName].
     */
    fun onUsernameCaptured(raw: String?) {
        val captured = decodeCapturedUsername(raw) ?: return
        if (captured.trust < capturedTrust) return
        capturedUsername = captured.name
        capturedTrust = captured.trust
        if (_state.value.loggedIn) rememberLateUsername(captured.name, captured.trust)
    }

    fun onProgressChanged(progress: Int) {
        val clamped = progress.coerceIn(0, 100)
        _state.update { if (it.progress == clamped) it else it.copy(progress = clamped) }
    }

    /** Called when the user presses the "备选登录页" action, so stale errors disappear. */
    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    /** Main-frame load failure: point the user at the fallback login page. */
    fun onPageLoadFailed() {
        if (_state.value.loggedIn || _state.value.completing) return
        _state.update {
            it.copy(error = "登录页面加载失败，请检查网络或系统 VPN，也可点击“加载备选登录页”重试。")
        }
    }

    override fun onCleared() {
        stopPolling()
        super.onCleared()
    }

    /**
     * Attempts the import when both auth cookies are visible. `completing` is set
     * before the suspending call on the main thread, so the poll, onPageFinished
     * and any retry cannot trigger [EhRepository.completeWebLogin] concurrently.
     * After a failure the page is left untouched and the loop keeps watching with
     * a short cooldown.
     */
    private suspend fun attemptComplete() {
        val current = _state.value
        if (current.loggedIn || current.completing) return
        val now = System.currentTimeMillis()
        if (lastFailureAt != 0L && now - lastFailureAt < FAILURE_COOLDOWN_MS) return
        val headers = readAuthCookieHeaders() ?: return
        _state.update { it.copy(completing = true, error = null) }
        val usernameAtComplete = capturedUsername
        val trustAtComplete = capturedTrust
        try {
            repository.completeWebLogin(headers, usernameAtComplete, trustAtComplete)
            sessionEpoch = repository.currentSessionEpoch()
            _state.update {
                it.copy(completing = false, loggedIn = true, error = null, progress = 100)
            }
            // A capture may arrive (or improve in trust) while completeWebLogin is
            // still in flight; make sure that newer capture reaches the repository
            // as well, now that the session epoch is known.
            val latestUsername = capturedUsername
            val latestTrust = capturedTrust
            if (latestUsername != null &&
                (latestUsername != usernameAtComplete || latestTrust != trustAtComplete)
            ) {
                rememberLateUsername(latestUsername, latestTrust)
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(completing = false) }
            throw e
        } catch (e: Throwable) {
            lastFailureAt = System.currentTimeMillis()
            _state.update { it.copy(completing = false, error = e.toUserMessage()) }
        }
    }

    /**
     * Persists a capture that arrives after (or during) login completion. The
     * repository decides with [expectedEpoch] and `trust` whether the write is
     * allowed: a profile name (trust 3) is never overwritten by a DOM capture, a
     * low-trust capture can be corrected by a trusted one, and late callbacks
     * from an older account are ignored because the epoch no longer matches.
     * A null [sessionEpoch] (web login not completed yet) means no late write.
     */
    private fun rememberLateUsername(name: String, trust: Int) {
        val epoch = sessionEpoch ?: return
        runCatching {
            repository.rememberDisplayName(name, expectedEpoch = epoch, trust = trust)
        }
    }

    /**
     * Reads both cookie headers on the main thread (required by CookieManager).
     * Only the cookie *names* are inspected to decide whether login finished;
     * the raw headers are passed straight to the repository and never logged.
     */
    private suspend fun readAuthCookieHeaders(): List<String>? {
        val headers = withContext(Dispatchers.Main.immediate) {
            val manager = CookieManager.getInstance()
            listOfNotNull(
                runCatching { manager.getCookie(EhUrls.HOST) }.getOrNull(),
                runCatching { manager.getCookie(EhUrls.FORUMS) }.getOrNull(),
            )
        }
        if (headers.isEmpty()) return null
        val names = HashSet<String>()
        for (header in headers) {
            for (part in header.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) names.add(trimmed.substring(0, eq).trim())
            }
        }
        if (CookieStore.KEY_MEMBER_ID !in names || CookieStore.KEY_PASS_HASH !in names) return null
        return headers
    }

    private companion object {
        const val POLL_INTERVAL_MS = 500L
        const val FAILURE_COOLDOWN_MS = 2500L
    }
}

private const val MAX_CAPTURED_USERNAME_LENGTH = 64

/** Repository capture trust values: 1 = generic DOM fallback, 2 = trusted capture. */
private const val USERLINK_CAPTURE_TRUST = 1
private const val TRUSTED_CAPTURE_TRUST = 2

/** Prefixes added by USERNAME_JS in WebLoginScreen.kt. */
private const val TRUSTED_PREFIX = "T:"
private const val USERLINK_PREFIX = "U:"

/**
 * Navigation labels that must never be mistaken for a username (mirrors the
 * navLabels list in USERNAME_JS). Compared case-insensitively after cleaning.
 */
private val CAPTURED_NAVIGATION_LABELS = setOf(
    "my profile",
    "view new posts",
    "sign out",
    "log out",
    "my assistant",
    "my friends",
    "messages",
    "new messages",
    "my settings",
    "help",
    "search",
    "member list",
    "calendar",
)

private val CAPTURED_USERNAME_WHITESPACE = Regex("\\s+")

private data class CapturedUsername(val name: String, val trust: Int)

/**
 * Decodes the JSON string produced by `evaluateJavascript` and sanitizes it.
 * `T:` marks a trusted source (trust 2); `U:` or no prefix marks a user-link
 * fallback (trust 1). Malformed payloads, non-string values, empty names and
 * navigation labels yield null and are ignored.
 */
private fun decodeCapturedUsername(raw: String?): CapturedUsername? {
    if (raw.isNullOrBlank()) return null
    val decoded = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return null
    val trusted = decoded.startsWith(TRUSTED_PREFIX)
    val userLink = decoded.startsWith(USERLINK_PREFIX)
    val body = when {
        trusted -> decoded.substring(TRUSTED_PREFIX.length)
        userLink -> decoded.substring(USERLINK_PREFIX.length)
        else -> decoded
    }
    val name = sanitizeCapturedUsername(body) ?: return null
    if (name.lowercase() in CAPTURED_NAVIGATION_LABELS) return null
    return CapturedUsername(
        name = name,
        trust = if (trusted) TRUSTED_CAPTURE_TRUST else USERLINK_CAPTURE_TRUST,
    )
}

/** Trim, collapse all whitespace runs and cap the username at 64 characters. */
private fun sanitizeCapturedUsername(value: String?): String? {
    if (value == null) return null
    val cleaned = value.replace(CAPTURED_USERNAME_WHITESPACE, " ").trim()
    if (cleaned.isEmpty()) return null
    return cleaned.take(MAX_CAPTURED_USERNAME_LENGTH).trim().ifEmpty { null }
}
