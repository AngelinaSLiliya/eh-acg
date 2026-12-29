package com.ehgallery.app.data.recommendation

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MyTagsTest {
    private val myTagsHtml = """
        <html><body>
        <div id="usertags_outer">
          <div class="usertags_tag tagwatch">
            <a href="/tag/artist%3Akoizumi">artist:koizumi</a>
            <input class="tagweight" value="2">
          </div>
          <div class="usertags_tag taghide">
            <a href="/tag/female%3Abig%20breasts">female:big breasts</a>
          </div>
          <div class="usertags_tag">
            <a href="/tag/parody%3Ablue%20archive">parody:blue archive</a>
          </div>
        </div>
        </body></html>
    """.trimIndent()

    @Test
    fun parsesWatchedHiddenAndWeightedTags() {
        val result = MyTagsParser.parse(myTagsHtml, at = 123L)
        assertTrue("expected Success but was $result", result is MyTagsImportResult.Success)
        val success = result as MyTagsImportResult.Success
        val byName = success.preferences.associateBy { it.fullName }
        assertEquals(TagPreferenceState.LIKE, byName["artist:koizumi"]?.state)
        assertEquals(TagPreferenceState.HIDE, byName["female:big breasts"]?.state)
        assertEquals(TagPreferenceSource.MY_TAGS, byName["artist:koizumi"]?.source)
        assertEquals(1, success.watchedCount)
        assertEquals(1, success.hiddenCount)
        assertTrue(success.preferences.none { it.fullName == "parody:blue archive" })
    }

    @Test
    fun loginPageIsReportedAsNotLoggedIn() {
        val loginHtml = """
            <html><body>
            <form action="bounce_login.php"><input name="UserName"><input name="PassWord"></form>
            <p>This page requires you to log on</p>
            </body></html>
        """.trimIndent()
        assertTrue(MyTagsParser.parse(loginHtml) is MyTagsImportResult.NotLoggedIn)
    }

    @Test
    fun unknownHtmlIsReportedAsFailure() {
        val result = MyTagsParser.parse("<html><body><p>unexpected layout</p></body></html>")
        assertTrue(result is MyTagsImportResult.Failure)
    }

    @Test
    fun clientPerformsAReadOnlyGetAndParsesThePage() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody(myTagsHtml))
        server.start()
        try {
            val client = MyTagsClient(OkHttpClient(), server.url("/mytags"))
            val result = client.fetch()
            assertTrue(result is MyTagsImportResult.Success)
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/mytags", request.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun redirectToLoginIsNotLoggedIn() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/bounce_login.php?b=d"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>login</html>"))
        server.start()
        try {
            val client = MyTagsClient(OkHttpClient(), server.url("/mytags"))
            assertTrue(client.fetch() is MyTagsImportResult.NotLoggedIn)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun serverErrorIsAFailureWithMessage() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500))
        server.start()
        try {
            val client = MyTagsClient(OkHttpClient(), server.url("/mytags"))
            val result = client.fetch()
            assertTrue(result is MyTagsImportResult.Failure)
            assertTrue((result as MyTagsImportResult.Failure).message.contains("500"))
        } finally {
            server.shutdown()
        }
    }
}
