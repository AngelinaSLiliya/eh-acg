package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserTests {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("fixtures/$name")) {
            "missing fixture $name"
        }.readText()

    @Test
    fun parsesCompactSearchResultsIncludingLazyThumbnails() {
        val page = SearchParser.parse(fixture("search_compact_nonh.html"))
        assertEquals(3, page.items.size)
        val first = page.items[0]
        assertEquals(4038697L, first.gid)
        assertEquals("248e8cb40d", first.token)
        assertTrue(first.title.startsWith("(C74) [N de Motte (KOIZUMI)]"))
        assertEquals(GalleryCategory.NON_H, first.category)
        assertEquals("Benjiboyo", first.uploader)
        assertEquals(19, first.pages)
        assertEquals(4.5, first.rating, 0.001)
        assertTrue(first.thumbUrl.startsWith("https://ehgt.org/"))
        // 1.1: hidden compact-row tags are exposed on GalleryItem.tags, in order.
        assertEquals(
            listOf(
                "language:english",
                "language:translated",
                "parody:baka to test to shoukanjuu",
                "character:akihisa yoshii",
                "character:hideyoshi kinoshita",
                "character:mizuki himeji",
                "group:ndemotte",
                "artist:200x zoom",
                "artist:koizumi",
                "male:crossdressing",
                "male:tomgirl",
            ),
            first.tags.map { it.fullName },
        )
        val firstParody = first.tags.single { it.namespace == "parody" }
        assertEquals("baka to test to shoukanjuu", firstParody.name)
        assertEquals("koizumi", first.tags.single { it.namespace == "artist" && it.name == "koizumi" }.name)

        val second = page.items[1]
        assertEquals(3956756L, second.gid)
        assertEquals(221, second.pages)
        assertEquals(4.0, second.rating, 0.001)
        assertEquals("https://ehgt.org/w/02/413/66224-74wt52p6.webp", second.thumbUrl)
        assertTrue(
            second.tags.any { it.namespace == "parody" && it.name == "macademi wasshoi" },
        )
        assertTrue(second.tags.any { it.namespace == "artist" && it.name == "blade" })
        assertTrue(second.tags.any { it.namespace == "other" && it.name == "anthology" })
        assertEquals(
            listOf("language:japanese", "parody:baka to test to shoukanjuu"),
            second.tags.take(2).map { it.fullName },
        )
        assertEquals(8, second.tags.size)

        assertEquals(5.0, page.items[2].rating, 0.001)
        assertEquals(
            listOf("language:english", "other:how to"),
            page.items[2].tags.map { it.fullName },
        )
        assertNotNull(page.nextUrl)
        assertTrue(page.nextUrl!!.contains("next=2336861"))
        assertTrue(page.nextUrl!!.contains("inline_set=dm_l"))
    }

    @Test
    fun parsesClassicThumbnailLayoutAsFallback() {
        val page = SearchParser.parse(fixture("search_thumbnail_nonh.html"))
        assertTrue(page.items.isNotEmpty())
        val first = page.items.first()
        assertEquals(4038697L, first.gid)
        assertEquals(GalleryCategory.NON_H, first.category)
        assertEquals(19, first.pages)
        assertEquals(4.5, first.rating, 0.001)
        assertTrue(first.thumbUrl.startsWith("https://ehgt.org/"))
        assertTrue(first.title.startsWith("(C74) [N de Motte"))
        // The classic thumbnail grid has no hidden tag list: tags stay empty.
        assertTrue(first.tags.isEmpty())
    }

    @Test
    fun parsesCompactTagVariantsTextFallbackAndDeduplicates() {
        val html = """
            <html><body><table class="itg gltc"><tr>
              <td class="gl3c glname"><a href="https://e-hentai.org/g/9001/abc123/">
                <div class="glink">Tag fallback test</div>
                <div class="gt" title="parody:blue archive">blue archive</div>
                <div class="gt gtl" title="parody:blue archive">blue archive</div>
                <div class="gt" title="Parody: Blue   Archive">blue archive</div>
                <div class="gtw">female:big breasts</div>
                <div class="gtu" title="artist:koizumi">koizumi</div>
                <div class="gtd" title="other:ai generated">AI generated</div>
                <div class="gt" title="">m:crossdressing</div>
                <div class="gt" title="  language:  Chinese  ">chinese</div>
                <div class="gtl" title="artist:koizumi">koizumi</div>
              </a></td>
              <td class="gl4c glhide"><div>10 pages</div></td>
            </tr></table></body></html>
        """.trimIndent()
        val items = GalleryListParser.parse(Jsoup.parse(html))
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals(9001L, item.gid)
        assertEquals("abc123", item.token)
        // Title attributes win; missing titles fall back to text; abbreviations
        // in text are expanded; duplicates (by ns:name, case/space-insensitive)
        // are removed while the first-seen order is kept.
        assertEquals(
            listOf(
                "parody:blue archive",
                "female:big breasts",
                "artist:koizumi",
                "other:ai generated",
                "male:crossdressing",
                "language:chinese",
            ),
            item.tags.map { it.fullName },
        )
        assertTrue(
            item.tags.any { it.namespace == "other" && it.name == "ai generated" },
        )
        assertTrue(item.tags.none { it.namespace == "m" })
        assertTrue(item.tags.none { it.namespace == "parody" && it.name.isBlank() })
    }

    @Test
    fun recommendationFavoritesParsingKeepsTheNextCursorWithoutForcingCompactLayout() {
        val folders = buildString {
            for (i in 0 until 10) {
                append("""<div class="fp"><div>${i + 1}</div><div></div><div>Folder $i</div></div>""")
            }
        }
        val html = """
            <html><body>
              <div class="ido">$folders</div>
              <table class="itg gltc"><tr>
                <td class="gl1c glcat"><div class="cn ct2">Doujinshi</div></td>
                <td class="gl2c"><div class="glthumb"><div><img src="https://ehgt.org/x.webp"/></div></div></td>
                <td class="gl3c glname"><a href="https://e-hentai.org/g/123/abc123/"><div class="glink">Fav title</div>
                  <div class="gt" title="parody:blue archive">blue archive</div>
                  <div class="gt" title="language:chinese">chinese</div>
                </a></td>
                <td class="gl4c glhide">
                  <div><a href="https://e-hentai.org/uploader/someone">someone</a></div>
                  <div>10 pages</div>
                </td>
              </tr></table>
              <a id="unext" href="https://e-hentai.org/favorites.php?favcat=all&amp;next=50">Next</a>
            </body></html>
        """.trimIndent()
        val recommendationPage = FavoritesParser.parseForRecommendation(html)
        assertEquals(1, recommendationPage.items.size)
        assertEquals(
            listOf("parody:blue archive", "language:chinese"),
            recommendationPage.items[0].tags.map { it.fullName },
        )
        assertNotNull(recommendationPage.nextUrl)
        assertEquals(
            "https://e-hentai.org/favorites.php?favcat=all&next=50",
            recommendationPage.nextUrl,
        )
        // Sampling must not force inline_set=dm_l onto the cursor; the sort is
        // held in the temporary fs cookie and the layout in sl=dm_0.
        val recNext = EhUrls.recommendationFavoritesNext(recommendationPage.nextUrl!!)
        assertNotNull(recNext)
        val recNextUrl = recNext!!
        assertNull(recNextUrl.queryParameter("inline_set"))
        assertEquals("50", recNextUrl.queryParameter("next"))
        assertEquals("all", recNextUrl.queryParameter("favcat"))

        // The existing favorites parse path is unchanged: next URLs still get dm_l
        // when resolved through EhUrls.listPageUrl.
        val regular = FavoritesParser.parse(html)
        assertEquals("dm_l", EhUrls.listPageUrl(regular.nextUrl!!)!!.queryParameter("inline_set"))

        // A next cursor on a foreign host is dropped by the sampling parser.
        val foreign = html.replace(
            "https://e-hentai.org/favorites.php?favcat=all&amp;next=50",
            "https://evil.example/favorites.php?next=1",
        )
        assertNull(FavoritesParser.parseForRecommendation(foreign).nextUrl)
    }

    @Test
    fun parsesGalleryDetailMetadataTagsAndPreviewTokens() {
        val detail = GalleryDetailParser.parse(fixture("gallery_detail_nonh.html"), 4038697L, "248e8cb40d")
        assertEquals(4038697L, detail.gid)
        assertEquals("248e8cb40d", detail.token)
        assertTrue(detail.title.startsWith("(C74)"))
        assertTrue(detail.titleJpn.isNotBlank())
        assertEquals(GalleryCategory.NON_H, detail.category)
        assertEquals("Benjiboyo", detail.uploader)
        assertEquals("2026-07-08 12:06", detail.posted)
        assertEquals("English", detail.language)
        assertEquals("72.40 MiB", detail.fileSize)
        assertEquals(19, detail.pages)
        assertEquals(4.63, detail.rating, 0.0001)
        assertEquals(22, detail.ratingCount)
        assertEquals(38, detail.favoriteCount)
        assertTrue(detail.thumbUrl.startsWith("https://ehgt.org/w/"))

        val artistTags = detail.tags.filter { it.namespace == "artist" }.map { it.name }
        assertEquals(listOf("200x zoom", "koizumi"), artistTags)
        assertTrue(detail.tags.any { it.namespace == "language" && it.name == "english" })
        assertTrue(detail.tags.any { it.namespace == "character" && it.name == "hideyoshi kinoshita" })

        assertEquals(3, detail.previewPages.size)
        assertEquals(0, detail.previewPages[0].index)
        assertEquals("344db3ea87", detail.previewPages[0].token)
        assertTrue(detail.previewPages[0].thumbUrl.startsWith("https://sunvxqrqcj.hath.network/"))
        assertTrue(detail.previewPages[0].thumbUrl.endsWith(".webp"))
        // 1.2.2: sprite slice geometry (width/height/background-position).
        assertEquals(200, detail.previewPages[0].thumbWidth)
        assertEquals(284, detail.previewPages[0].thumbHeight)
        assertEquals(0, detail.previewPages[0].thumbOffsetX)
        assertEquals(200, detail.previewPages[1].thumbOffsetX)
        assertEquals(400, detail.previewPages[2].thumbOffsetX)
        assertEquals(2, detail.previewPages[2].index)
        assertNotNull(detail.favorite)
        assertFalse(detail.favorite!!.favorited)
    }

    @Test
    fun parsesReaderPageImageUrlAndDimensions() {
        val page = GalleryPageParser.parse(fixture("reader_nonh_page1.html"), 4038697L, 0)
        assertEquals(0, page.index)
        assertTrue(page.imageUrl.startsWith("https://"))
        assertTrue(page.imageUrl.contains(".hath.network"))
        assertEquals(1280, page.width)
        assertEquals(1816, page.height)
    }

    @Test
    fun parsesReaderDimensionsWhenHeightComesFirst() {
        val html = """
            <html><body><div id="i3"><img id="img"
              src="https://example.hath.network/h/abc/00.webp"
              style="height:1816px;width:1280px" /></div></body></html>
        """.trimIndent()
        val page = GalleryPageParser.parse(html, 1L, 0)
        assertEquals(1280, page.width)
        assertEquals(1816, page.height)
    }

    @Test
    fun loginWallFixtureIsRecognized() {
        assertThrows(EhException.NotLoggedIn::class.java) {
            ParserUtils.detectError(fixture("login_required_bounce.html"))
        }
    }

    @Test
    fun openingPagesTooFastIsReportedAsRateLimited() {
        val html = """
            <html><body><div class="d"><p>You are opening pages too fast to actually view the content.</p></div></body></html>
        """.trimIndent()
        assertThrows(EhException.RateLimited::class.java) { SearchParser.parse(html) }
    }

    @Test
    fun temporarilyBannedNoticeIsReportedAsRateLimited() {
        val html = """
            <html><body><div class="d"><p>Your IP address has been temporarily banned for excessive pageloads which indicates that you are using automated mirroring/harvesting software.</p></div></body></html>
        """.trimIndent()
        assertThrows(EhException.RateLimited::class.java) {
            GalleryDetailParser.parse(html, 1L, "abc")
        }
        assertTrue(EhException.RateLimited().toUserMessage().contains("限流"))
    }

    @Test
    fun genericSiteErrorPageStillKeepsItsMessage() {
        val html = """<html><body><div class="d"><p>This gallery has been removed.</p></div></body></html>"""
        val error = assertThrows(EhException.Site::class.java) { ParserUtils.detectError(html) }
        assertEquals("This gallery has been removed.", error.message)
    }

    @Test
    fun searchWithoutResultsKeepsWarningAsNotice() {
        val html = """
            <html><body>
              <div class="searchtext"><p>No hits found</p></div>
              <div class="searchwarn">Some of your search terms were blocked.</div>
            </body></html>
        """.trimIndent()
        val page = SearchParser.parse(html)
        assertTrue(page.items.isEmpty())
        assertEquals(0, page.totalCount)
        assertEquals("Some of your search terms were blocked.", page.notice)
        assertNull(page.nextUrl)
    }

    @Test
    fun parsesFavoriteFoldersNotesAndNextPage() {
        val folders = buildString {
            for (i in 0 until 10) {
                append("""<div class="fp"><div>${i + 1}</div><div></div><div>Folder $i</div></div>""")
            }
            append("""<div class="fp fps"><div>55</div><div></div><div>All</div></div>""")
        }
        val html = """
            <html><body>
              <div class="ido">$folders</div>
              <table class="itg gltc"><tr>
                <td class="gl1c glcat"><div class="cn ct2">Doujinshi</div></td>
                <td class="gl2c"><div class="glthumb"><div><img src="https://ehgt.org/x.webp"/></div></div></td>
                <td class="gl3c glname"><a href="https://e-hentai.org/g/123/abc123/"><div class="glink">Fav title</div></a></td>
                <td class="gl4c glhide">
                  <div><a href="https://e-hentai.org/uploader/someone">someone</a></div>
                  <div>10 pages</div>
                  <div class="glfnote">remember this one</div>
                </td>
              </tr></table>
              <a id="unext" href="https://e-hentai.org/favorites.php?favcat=all&amp;next=50">Next</a>
            </body></html>
        """.trimIndent()
        val page = FavoritesParser.parse(html)
        assertEquals(10, page.categories.size)
        assertEquals("Folder 0", page.categories[0].name)
        assertEquals(1, page.categories[0].count)
        assertEquals("Folder 9", page.categories[9].name)
        assertEquals(1, page.items.size)
        assertEquals(GalleryCategory.DOUJINSHI, page.items[0].category)
        assertEquals("remember this one", page.items[0].favoriteNote)
        assertNotNull(page.nextUrl)
        assertEquals("dm_l", EhUrls.listPageUrl(page.nextUrl!!)!!.queryParameter("inline_set"))
    }

    @Test
    fun favoriteEditorPrefillsFolderNoteAndCategories() {
        val html = """
            <html><body>
              <form action="https://e-hentai.org/gallerypopups.php?gid=1&amp;t=abc&amp;act=addfav" method="post">
                <select name="favcat">
                  <option value="-1">-- Select --</option>
                  <option value="0">Favorites 0</option>
                  <option value="3" selected="selected">My folder</option>
                </select>
                <textarea name="favnote">my private note</textarea>
                <input type="submit" name="submit" value="Apply Changes" />
              </form>
            </body></html>
        """.trimIndent()
        val editor = FavoriteEditorParser.parse(html)
        assertNotNull(editor)
        assertTrue(editor!!.state.favorited)
        assertEquals(3, editor.state.category)
        assertEquals("my private note", editor.state.note)
        assertEquals(listOf(0, 3), editor.categories.map { it.index })
        assertEquals("My folder", editor.categories[1].name)
        assertNull(FavoriteEditorParser.parse("<html><body>no form</body></html>"))
    }

    @Test
    fun loginResponseParsingHandlesSuccessAndError() {
        assertEquals(
            "Tester",
            LoginParser.parseDisplayName("<html><p>You are now logged in as: Tester</p></html>"),
        )
        val errorHtml = """<h4>The error returned was:</h4><p>Sorry, an error occurred</p>"""
        assertEquals("Sorry, an error occurred", LoginParser.parseError(errorHtml))
        assertNull(LoginParser.parseDisplayName("<html>not a login page</html>"))
    }

    @Test
    fun listRatingSpriteDecodingMatchesEhViewer() {
        assertEquals(4.5, GalleryListParser.parseRating("background-position:0px -21px;opacity:1"), 0.001)
        assertEquals(4.0, GalleryListParser.parseRating("background-position:-16px -1px;opacity:1"), 0.001)
        assertEquals(5.0, GalleryListParser.parseRating("background-position:0px -1px;opacity:1"), 0.001)
        assertEquals(0.0, GalleryListParser.parseRating("opacity:0"), 0.001)
    }
}
