package com.ehgallery.app.data.parser

import org.jsoup.Jsoup

object LoginParser {
    private val successPattern = Regex("""<p>\s*You are now logged in as:\s*(.+?)<""", RegexOption.DOT_MATCHES_ALL)
    private val errorPattern = Regex(
        """<h4>The error returned was:</h4>\s*<p>(.+?)</p>|<span class="postcolor">(.+?)</span>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** Returns the display name shown by the login response, if present. */
    fun parseDisplayName(html: String): String? {
        val name = successPattern.find(html)?.groupValues?.get(1) ?: return null
        return ParserUtils.clean(Jsoup.parse(name).text())
    }

    /** Returns the site's login error message, if present. */
    fun parseError(html: String): String? {
        val match = errorPattern.find(html) ?: return null
        val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
        return ParserUtils.clean(Jsoup.parse(raw).text()).takeIf { it.isNotEmpty() }
    }
}

