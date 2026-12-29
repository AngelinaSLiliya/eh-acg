package com.ehgallery.app.data

/** Maximum number of characters kept for a persisted display name (1.1.2). */
internal const val MAX_DISPLAY_NAME_LENGTH = 64

private val WHITESPACE_RUN = Regex("\\s+")

/**
 * Normalizes a user-visible display name coming from a login response, a
 * WebView/JS capture, a typed username fallback or a forum profile page:
 * - replaces non-breaking spaces, trims leading/trailing whitespace,
 * - collapses every whitespace run (spaces, tabs, newlines, ...) to one space,
 * - truncates to [MAX_DISPLAY_NAME_LENGTH] (64) characters.
 *
 * Null or blank input becomes "". Callers treat "" as "no name" and must never
 * overwrite a known name with it.
 */
internal fun sanitizeDisplayName(name: String?): String =
    name.orEmpty()
        .replace('\u00a0', ' ')
        .replace(WHITESPACE_RUN, " ")
        .trim()
        .take(MAX_DISPLAY_NAME_LENGTH)

/**
 * Name to persist right after a native username/password sign-in: the name
 * parsed from the login response when it yields anything usable, otherwise the
 * username the user typed as a fallback (both normalized with
 * [sanitizeDisplayName]). A successful background profile fetch may later
 * overwrite it with the forum display name.
 */
internal fun loginDisplayName(returnedName: String?, typedUsername: String): String =
    sanitizeDisplayName(returnedName).ifEmpty { sanitizeDisplayName(typedUsername) }
