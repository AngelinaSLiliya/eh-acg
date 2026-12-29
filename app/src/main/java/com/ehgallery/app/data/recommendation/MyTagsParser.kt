package com.ehgallery.app.data.recommendation

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.util.Locale

/**
 * Tolerant read-only parser for E-Hentai's `/mytags` page.
 *
 * The page structure has **not** been verified against a real logged-in account
 * yet (the plan and update notes explicitly mark the DOM / Cloudflare / weight
 * semantics as unverified). This parser therefore accepts several plausible
 * shapes instead of one exact selector:
 *
 * - Rows: elements with a row class such as `usertags_tag` / `usertag` /
 *   `tag-row` / `tag-row` under `#usertags_outer`. If no explicit rows exist,
 *   the nearest container around each `tagwatch` / `taghide` / `tagweight`
 *   control is used as a row.
 * - Tag name: `data-tag` / `data-fullname` / `data-name` attributes, a
 *   `/tag/...` or `f_search=` link (URL-decoded), a `.usertags_tag_name` /
 *   `.tag_name` element, a hidden input carrying the name, or the first anchor
 *   text containing `ns:name`.
 * - State: a row-level `tagwatch` / `taghide` class, an explicit active marker
 *   on the control (`active`, `selected`, `on`, `watched`, `hidden`,
 *   `aria-pressed="true"`, `checked`, ...), or — when only one kind of control
 *   exists in the row — the presence of that control. If both kinds of controls
 *   are always rendered and neither carries an active marker, the row is
 *   treated as neutral rather than guessing. Hidden wins over watched.
 * - Weight: the numeric value of `.tagweight` (input `value` or text) or a
 *   `data-weight` attribute. A non-zero weight alone also implies LIKE (positive)
 *   or HIDE (negative). The raw weight is clamped to [-3.0, 3.0] by
 *   [TagPreference]; the site's real weight range is unverified, so values
 *   beyond the clamp saturate.
 *
 * The parser never touches the network, cookies or disk. Unrecognized pages
 * return [MyTagsImportResult.Failure] so the caller can fall back to local tag
 * preferences; login redirects and Cloudflare challenges are reported
 * separately.
 */
object MyTagsParser {
    private const val OUTER_ID = "usertags_outer"

    private val ACTIVE_CLASS_TOKENS = setOf(
        "active", "selected", "on", "watched", "hidden", "checked",
        "is-active", "is-selected", "is-watched", "is-hidden",
        "tagwatch-active", "taghide-active", "watch-active", "hide-active",
    )

    private val LOGIN_MARKERS = listOf(
        "bounce_login", "act=login", "ipb_login", "loginform",
        "name=\"username\"", "name=\"password\"", "you are not logged in",
        "not logged in", "you must be logged in",
    )

    private val CLOUDFLARE_MARKERS = listOf(
        "cf-challenge", "cf-browser-verification", "challenge-platform",
        "just a moment", "checking your browser", "cf-turnstile",
        "attention required! | cloudflare",
    )

    private val EMPTY_PAGE_MARKERS = listOf(
        "no tags", "don't have any", "do not have any", "no watched tags", "没有标签", "暂无",
    )

    private val TAG_PATTERN = Regex("[A-Za-z][A-Za-z0-9_-]*:[^\\s<>\"']+")
    private val NUMBER_PATTERN = Regex("[-+]?\\d+(?:\\.\\d+)?")

    /**
     * Parses [html]. [at] is stored as [TagPreference.updatedAt].
     */
    fun parse(html: String, at: Long = 0L): MyTagsImportResult {
        if (html.isBlank()) return MyTagsImportResult.Failure("My Tags 页面为空。")
        val document = runCatching { Jsoup.parse(html) }.getOrNull()
            ?: return MyTagsImportResult.Failure("My Tags 页面解析失败。")
        val outer = document.getElementById(OUTER_ID)
        if (outer == null) {
            if (isLoginPage(document, html)) return MyTagsImportResult.NotLoggedIn
            if (isCloudflare(document, html)) {
                return MyTagsImportResult.Failure("站点验证拦截（Cloudflare），请稍后重试或手动设置标签偏好。")
            }
            return MyTagsImportResult.Failure("My Tags 页面结构无法识别，请稍后重试或手动设置标签偏好。")
        }

        val entries = collectEntries(outer)
        if (entries.isEmpty() && !hasKnownStructure(outer) && !looksEmpty(outer)) {
            return MyTagsImportResult.Failure("My Tags 页面结构无法识别，请稍后重试或手动设置标签偏好。")
        }

        val preferences = ArrayList<TagPreference>()
        val seen = HashSet<String>()
        var watchedCount = 0
        var hiddenCount = 0
        var weightedCount = 0
        for (entry in entries) {
            val fullName = extractTagName(entry) ?: continue
            if (TagPriors.isIgnoredTag(fullName) || TagPriors.isAiTag(fullName)) continue
            if (!seen.add(fullName)) continue
            val parsed = readState(entry)
            if (parsed.state == TagPreferenceState.NORMAL) continue
            preferences += TagPreference(
                fullName = fullName,
                state = parsed.state,
                weight = parsed.weight ?: 0.0,
                source = TagPreferenceSource.MY_TAGS,
                updatedAt = at,
            )
            when (parsed.state) {
                TagPreferenceState.LIKE -> watchedCount++
                TagPreferenceState.HIDE -> hiddenCount++
                TagPreferenceState.NORMAL -> Unit
            }
            if (parsed.explicitWeight && parsed.rawWeight != null && parsed.rawWeight != 0.0) {
                weightedCount++
            }
        }
        return MyTagsImportResult.Success(
            preferences = preferences,
            watchedCount = watchedCount,
            hiddenCount = hiddenCount,
            weightedCount = weightedCount,
        )
    }

    /** True when [html] looks like a login page (used by the client on redirects too). */
    fun isLoginPage(html: String): Boolean {
        if (html.isBlank()) return false
        val document = runCatching { Jsoup.parse(html) }.getOrNull() ?: return false
        return isLoginPage(document, html)
    }

    private fun isLoginPage(document: Document, html: String): Boolean {
        val lower = html.lowercase(Locale.ROOT)
        if (LOGIN_MARKERS.any { lower.contains(it) }) return true
        if (document.getElementById(OUTER_ID) != null) return false
        return document.selectFirst(
            "form[action*=bounce_login], #loginform, form[name=login], input[name=UserName], input[name=PassWord]",
        ) != null
    }

    private fun isCloudflare(document: Document, html: String): Boolean {
        val lower = html.lowercase(Locale.ROOT)
        if (CLOUDFLARE_MARKERS.any { lower.contains(it) }) return true
        val title = document.title().lowercase(Locale.ROOT)
        return title.contains("just a moment") || title.contains("attention required")
    }

    // ---------------------------------------------------------------------
    // Row discovery
    // ---------------------------------------------------------------------

    private fun collectEntries(outer: Element): List<Element> {
        val explicitRows = outer.allElements.filter { it !== outer && isRowElement(it) }
        if (explicitRows.isNotEmpty()) return innermost(explicitRows)

        // Fallback: the nearest container around each state/weight control.
        val controls = outer.allElements.filter { it !== outer && controlTokens(it).isNotEmpty() }
        if (controls.isEmpty()) return emptyList()
        val chosen = LinkedHashSet<Element>()
        for (control in controls) {
            var node: Element? = control.parent()
            var row: Element? = null
            while (node != null && node !== outer) {
                if (hasNameSource(node)) {
                    row = node
                    break
                }
                node = node.parent()
            }
            if (row == null) row = control.parent()
            if (row != null && row !== outer) chosen += row
        }
        return innermost(chosen.toList())
    }

    /** Drops containers that are ancestors of another candidate (keeps innermost rows). */
    private fun innermost(candidates: List<Element>): List<Element> {
        if (candidates.size <= 1) return candidates
        return candidates.filter { candidate ->
            candidates.none { other ->
                other !== candidate && candidate.parents().any { it === other }
            }
        }
    }

    private fun isRowElement(element: Element): Boolean {
        val tokens = element.classNames().map { it.lowercase(Locale.ROOT) }
        val rowToken = tokens.any {
            it == "usertags_tag" || it == "usertag" || it == "mytag" || it == "mytags_tag" ||
                it == "tag-row" || it == "tag_row" || it == "tagrow" ||
                it == "tag-entry" || it == "tag_entry" || it == "usertags_tag_row"
        }
        if (!rowToken) return false
        return tokens.none {
            it.endsWith("_name") || it.endsWith("_controls") || it.endsWith("_actions") ||
                it.endsWith("_header") || it.endsWith("_list") || it.endsWith("_watch") ||
                it.endsWith("_hide") || it.endsWith("_weight") || it.endsWith("_name_wrap")
        }
    }

    private fun hasKnownStructure(outer: Element): Boolean {
        if (outer.allElements.any { it !== outer && (isRowElement(it) || controlTokens(it).isNotEmpty()) }) {
            return true
        }
        return outer.allElements.any { element ->
            val tokens = element.classNames().map { it.lowercase(Locale.ROOT) }
            tokens.any {
                it == "usertags_taglist" || it == "usertags_inner" || it == "usertags_header" ||
                    it == "usertags_tag_name" || it == "usertags_list"
            }
        }
    }

    private fun looksEmpty(outer: Element): Boolean {
        val text = outer.text().lowercase(Locale.ROOT)
        return EMPTY_PAGE_MARKERS.any { text.contains(it) }
    }

    // ---------------------------------------------------------------------
    // Tag name extraction
    // ---------------------------------------------------------------------

    private fun hasNameSource(element: Element): Boolean {
        if (extractTagName(element) != null) return true
        // The element itself may only wrap the name/control markup.
        return element.allElements.any { it !== element && extractTagName(it) != null }
    }

    private fun extractTagName(entry: Element): String? {
        // 1) Explicit data attributes.
        for (element in entry.allElements) {
            for (attribute in DATA_TAG_ATTRIBUTES) {
                val value = element.attr(attribute).trim()
                if (value.contains(':')) {
                    TagPriors.normalizeFullName(value)?.let { return it }
                }
            }
        }
        // 2) Dedicated name element (anchor href first, then text).
        val nameElement = entry.allElements.firstOrNull { element ->
            val tokens = element.classNames().map { it.lowercase(Locale.ROOT) }
            tokens.any {
                it == "usertags_tag_name" || it == "tag_name" || it == "tagname" ||
                    it == "tag-name" || it == "mytag_name"
            }
        }
        if (nameElement != null) {
            fromNameElement(nameElement)?.let { return it }
        }
        // 3) A link that points at a tag / tag search.
        val tagLink = entry.allElements.firstOrNull { element ->
            element.tagName() == "a" && isTagLink(element) && !isControlElement(element)
        }
        if (tagLink != null) {
            fromLink(tagLink)?.let { return it }
        }
        // 4) A hidden input carrying the tag full name.
        for (element in entry.allElements) {
            if (element.tagName() != "input") continue
            val value = element.attr("value").trim()
            if (value.contains(':')) TagPriors.normalizeFullName(value)?.let { return it }
            val name = element.attr("name").trim()
            if (name.contains(':')) TagPriors.normalizeFullName(name)?.let { return it }
        }
        // 5) First non-control anchor text.
        val firstAnchor = entry.allElements.firstOrNull { element ->
            element.tagName() == "a" && !isControlElement(element)
        }
        if (firstAnchor != null) {
            val text = firstAnchor.text().trim()
            if (text.contains(':')) TagPriors.normalizeFullName(text)?.let { return it }
        }
        // 6) Any `ns:name` token in the row text.
        val text = entry.text()
        if (text.contains(':')) {
            TAG_PATTERN.find(text)?.let { TagPriors.normalizeFullName(it.value)?.let { name -> return name } }
        }
        return null
    }

    private fun fromNameElement(element: Element): String? {
        val href = element.attr("href").trim()
        if (href.isNotEmpty()) fromHref(href)?.let { return it }
        val text = element.text().trim()
        if (text.contains(':')) TagPriors.normalizeFullName(text)?.let { return it }
        val anchor = element.allElements.firstOrNull { it.tagName() == "a" && isTagLink(it) }
        if (anchor != null) fromLink(anchor)?.let { return it }
        val input = element.allElements.firstOrNull { it.tagName() == "input" && it.attr("value").contains(':') }
        if (input != null) TagPriors.normalizeFullName(input.attr("value"))?.let { return it }
        return null
    }

    private fun isTagLink(element: Element): Boolean {
        val href = element.attr("href")
        if (href.isBlank()) return false
        return href.contains("/tag/") || href.contains("f_search=") || href.contains("tag=")
    }

    private fun fromLink(element: Element): String? = fromHref(element.attr("href"))

    private fun fromHref(href: String): String? {
        val trimmed = href.trim()
        if (trimmed.isEmpty()) return null
        val raw = when {
            trimmed.contains("/tag/") -> trimmed.substringAfter("/tag/").substringBefore('?').substringBefore('#').trim('/')
            trimmed.contains("f_search=") -> trimmed.substringAfter("f_search=").substringBefore('&').substringBefore('#')
            trimmed.contains("tag=") -> trimmed.substringAfter("tag=").substringBefore('&').substringBefore('#')
            else -> return null
        }
        if (raw.isBlank()) return null
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).replace('+', ' ')
        val withoutPrefix = decoded.trim().removePrefix("tag:").trim()
        return TagPriors.normalizeFullName(withoutPrefix)
    }

    // ---------------------------------------------------------------------
    // State + weight extraction
    // ---------------------------------------------------------------------

    private data class ParsedState(
        val state: TagPreferenceState,
        val weight: Double?,
        val rawWeight: Double? = null,
        val explicitWeight: Boolean = false,
    )

    private fun readState(entry: Element): ParsedState {
        val entryTokens = entry.classNames().map { it.lowercase(Locale.ROOT) }
        var watched = entryTokens.any { isWatchToken(it) }
        var hidden = entryTokens.any { isHideToken(it) }

        val watchControls = ArrayList<Element>()
        val hideControls = ArrayList<Element>()
        val weightControls = ArrayList<Element>()
        for (element in entry.allElements) {
            if (element === entry) continue
            val tokens = element.classNames().map { it.lowercase(Locale.ROOT) }
            if (tokens.any { isWatchToken(it) }) watchControls += element
            if (tokens.any { isHideToken(it) }) hideControls += element
            if (tokens.any { isWeightToken(it) }) weightControls += element
        }

        val watchState = controlState(watchControls)
        val hideState = controlState(hideControls)
        if (watchState.explicit) {
            if (watchState.active) watched = true
        } else if (watchControls.isNotEmpty() && hideControls.isEmpty()) {
            // Only a watch control is rendered: its presence is the state.
            watched = true
        }
        if (hideState.explicit) {
            if (hideState.active) hidden = true
        } else if (hideControls.isNotEmpty() && watchControls.isEmpty()) {
            // Only a hide control is rendered: its presence is the state.
            hidden = true
        }
        // Row-level data attributes.
        val dataState = entry.attr("data-state").lowercase(Locale.ROOT)
        if (dataState.contains("hide") || dataState.contains("hidden")) hidden = true
        if (dataState.contains("watch") || dataState.contains("watched")) watched = true
        if (isTruthy(entry.attr("data-watch")) || isTruthy(entry.attr("data-watched"))) watched = true
        if (isTruthy(entry.attr("data-hide")) || isTruthy(entry.attr("data-hidden"))) hidden = true

        // Weight: explicit numeric value on a control or the row.
        var rawWeight: Double? = null
        var explicitWeight = false
        for (element in weightControls) {
            val raw = if (element.tagName() == "input") {
                element.attr("value")
            } else {
                element.attr("data-weight").ifBlank { element.text() }
            }
            val parsed = parseWeight(raw)
            if (parsed != null) {
                rawWeight = parsed
                explicitWeight = true
            }
        }
        if (rawWeight == null) {
            for (attribute in listOf("data-weight", "data-tag-weight")) {
                val parsed = parseWeight(entry.attr(attribute))
                if (parsed != null) {
                    rawWeight = parsed
                    explicitWeight = true
                    break
                }
            }
        }

        // Hidden wins over watched; an explicit weight can imply a state on its own.
        val state: TagPreferenceState
        val weight: Double
        when {
            hidden -> {
                state = TagPreferenceState.HIDE
                weight = if (rawWeight != null && rawWeight != 0.0) {
                    -kotlin.math.abs(rawWeight)
                } else {
                    -FeedbackStore.DEFAULT_HIDE_WEIGHT
                }
            }
            watched -> {
                state = TagPreferenceState.LIKE
                weight = if (rawWeight != null && rawWeight != 0.0) {
                    kotlin.math.abs(rawWeight)
                } else {
                    FeedbackStore.DEFAULT_LIKE_WEIGHT
                }
            }
            rawWeight != null && rawWeight != 0.0 -> {
                state = if (rawWeight < 0.0) TagPreferenceState.HIDE else TagPreferenceState.LIKE
                weight = rawWeight
            }
            else -> {
                state = TagPreferenceState.NORMAL
                weight = 0.0
            }
        }
        val clamped = weight.coerceIn(
            -FeedbackStore.MAX_PREFERENCE_WEIGHT,
            FeedbackStore.MAX_PREFERENCE_WEIGHT,
        )
        return ParsedState(
            state = state,
            weight = if (state == TagPreferenceState.NORMAL) null else clamped,
            rawWeight = rawWeight,
            explicitWeight = explicitWeight,
        )
    }

    private data class ControlState(val explicit: Boolean, val active: Boolean)

    /**
     * Inspects the controls of one kind (watch or hide). A checkbox/radio input
     * is always explicit (checked or not); other elements are explicit only when
     * they carry an active marker.
     */
    private fun controlState(controls: List<Element>): ControlState {
        var explicit = false
        var active = false
        for (element in controls) {
            if (isCheckableInput(element)) {
                explicit = true
                if (isCheckableInputChecked(element)) active = true
                continue
            }
            if (hasActiveMarker(element)) {
                explicit = true
                if (isControlActive(element)) active = true
            }
        }
        return ControlState(explicit = explicit, active = active)
    }

    private fun isCheckableInput(element: Element): Boolean {
        if (element.tagName() != "input") return false
        val type = element.attr("type").lowercase(Locale.ROOT)
        return type == "checkbox" || type == "radio"
    }

    private fun isCheckableInputChecked(element: Element): Boolean {
        if (element.hasAttr("checked")) return true
        val value = element.attr("value").lowercase(Locale.ROOT)
        return value == "1" || value == "on" || value == "true"
    }

    private fun hasActiveMarker(element: Element): Boolean {
        val tokens = element.classNames().map { it.lowercase(Locale.ROOT) }
        if (tokens.any { it in ACTIVE_CLASS_TOKENS }) return true
        for (attribute in listOf("aria-pressed", "aria-checked", "data-active", "data-selected", "data-watched", "data-hidden")) {
            if (isTruthy(element.attr(attribute))) return true
        }
        val state = element.attr("data-state").lowercase(Locale.ROOT)
        return state.contains("active") || state.contains("selected") || state.contains("watched") || state.contains("hidden")
    }

    private fun isControlActive(element: Element): Boolean {
        val tokens = element.classNames().map { it.lowercase(Locale.ROOT) }
        if (tokens.any { it in ACTIVE_CLASS_TOKENS }) return true
        val text = element.text().trim().lowercase(Locale.ROOT)
        return text.contains("unwatch") || text.contains("watched") || text.contains("已关注") ||
            text.contains("已监视") || text.contains("unhide") || text.contains("hidden") ||
            text.contains("已隐藏") || text.contains("取消隐藏")
    }

    private fun controlTokens(element: Element): List<String> =
        element.classNames().map { it.lowercase(Locale.ROOT) }.filter {
            isWatchToken(it) || isHideToken(it) || isWeightToken(it)
        }

    private fun isControlElement(element: Element): Boolean = controlTokens(element).isNotEmpty()

    private fun isWatchToken(token: String): Boolean =
        token == "tagwatch" || token == "tag-watch" || token == "tag_watch" || token == "watch"

    private fun isHideToken(token: String): Boolean =
        token == "taghide" || token == "tag-hide" || token == "tag_hide" || token == "hide"

    private fun isWeightToken(token: String): Boolean =
        token == "tagweight" || token == "tag-weight" || token == "tag_weight" || token == "weight"

    private fun isTruthy(value: String): Boolean {
        val lower = value.trim().lowercase(Locale.ROOT)
        return lower == "true" || lower == "1" || lower == "yes" || lower == "on"
    }

    private fun parseWeight(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val match = NUMBER_PATTERN.find(raw.trim()) ?: return null
        return match.value.toDoubleOrNull()
    }

    private val DATA_TAG_ATTRIBUTES = listOf("data-tag", "data-fullname", "data-tag-name", "data-name")
}
