package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.UserProfile
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup

object ProfileParser {
    /** Finds the "showuser=..." link on the forums index. */
    fun parseProfileUrl(html: String): String? {
        val document = Jsoup.parse(html, EhUrls.FORUMS)
        val links = document.select("#userlinks a[href]")
        for (link in links) {
            val href = link.absUrl("href").ifEmpty { link.attr("href") }
            if (href.contains("showuser=", ignoreCase = true)) return href
        }
        return null
    }

    /** Parses the forums profile page. */
    fun parseProfile(html: String, baseUrl: String): UserProfile? {
        val document = Jsoup.parse(html, baseUrl)
        val profileName = document.selectFirst("#profilename")
        val name = ParserUtils.clean(
            profileName?.child(0)?.text()?.takeIf { it.isNotBlank() } ?: profileName?.text(),
        )
        if (name.isEmpty()) return null
        val avatar = runCatching {
            val sibling = profileName?.nextElementSibling()?.nextElementSibling()
            val img = sibling?.selectFirst("img")
            val raw = img?.absUrl("src")?.takeIf { it.isNotBlank() }
                ?: img?.attr("src")?.trim().orEmpty()
            raw.takeIf { it.isNotBlank() }?.let { url ->
                when {
                    url.startsWith("http") -> url
                    url.startsWith("//") -> "https:$url"
                    else -> EhUrls.FORUMS + url.trimStart('/')
                }
            }
        }.getOrNull()
        return UserProfile(displayName = name, avatarUrl = avatar)
    }
}
