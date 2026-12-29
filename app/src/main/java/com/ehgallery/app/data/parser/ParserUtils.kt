package com.ehgallery.app.data.parser

import com.ehgallery.app.data.net.EhException
import org.jsoup.Jsoup
import java.util.Locale

internal object ParserUtils {
    fun parseCount(text: String?): Int? {
        if (text == null) return null
        val digits = text.replace(",", "").filter { it.isDigit() }
        return digits.toIntOrNull()
    }

    fun parseInt(text: String?): Int? =
        text?.trim()?.replace(",", "")?.toIntOrNull()

    fun parseDouble(text: String?): Double? =
        text?.trim()?.let { runCatching { it.toDouble() }.getOrNull() }

    fun parseFloat(text: String?): Double? =
        text?.trim()?.let { runCatching { it.toDouble() }.getOrNull() }

    fun extractDigits(text: String?): Int? =
        text?.let { Regex("""\d[\d,]*""").find(it)?.value?.replace(",", "")?.toIntOrNull() }

    fun clean(value: String?): String =
        value.orEmpty().replace('\u00a0', ' ').replace(Regex("\\s+"), " ").trim()

    fun fromHtml(html: String) = Jsoup.parse(html)

    fun totalCountFromSearchText(text: String?): Int? {
        val clean = clean(text)
        if (clean.isEmpty()) return null
        if (clean.contains("No hits found", ignoreCase = true) || clean.contains("No results", ignoreCase = true)) return 0
        Regex("""([\d,]+)\s+results?""", RegexOption.IGNORE_CASE).find(clean)?.let {
            return it.groupValues[1].replace(",", "").toIntOrNull()
        }
        return null
    }

    /**
     * Raises a useful error for login walls, removed galleries and common site
     * error pages. Returns normally otherwise.
     */
    fun detectError(html: String) {
        if (html.contains("This page requires you to log on") && html.contains("ipb_login_form")) {
            throw EhException.NotLoggedIn
        }
        // E-Hentai answers overly frequent page/search loads with an HTTP 200
        // interstitial ("You are opening pages too fast...") and temporarily
        // bans shared/VPN exit IPs. Detect those before the generic `.d p`
        // error page so callers can show a rate-limit message instead of
        // misreporting the site as unreachable or "layout changed".
        val lower = html.lowercase(Locale.US)
        if (RATE_LIMIT_MARKERS.any { lower.contains(it) }) {
            throw EhException.RateLimited()
        }
        if (html.contains("Gallery Not Available", ignoreCase = true)) {
            val text = Jsoup.parse(html).selectFirst(".d p, .d")?.text()?.trim()
            throw EhException.Site(
                text?.takeIf { it.isNotBlank() } ?: "该画廊当前不可用（可能已删除、隐藏或需要登录）。",
            )
        }
        if (html.contains("This gallery is pining for the fjords", ignoreCase = true)) {
            throw EhException.Site("该画廊已被移除或不可用。")
        }
        if (html.contains("you lose all rights to complain about it in the future", ignoreCase = true)) {
            throw EhException.Site("该画廊包含站点要求确认的内容提示，请稍后在网页端确认后再试。")
        }
        val error = Regex("""<div class="d">\s*<p>([^<]+)</p>""").find(html)
        if (error != null && !html.contains("ipb_login_form")) {
            throw EhException.Site(clean(error.groupValues[1]))
        }
    }

    private val RATE_LIMIT_MARKERS = listOf(
        "you are opening pages too fast",
        "opening pages too fast",
        "you are searching too fast",
        "searching too fast",
        "searching too quickly",
        "temporarily banned",
        "excessive pageloads",
    )
}
