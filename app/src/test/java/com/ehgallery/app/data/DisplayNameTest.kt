package com.ehgallery.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure JVM tests for the display-name normalization used by the 1.1.2 login
 * fixes (login fallback, WebView capture, profile refresh). No Android needed.
 */
class DisplayNameTest {
    @Test
    fun sanitizeTrimsAndCollapsesWhitespace() {
        assertEquals("", sanitizeDisplayName(null))
        assertEquals("", sanitizeDisplayName(""))
        assertEquals("", sanitizeDisplayName("   \t\n  "))
        assertEquals("Tester", sanitizeDisplayName("  Tester  "))
        assertEquals("Foo Bar", sanitizeDisplayName("Foo   Bar"))
        assertEquals("Foo Bar Baz", sanitizeDisplayName("Foo\tBar\nBaz"))
        assertEquals("Foo Bar", sanitizeDisplayName("  Foo \t\n  Bar  "))
        // Non-breaking spaces count as whitespace too.
        assertEquals("A B", sanitizeDisplayName("A\u00a0\u00a0B"))
        assertEquals("测试 用户", sanitizeDisplayName("  测试   用户 "))
    }

    @Test
    fun sanitizeTruncatesToSixtyFourCharacters() {
        assertEquals(64, MAX_DISPLAY_NAME_LENGTH)
        val exactly64 = "a".repeat(64)
        assertEquals(exactly64, sanitizeDisplayName(exactly64))
        assertEquals(exactly64, sanitizeDisplayName("a".repeat(70)))
        assertEquals(64, sanitizeDisplayName("x".repeat(100)).length)
        // Whitespace is collapsed and trimmed before truncation.
        assertEquals(exactly64, sanitizeDisplayName("  " + "a".repeat(70) + "   tail  "))
        assertEquals("Foo Bar", sanitizeDisplayName("  Foo   Bar  "))
    }

    @Test
    fun loginDisplayNamePrefersTheResponseNameAndFallsBackToTheTypedUsername() {
        assertEquals("Tester", loginDisplayName("Tester", "typed-user"))
        assertEquals("typed-user", loginDisplayName(null, "typed-user"))
        assertEquals("typed-user", loginDisplayName("   ", "  typed-user  "))
        assertEquals("Foo Bar", loginDisplayName("  Foo   Bar  ", "typed-user"))
        // The typed fallback is normalized (trim/collapse/truncate) as well.
        assertEquals("user name", loginDisplayName(null, "  user   name  "))
        assertEquals("a".repeat(64), loginDisplayName(null, "a".repeat(80)))
        assertEquals("", loginDisplayName(null, "   "))
        assertEquals("", loginDisplayName("  ", "   "))
    }
}
