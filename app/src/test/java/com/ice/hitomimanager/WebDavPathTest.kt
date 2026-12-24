package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.remote.WebDavClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavPathTest {
    private val client = WebDavClient()
    private val source = LibrarySource(
        id = "A", name = "Library", type = LibrarySourceType.WebDav, rootUriString = "remote",
        webDavBaseUrl = "https://example.test:6008/dav", webDavRootPath = "/我的 目录",
        webDavUsername = "test"
    )

    private fun entries(vararg paths: String) = client.parseMultistatus(
        ("""<d:multistatus xmlns:d="DAV:">""" + paths.joinToString("") { path ->
            "<d:response><d:href>$path</d:href></d:response>"
        } + "</d:multistatus>").toByteArray(),
        "https://example.test:6008/dav/dir"
    )

    @Test
    fun pathIsResolvedRelativeToDirectoryAndDecodedJustOnce() {
        val entries = entries(
            "/dav/dir/", "100%2520%2B%20资料", "/dav/dir/a+b",
            "https://example.test:6008/dav/dir/04%20%23", "/dav/dir/a+b"
        )
        assertEquals(listOf("100%20+ 资料", "a+b", "04 #"), entries.map { it.name })
        assertEquals("https://example.test:6008/dav/dir/a+b", entries[1].url)
        assertTrue(entries[0].url.endsWith("/100%2520%2B%20%E8%B5%84%E6%96%99"))
    }

    @Test
    fun addressAndScanRootPreservePortAndUnicode() {
        assertEquals(source.webDavBaseUrl, client.normalizeBaseUrl("example.test:6008/dav/"))
        assertEquals("https://example.test:6008/dav/%E6%88%91%E7%9A%84%20%E7%9B%AE%E5%BD%95/a%20b",
            client.buildUrl(source, "a b"))
        assertThrows(IllegalArgumentException::class.java) { client.normalizeBaseUrl("https://test:pw@example.test") }
        assertThrows(IllegalArgumentException::class.java) { client.normalizeBaseUrl("http://example.test") }
    }

    @Test
    fun differentServersOrPathsCannotReceiveTheSavedCredential() {
        val correct = client.authHeaders(source, "password", "https://example.test:6008/dav/dir")
        assertTrue(correct.containsKey("Authorization"))
        for (url in listOf("https://other.test:6008/dav", "https://example.test:6009/", "http://example.test:6008/")) {
            assertThrows(IllegalArgumentException::class.java) { client.authHeaders(source, "password", url) }
            assertThrows(IllegalArgumentException::class.java) { entries(url) }
        }
        assertThrows(IllegalArgumentException::class.java) { entries("../unrelated") }
    }

    @Test
    fun loginHtmlIsNotAnEmptyDirectory() {
        assertThrows(IllegalArgumentException::class.java) {
            client.parseMultistatus("<html><body>Login</body></html>".toByteArray(), "https://example.test/")
        }
    }
}
