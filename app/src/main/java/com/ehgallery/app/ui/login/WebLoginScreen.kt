package com.ehgallery.app.ui.login

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.net.EhUrls

/**
 * Read-only DOM script evaluated after each page load on e-hentai.org /
 * forums.e-hentai.org to read the signed-in username. It never writes to the
 * page and no JavaScript bridge is registered.
 *
 * The returned string carries a trust prefix:
 *  - `T:` trusted capture: "You are now logged in as: <name>" in the page text
 *    (login redirect page) or `#profilename` (repository trust 2).
 *  - `U:` user-link capture: `#userlinks a[href*="showuser"]` or any
 *    `#userlinks a` that survives navigation filtering (repository trust 1).
 * No match or any failure returns an empty string, which the ViewModel ignores.
 * Both user-link sources skip action hrefs, navigation-label texts ("My
 * Profile", "View New Posts", "Sign Out", ...) and empty texts, so a menu link
 * is never reported as the username. Whitespace is collapsed and the name is
 * capped at 64 chars (the prefix is not counted).
 */
private val USERNAME_JS = """
(function () {
  try {
    var navLabels = ['my profile', 'view new posts', 'sign out', 'log out', 'my assistant', 'my friends', 'messages', 'new messages', 'my settings', 'help', 'search', 'member list', 'calendar'];
    function clean(value) {
      return (value || '').replace(/\s+/g, ' ').trim();
    }
    function isNavigation(href, text) {
      var h = (href || '').toLowerCase();
      var t = clean(text).toLowerCase();
      if (!t) { return true; }
      if (/(act=|search|usercp|login|logout|signout|register|member\.php|online)/i.test(h)) { return true; }
      if (navLabels.indexOf(t) >= 0) { return true; }
      return false;
    }
    function firstUserLink(selector) {
      var links = document.querySelectorAll(selector);
      for (var i = 0; i < links.length; i++) {
        var a = links[i];
        var t = clean(a.textContent);
        var href = a.getAttribute ? (a.getAttribute('href') || '') : '';
        if (!t) { continue; }
        if (isNavigation(href, t)) { continue; }
        return t;
      }
      return '';
    }
    var name = '';
    var body = (document.body && document.body.innerText) ? document.body.innerText : '';
    var m = body.match(/You are now logged in as:\s*([^\n\r]+)/i);
    if (m && m[1]) { name = clean(m[1]); }
    if (!name) {
      var profile = document.querySelector('#profilename');
      if (profile && profile.textContent) { name = clean(profile.textContent); }
    }
    if (name) {
      if (name.length > 64) { name = name.substring(0, 64).trim(); }
      return 'T:' + name;
    }
    name = firstUserLink('#userlinks a[href*="showuser"]');
    if (!name) { name = firstUserLink('#userlinks a'); }
    if (!name) { return ''; }
    if (name.length > 64) { name = name.substring(0, 64).trim(); }
    return 'U:' + name;
  } catch (e) {
    return '';
  }
})()
""".trimIndent()

/** Only https pages on the two E-Hentai account hosts may be read for a username. */
private fun isAccountLoginUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = Uri.parse(url)
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "e-hentai.org" || host == "forums.e-hentai.org"
}

/**
 * Full-screen web login for the E-Hentai (EH) account; it is only used for
 * e-hentai.org / forums.e-hentai.org. Loads [EhUrls.SIGN_IN_PAGE] (the forums
 * login page, so a Cloudflare challenge can be completed before credentials
 * are posted) inside a hardened WebView, offers [EhUrls.SIGN_IN_BOUNCE] as a
 * fallback page, polls the WebView cookies for both e-hentai.org and
 * forums.e-hentai.org, imports them once both ipb_member_id and ipb_pass_hash
 * are visible, then calls [onLoggedIn]. On failure the page stays usable and
 * the error is shown inline so the user can keep going. A read-only DOM script
 * captures the signed-in username and hands it to the ViewModel so it can be
 * stored even when the profile request fails.
 */
@Composable
fun WebLoginRoute(
    repository: EhRepository,
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
) {
    val vm: WebLoginViewModel = viewModel(
        factory = viewModelFactory {
            initializer { WebLoginViewModel(repository) }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val webViewHolder = remember { mutableStateOf<WebView?>(null) }
    val backgroundArgb = MaterialTheme.colorScheme.background.toArgb()

    LaunchedEffect(Unit) {
        vm.startPolling()
    }
    // Flipped once by the VM after a successful import; navigate exactly once.
    LaunchedEffect(state.loggedIn) {
        if (state.loggedIn) onLoggedIn()
    }
    DisposableEffect(Unit) {
        onDispose { vm.stopPolling() }
    }

    val navigateBack: () -> Unit = {
        val view = webViewHolder.value
        if (view != null && view.canGoBack()) {
            view.goBack()
        } else {
            onBack()
        }
    }
    // Forums login can be blocked / fail to render on some networks; the bounce_login.php
    // form on e-hentai.org is offered as an explicit fallback page in the same WebView.
    val openFallbackPage: () -> Unit = {
        vm.clearError()
        vm.onProgressChanged(0)
        webViewHolder.value?.loadUrl(EhUrls.SIGN_IN_BOUNCE)
    }
    BackHandler(onBack = navigateBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        WebLoginTopBar(onBack = navigateBack, completing = state.completing)
        WebLoginHint(
            progress = state.progress,
            completing = state.completing,
            error = state.error,
            onOpenFallback = openFallbackPage,
        )
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { context ->
                WebView(context).apply {
                    webViewHolder.value = this
                    setBackgroundColor(backgroundArgb)
                    configureForWebLogin(vm)
                }
            },
            update = { view ->
                view.setBackgroundColor(backgroundArgb)
            },
            onRelease = { view ->
                webViewHolder.value = null
                runCatching {
                    view.stopLoading()
                    view.removeAllViews()
                    view.destroy()
                }
            },
        )
    }
}

@Composable
private fun WebLoginTopBar(onBack: () -> Unit, completing: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = "E-Hentai（EH）网页登录",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (completing) {
            Row(
                modifier = Modifier.padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "正在确认登录…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = "安全登录",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 14.dp).size(18.dp),
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

@Composable
private fun WebLoginHint(
    progress: Int,
    completing: Boolean,
    error: String?,
    onOpenFallback: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(top = 2.dp).size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "请在下方登录 E-Hentai（EH）账号，成功后会自动返回。网页登录仅用于 e-hentai.org / forums.e-hentai.org；若遇到人机验证，请按页面提示操作。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = onOpenFallback,
            modifier = Modifier.padding(start = 14.dp).height(32.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("forums 登录页打不开？加载备选登录页", style = MaterialTheme.typography.labelMedium)
        }
        if (progress in 1..99 && !completing) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(top = 1.dp).size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "可以继续在页面中重试，或返回后使用 E-Hentai（EH）账号密码登录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Hardened WebView setup for the site's own sign-in page:
 *  - JavaScript / DOM storage / third-party cookies enabled (the form needs them)
 *  - mixed content never allowed, cleartext navigation is rejected
 *  - no file/content access, no JS bridge, no multiple windows / JS popups
 *  - WebViewClient only lets http(s) URLs load in the WebView
 */
@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configureForWebLogin(vm: WebLoginViewModel) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.setSupportMultipleWindows(false)
    settings.loadsImagesAutomatically = true
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.cacheMode = WebSettings.LOAD_DEFAULT

    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(this, true)

    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val scheme = request?.url?.scheme?.lowercase()
            // Only http/https may navigate inside the WebView; everything else is blocked.
            return scheme != "http" && scheme != "https"
        }

        @Suppress("DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            val scheme = url?.substringBefore("://", "")?.lowercase()
            return scheme != "http" && scheme != "https"
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            vm.onPageFinished()
            // Read the signed-in username from the login page DOM (read-only; no
            // JavaScript bridge). Only https pages on the two EH hosts are read.
            if (view != null && isAccountLoginUrl(url)) {
                runCatching {
                    view.evaluateJavascript(USERNAME_JS) { raw -> vm.onUsernameCaptured(raw) }
                }
            }
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            super.onReceivedError(view, request, error)
            if (request?.isForMainFrame == true) vm.onPageLoadFailed()
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            super.onProgressChanged(view, newProgress)
            vm.onProgressChanged(newProgress)
        }
    }
    loadUrl(EhUrls.SIGN_IN_PAGE)
}
