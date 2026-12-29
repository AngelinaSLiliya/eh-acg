package com.ehgallery.app.data.net

sealed class EhException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The request could not reach the site or an image host. */
    class Network(cause: Throwable) : EhException("network", cause)

    /** The site answered with a non-success HTTP status. */
    class Http(val code: Int, val bodySnippet: String? = null) : EhException("http_$code")

    /** Not signed in, or the login session expired. */
    data object NotLoggedIn : EhException("not_logged_in")

    /** A Cloudflare / anti-bot challenge was returned instead of the page. */
    data object Cloudflare : EhException("cloudflare")

    /**
     * The site answered with a rate-limit / temporary-ban interstitial (HTTP
     * 200, e.g. "You are opening pages too fast") instead of real content.
     * Kept separate from [Parse] and [Network] so the connection diagnostic can
     * say "exit IP is being throttled" instead of "site unreachable".
     */
    class RateLimited : EhException("rate_limited")

    /** The page was reachable but no longer has the expected structure. */
    class Parse(message: String) : EhException(message)

    /** A message explicitly returned by the site (bad query, missing gallery, etc.). */
    class Site(message: String) : EhException(message)

    /** Local input validation failed before a request was sent. */
    class Validation(message: String) : EhException(message)
}

class EhAuthException(message: String) : Exception(message)
