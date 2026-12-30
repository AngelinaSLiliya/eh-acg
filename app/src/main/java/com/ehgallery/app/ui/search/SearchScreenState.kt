package com.ehgallery.app.ui.search

/**
 * The Search screen must only treat the IME as its own when its input actually
 * has focus. Window-wide IME visibility may belong to a local-search field on
 * Favorites/History, whose pager pages remain composed beside Search.
 */
internal fun isSearchImeActive(fieldFocused: Boolean, imeVisible: Boolean): Boolean =
    fieldFocused && imeVisible
