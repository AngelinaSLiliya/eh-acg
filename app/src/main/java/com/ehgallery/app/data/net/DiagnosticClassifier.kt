package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.DiagnosticIssue
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Classifies a failed diagnostic step so the settings screen can explain what
 * went wrong (network unreachable vs. Cloudflare vs. rate limited vs. parse
 * problem) instead of showing one "unreachable" label for everything.
 */
internal object DiagnosticClassifier {
    /**
     * Failures worth one automatic retry. These are the ones a VPN tunnel that
     * is still settling, a stale pooled connection or a brief node hiccup
     * typically produces. Site policy answers (Cloudflare, 403, 429, a
     * rate-limit page) are not retried because hammering would only make them
     * worse.
     */
    private val transientIssues = setOf(
        DiagnosticIssue.DNS,
        DiagnosticIssue.TIMEOUT,
        DiagnosticIssue.CONNECT,
        DiagnosticIssue.TLS,
        DiagnosticIssue.NETWORK,
        DiagnosticIssue.HTTP_5XX,
    )

    fun isTransient(issue: DiagnosticIssue?): Boolean = issue in transientIssues

    /** Classifies an error thrown while fetching/parsing the e-hentai.org home page. */
    fun siteIssue(error: Throwable): DiagnosticIssue = when (error) {
        is EhException.Cloudflare -> DiagnosticIssue.CLOUDFLARE
        is EhException.NotLoggedIn -> DiagnosticIssue.LOGIN_REQUIRED
        is EhException.RateLimited -> DiagnosticIssue.RATE_LIMITED_PAGE
        is EhException.Http -> httpIssue(error.code)
        is EhException.Site -> DiagnosticIssue.SITE_MESSAGE
        is EhException.Parse -> DiagnosticIssue.PARSE_ERROR
        is EhException.Network -> ioIssue(error.cause)
        else -> ioIssue(error)
    }

    /** Classifies an IOException thrown while requesting a cover image. */
    fun coverIssue(error: Throwable): DiagnosticIssue = when (error) {
        is EhException.Network -> ioIssue(error.cause)
        is EhException.Cloudflare -> DiagnosticIssue.CLOUDFLARE
        is EhException.NotLoggedIn -> DiagnosticIssue.LOGIN_REQUIRED
        is EhException.RateLimited -> DiagnosticIssue.RATE_LIMITED_PAGE
        is EhException.Http -> httpIssue(error.code)
        else -> ioIssue(error)
    }

    /**
     * Returns null when the response is a usable image; otherwise the failure
     * kind (including "2xx but HTML" which usually means an interstitial or a
     * placeholder page).
     */
    fun coverResponseIssue(code: Int, contentType: String?): DiagnosticIssue? {
        val isImage = contentType?.startsWith("image/", ignoreCase = true) == true
        if (code in 200..299 && isImage) return null
        return when {
            code == 401 || code == 403 -> DiagnosticIssue.HTTP_403
            code == 429 -> DiagnosticIssue.HTTP_429
            code in 500..599 -> DiagnosticIssue.HTTP_5XX
            code !in 200..299 -> DiagnosticIssue.HTTP_OTHER
            else -> DiagnosticIssue.NOT_IMAGE
        }
    }

    fun httpIssue(code: Int): DiagnosticIssue = when {
        code == 401 || code == 403 -> DiagnosticIssue.HTTP_403
        code == 429 -> DiagnosticIssue.HTTP_429
        code in 500..599 -> DiagnosticIssue.HTTP_5XX
        else -> DiagnosticIssue.HTTP_OTHER
    }

    fun ioIssue(error: Throwable?): DiagnosticIssue = when (error) {
        is UnknownHostException -> DiagnosticIssue.DNS
        is SocketTimeoutException -> DiagnosticIssue.TIMEOUT
        is SSLException -> DiagnosticIssue.TLS
        is ConnectException -> DiagnosticIssue.CONNECT
        is IOException -> DiagnosticIssue.NETWORK
        else -> DiagnosticIssue.UNKNOWN
    }
}
