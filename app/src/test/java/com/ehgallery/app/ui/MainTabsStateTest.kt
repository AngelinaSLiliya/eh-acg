package com.ehgallery.app.ui

import com.ehgallery.app.ui.search.isSearchImeActive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression cover for the 1.3.0 tab/IME races found during local testing. */
class MainTabsStateTest {
    @Test
    fun visibleImeBlocksPagerEvenAfterTheSearchFieldClearedFocus() {
        // Enter clears the search field's focus immediately, but the IME is
        // still retracting. A simultaneous right-swipe must not reach Favorites.
        assertFalse(
            isMainPagerEnabled(
                selectedTab = Routes.SEARCH,
                imeVisible = true,
                hideBottomBar = false,
                settingsInSubpage = false,
            ),
        )
        assertTrue(
            isMainPagerEnabled(
                selectedTab = Routes.SEARCH,
                imeVisible = false,
                hideBottomBar = false,
                settingsInSubpage = false,
            ),
        )
    }

    @Test
    fun pagerStillHonorsSettingsSubpageAndHiddenBar() {
        assertFalse(
            isMainPagerEnabled(
                selectedTab = Routes.SETTINGS,
                imeVisible = false,
                hideBottomBar = false,
                settingsInSubpage = true,
            ),
        )
        assertFalse(
            isMainPagerEnabled(
                selectedTab = Routes.SEARCH,
                imeVisible = false,
                hideBottomBar = true,
                settingsInSubpage = false,
            ),
        )
    }

    @Test
    fun bottomBarCannotHideOverFavoritesWhenSelectedTabIsStale() {
        assertFalse(shouldHideMainBottomBar(Routes.SEARCH, Routes.FAVORITES, true))
        assertFalse(shouldHideMainBottomBar(Routes.SEARCH, Routes.SEARCH, false))
        assertFalse(shouldHideMainBottomBar(Routes.FAVORITES, Routes.SEARCH, true))
        assertTrue(shouldHideMainBottomBar(Routes.SEARCH, Routes.SEARCH, true))
    }

    @Test
    fun onlyTheSearchInputsOwnFocusMakesTheSearchImeActive() {
        // The window IME can belong to Favorites/History local search while the
        // adjacent Search page is still composed off-screen.
        assertFalse(isSearchImeActive(fieldFocused = false, imeVisible = true))
        assertFalse(isSearchImeActive(fieldFocused = true, imeVisible = false))
        assertTrue(isSearchImeActive(fieldFocused = true, imeVisible = true))
    }
}
