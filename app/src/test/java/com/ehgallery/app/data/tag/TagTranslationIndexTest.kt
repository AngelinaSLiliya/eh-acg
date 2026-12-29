package com.ehgallery.app.data.tag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TagTranslationIndexTest {
    private val sampleTsv = """
        #tagdb	1
        #source	EhTagTranslation/Database	v-test	CC BY-NC-SA 3.0 CN
        #ns	character	角色
        #ns	female	女性
        #ns	male	男性
        #ns	parody	原作
        #count	6
        parody	blue archive	蔚蓝档案
        parody	touhou project	东方Project
        parody	halo	光环
        female	halo	光环
        male	halo	光环
        female	stockings	长筒袜
        female	big breasts	巨乳
        other	ai generated	AI生成
    """.trimIndent() + "\n"

    private val index = TagTranslationIndex.parseTsv(sampleTsv)

    @Test
    fun chineseQueryResolvesToTheEnglishTag() {
        val suggestions = index.suggest("蔚蓝")
        assertEquals("parody:blue archive", suggestions.first().fullName)
        assertEquals("蔚蓝档案", suggestions.first().translation)
        assertEquals("原作", suggestions.first().namespaceLabel)

        assertEquals("parody:blue archive", index.exact("蔚蓝档案")?.fullName)
        // English name, fullName and case-insensitive queries work too.
        assertEquals("parody:blue archive", index.exact("Blue Archive")?.fullName)
        assertEquals("parody:blue archive", index.exact("parody:blue archive")?.fullName)
        assertEquals("female:stockings", index.exact("Stockings")?.fullName)
        assertEquals("parody:touhou project", index.exact("东方project")?.fullName)
        assertNull(index.exact("不存在的标签"))
        assertNull(index.exact("   "))
    }

    @Test
    fun englishAndNamespacePrefixesAreSuggested() {
        assertTrue(index.suggest("blue").any { it.fullName == "parody:blue archive" })
        assertTrue(index.suggest("parody:blue").any { it.fullName == "parody:blue archive" })
        assertTrue(index.suggest("stock").any { it.fullName == "female:stockings" })
        assertTrue(index.suggest("原作的").isEmpty())
    }

    @Test
    fun exactDuplicateTranslationsPreferContentNamespaces() {
        val suggestions = index.suggest("光环")
        assertEquals("parody:halo", suggestions.first().fullName)
        assertEquals(3, suggestions.size)
        // parody > female > male by namespace priority.
        assertEquals(listOf("parody:halo", "female:halo", "male:halo"), suggestions.map { it.fullName })
        assertEquals("parody:halo", index.exact("光环")?.fullName)
    }

    @Test
    fun limitAndUnmatchedQueriesAreHandled() {
        assertEquals(1, index.suggest("蔚蓝", limit = 1).size)
        assertTrue(index.suggest("没有这样的标签").isEmpty())
        assertTrue(index.suggest("  ").isEmpty())
        assertTrue(index.suggest("蔚蓝", limit = 0).isEmpty())
    }

    @Test
    fun translationLooksUpTheExactNamespaceAndNormalizesWhitespaceAndCase() {
        assertEquals("蔚蓝档案", index.translation("parody", "blue archive"))
        assertEquals("巨乳", index.translation("female", "big breasts"))
        assertEquals("AI生成", index.translation("other", "ai generated"))
        // Casing and repeated/surrounding whitespace are normalized on both parts.
        assertEquals("蔚蓝档案", index.translation(" Parody ", "Blue   Archive"))
        assertEquals("蔚蓝档案", index.translation("PARODY", "BLUE ARCHIVE"))
        assertEquals("光环", index.translation("parody", "halo"))
        assertEquals("光环", index.translation("female", "halo"))
        assertEquals("光环", index.translation("male", "halo"))
        // Translation is only returned for a known tag; there is no English fallback.
        assertNull(index.translation("artist", "koizumi"))
        assertNull(index.translation("female", "halo extra"))
        // Same English name in another namespace must not resolve across namespaces.
        assertNull(index.translation("artist", "blue archive"))
        assertNull(index.translation("parody", "stockings"))
        assertNull(index.translation("artist", "AI Generated"))
        // Blank namespace/name never matches.
        assertNull(index.translation("", "blue archive"))
        assertNull(index.translation("parody", "   "))
        assertNull(index.translation("   ", ""))
    }

    @Test
    fun parserSkipsCommentsAndMalformedRows() {
        val tsv = """
            #tagdb	1
            #ns	parody	原作
            #ns	broken
            # unrelated comment
            parody	blue archive	蔚蓝档案
            only-one-column
            female	stockings
            female	stockings	长筒袜
        """.trimIndent()
        val parsed = TagTranslationIndex.parseTsv(tsv)
        assertEquals(2, parsed.size)
        assertEquals("parody:blue archive", parsed.exact("蔚蓝档案")?.fullName)
    }

    @Test
    fun bundledAssetContainsTheRequestedBlueArchiveTag() {
        val candidates = listOf(
            File("src/main/assets/tags_zh.tsv"),
            File("app/src/main/assets/tags_zh.tsv"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("bundled tags_zh.tsv not found (test working dir: ${File(".").absolutePath})", file)
        val bundled = TagTranslationIndex.parseTsv(file!!.readText(Charsets.UTF_8))
        assertTrue("expected > 40000 tags, got ${bundled.size}", bundled.size > 40_000)
        val blueArchive = bundled.exact("蔚蓝档案")
        assertEquals("parody:blue archive", blueArchive?.fullName)
        assertEquals("蔚蓝档案", bundled.suggest("蔚蓝档案").first().translation)
        assertEquals("parody:blue archive", bundled.suggest("Blue Archive").first().fullName)
        assertEquals("parody:touhou project", bundled.exact("东方Project")?.fullName)

        // 1.1: exact namespace:name Chinese translation lookup against the bundled table.
        assertEquals("蔚蓝档案", bundled.translation("parody", "blue archive"))
        assertEquals("巨乳", bundled.translation("female", "big breasts"))
        assertEquals("AI生成", bundled.translation("other", "ai generated"))
        // Not in the table -> null (no English/fallback value).
        assertNull(bundled.translation("artist", "koizumi"))
        // Namespaced lookup: `halo` exists under several namespaces with DIFFERENT
        // translations, so a name-only lookup would be ambiguous/wrong.
        assertEquals("光环", bundled.translation("parody", "halo"))
        assertEquals("光环", bundled.translation("female", "halo"))
        assertEquals("光环", bundled.translation("male", "halo"))
        assertEquals("HALO", bundled.translation("artist", "halo"))
        // `stockings` exists under female (and male) but not under parody.
        assertEquals("长筒袜", bundled.translation("female", "stockings"))
        assertNull(bundled.translation("parody", "stockings"))
    }
}
