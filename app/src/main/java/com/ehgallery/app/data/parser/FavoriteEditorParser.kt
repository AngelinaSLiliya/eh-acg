package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.FavoriteEditor
import com.ehgallery.app.data.model.FavoriteState
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup

/**
 * Parses the site's addfav popup form. The site pre-fills the current note and
 * selected folder for galleries that are already in favorites.
 */
object FavoriteEditorParser {
    fun parse(body: String): FavoriteEditor? {
        val document = Jsoup.parse(body, EhUrls.HOST)
        val form = document.selectFirst("form[action*=addfav]")
            ?: document.selectFirst("form:has(select[name=favcat])")
            ?: document.selectFirst("form:has(textarea[name=favnote])")
            ?: return null
        val select = form.selectFirst("select[name=favcat]")
        val categories = select?.select("option")?.mapNotNull { option ->
            val value = option.attr("value").trim().toIntOrNull() ?: return@mapNotNull null
            if (value !in 0..9) return@mapNotNull null
            val name = ParserUtils.clean(option.text())
            FavoriteCategory(index = value, name = name.ifEmpty { "收藏夹 ${value + 1}" })
        }.orEmpty()
        val selected = select?.selectFirst("option[selected]")?.attr("value")?.trim()?.toIntOrNull()
            ?.takeIf { it in 0..9 }
        val note = form.selectFirst("textarea[name=favnote]")?.text()
            ?: form.selectFirst("input[name=favnote]")?.attr("value")
            ?: ""
        return FavoriteEditor(
            state = FavoriteState(
                favorited = selected != null,
                category = selected,
                note = note.trim(),
            ),
            categories = categories,
        )
    }
}
