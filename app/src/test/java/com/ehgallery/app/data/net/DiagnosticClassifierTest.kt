package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.DiagnosticIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class DiagnosticClassifierTest {
    @Test
    fun classifiesSiteFailuresIntoActionableKinds() {
        assertEquals(DiagnosticIssue.DNS, DiagnosticClassifier.siteIssue(EhException.Network(UnknownHostException("x"))))
        assertEquals(DiagnosticIssue.TIMEOUT, DiagnosticClassifier.siteIssue(EhException.Network(SocketTimeoutException("x"))))
        assertEquals(DiagnosticIssue.CONNECT, DiagnosticClassifier.siteIssue(EhException.Network(ConnectException("x"))))
        assertEquals(DiagnosticIssue.TLS, DiagnosticClassifier.siteIssue(EhException.Network(SSLException("x"))))
        assertEquals(DiagnosticIssue.NETWORK, DiagnosticClassifier.siteIssue(EhException.Network(IOException("reset"))))
        assertEquals(DiagnosticIssue.CLOUDFLARE, DiagnosticClassifier.siteIssue(EhException.Cloudflare))
        assertEquals(DiagnosticIssue.LOGIN_REQUIRED, DiagnosticClassifier.siteIssue(EhException.NotLoggedIn))
        assertEquals(DiagnosticIssue.RATE_LIMITED_PAGE, DiagnosticClassifier.siteIssue(EhException.RateLimited()))
        assertEquals(DiagnosticIssue.SITE_MESSAGE, DiagnosticClassifier.siteIssue(EhException.Site("Gallery Not Available")))
        assertEquals(DiagnosticIssue.PARSE_ERROR, DiagnosticClassifier.siteIssue(EhException.Parse("无法解析搜索结果页面")))
        assertEquals(DiagnosticIssue.HTTP_403, DiagnosticClassifier.siteIssue(EhException.Http(403)))
        assertEquals(DiagnosticIssue.HTTP_429, DiagnosticClassifier.siteIssue(EhException.Http(429)))
        assertEquals(DiagnosticIssue.HTTP_5XX, DiagnosticClassifier.siteIssue(EhException.Http(503)))
        assertEquals(DiagnosticIssue.HTTP_OTHER, DiagnosticClassifier.siteIssue(EhException.Http(404)))
        assertEquals(DiagnosticIssue.UNKNOWN, DiagnosticClassifier.siteIssue(IllegalStateException("boom")))
    }

    @Test
    fun classifiesCoverResponsesAndNetworkErrors() {
        assertNull(DiagnosticClassifier.coverResponseIssue(200, "image/webp"))
        assertEquals(DiagnosticIssue.NOT_IMAGE, DiagnosticClassifier.coverResponseIssue(200, "text/html; charset=UTF-8"))
        assertEquals(DiagnosticIssue.NOT_IMAGE, DiagnosticClassifier.coverResponseIssue(200, null))
        assertEquals(DiagnosticIssue.HTTP_403, DiagnosticClassifier.coverResponseIssue(403, "text/html"))
        assertEquals(DiagnosticIssue.HTTP_429, DiagnosticClassifier.coverResponseIssue(429, null))
        assertEquals(DiagnosticIssue.HTTP_5XX, DiagnosticClassifier.coverResponseIssue(502, null))
        assertEquals(DiagnosticIssue.HTTP_OTHER, DiagnosticClassifier.coverResponseIssue(404, null))
        assertEquals(DiagnosticIssue.TIMEOUT, DiagnosticClassifier.coverIssue(SocketTimeoutException("x")))
        assertEquals(DiagnosticIssue.DNS, DiagnosticClassifier.coverIssue(UnknownHostException("x")))
    }

    @Test
    fun onlyTransientFailuresAreEligibleForOneRetry() {
        listOf(
            DiagnosticIssue.DNS,
            DiagnosticIssue.TIMEOUT,
            DiagnosticIssue.CONNECT,
            DiagnosticIssue.TLS,
            DiagnosticIssue.NETWORK,
            DiagnosticIssue.HTTP_5XX,
        ).forEach { assertTrue(it.name, DiagnosticClassifier.isTransient(it)) }
        listOf(
            DiagnosticIssue.CLOUDFLARE,
            DiagnosticIssue.LOGIN_REQUIRED,
            DiagnosticIssue.HTTP_403,
            DiagnosticIssue.HTTP_429,
            DiagnosticIssue.RATE_LIMITED_PAGE,
            DiagnosticIssue.PARSE_ERROR,
            DiagnosticIssue.SITE_MESSAGE,
            DiagnosticIssue.NOT_IMAGE,
            DiagnosticIssue.HTTP_OTHER,
            DiagnosticIssue.UNKNOWN,
            null,
        ).forEach { assertFalse(it?.name ?: "null", DiagnosticClassifier.isTransient(it)) }
    }
}
