package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ScanCancellationTest {
    @Test
    fun cancellingStalledScanClosesItsSocketWithoutInvalidatingOtherReads() = runBlocking {
        MockWebServer().use { server ->
            val source = LibrarySource(
                "id", "test", LibrarySourceType.WebDav, "webdav:test",
                webDavBaseUrl = server.url("/").toString(), readTimeoutSeconds = 12
            )
            val client = RemoteLibraryClient()
            val url = server.url("/sample").toString()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch(Dispatchers.IO) {
                client.withScan(source) {
                    it.readRange(source, null, url, 0, 2)
                }
            }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            withTimeout(3000) { job.cancelAndJoin() }
            server.enqueue(MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 1-3/5").setBody("abc"))
            val data = client.readRange(source, null, url, 1, 3)
            assertArrayEquals("abc".toByteArray(), data)
        }
    }
}
