package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.model.RemoteCachePolicy
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import com.ice.hitomimanager.domain.reader.HttpRangeSeekableByteChannel
import com.ice.hitomimanager.domain.reader.RemoteArchiveCache
import com.ice.hitomimanager.domain.reader.archiveKey
import com.ice.hitomimanager.domain.reader.openSeekableZip
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val cache by lazy { RemoteArchiveCache(folder.newFolder("archives")) }
    private val source = LibrarySource(
        id = "A", name = "Library", type = LibrarySourceType.WebDav,
        rootUriString = "remote", webDavBaseUrl = "https://example.test"
    )

    @Test
    fun clearAndEvictionRespectEveryReaderOfTheSameArchive() {
        val key = "current"
        cache.acquire(key)
        cache.acquire(key)
        cache.download(key, 5) { it.writeText("12345") }
        cache.download("other", 5) { it.writeText("67890") }
        assertEquals(10L, cache.usageBytes())
        cache.clear()
        assertEquals(5L, cache.usageBytes())
        cache.release(key, RemoteCachePolicy.Session, 1)
        assertEquals("12345", cache.cachedArchive(key, 5)?.readText())
        cache.release(key, RemoteCachePolicy.Lru, 1)
        assertEquals(0L, cache.usageBytes())
    }

    @Test
    fun incompleteDownloadKeepsLastGoodArchiveAndAccounting() {
        cache.download("A", 3) { it.writeText("abc") }
        assertEquals(3L, cache.usageBytes())
        assertThrows(IllegalStateException::class.java) {
            cache.download("A", 5) { it.writeText("12") }
        }
        assertEquals(3L, cache.usageBytes())
        assertEquals("abc", cache.cachedArchive("A", 3)?.readText())
        assertFalse(folder.root.walk().any { it.name.endsWith(".part") })
        cache.download("A", 2) { it.writeText("xy") }
        assertEquals(2L, cache.usageBytes())
    }

    @Test
    fun changedBlocksAndRevisionsDoNotShareData() {
        val key = archiveKey("A", "/a", "1", 20, 30)
        assertNotEquals(key, archiveKey("A", "/a", "2", 20, 30))
        assertNotEquals(key, archiveKey("A", "/a", "1", 20, 31))
        assertNotEquals(key, archiveKey("A", "/a", "1", 21, 30))
        assertNotEquals(key, archiveKey("B", "/a", "1", 20, 30))
        cache.writeBlock(key, 0, byteArrayOf(8, 9))
        cache.writeBlock(key, 0, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(8, 9), cache.readBlock(key, 0, 2))
        assertArrayEquals(byteArrayOf(1, 2, 3), cache.readBlock(key, 0, 3))
        assertNull(cache.readBlock(key, 0, 4))
        assertNull(cache.readBlock(key, 1, 2))
    }

    @Test
    fun randomReadCrossesBoundariesAndReusesDownloadedBlocks() {
        val bytes = ByteArray(41) { it.toByte() }
        withServer(bytes) { server ->
            val channel = channel(server, bytes, 16)
            channel.use {
                it.position(14L)
                val buffer = ByteBuffer.allocate(30)
                assertEquals(27, it.read(buffer))
                assertArrayEquals(bytes.copyOfRange(14, 41), buffer.array().copyOf(27))
                assertEquals(-1, it.read(buffer))
                assertEquals(0, it.read(ByteBuffer.allocate(0)))
                it.position(3L)
                assertEquals(3, it.read(buffer))
            }
            assertThrows(ClosedChannelException::class.java) { channel.position(2L) }
            channel(server, bytes, 16).use {
                val buffer = ByteBuffer.allocate(41)
                assertEquals(41, it.read(buffer))
                assertArrayEquals(bytes, buffer.array())
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun zipCentralDirectoryAndMixedEntriesReuseCachedRanges() {
        val stored = ByteArray(384) { it.toByte() }
        val deflated = "page two".toByteArray()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("书/10.jpg").apply {
                size = stored.size.toLong()
                method = ZipEntry.STORED
                crc = CRC32().apply { update(stored) }.value
            })
            zip.write(stored)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("书/2.png"))
            zip.write(deflated)
            zip.closeEntry()
        }
        val bytes = output.toByteArray()
        withServer(bytes) { server ->
            fun verifyZip() {
                openSeekableZip(channel(server, bytes, 128)).use { zip ->
                    assertEquals(2, zip.entries.toList().size)
                    zip.getInputStream(zip.getEntry("书/2.png")).use { assertArrayEquals(deflated, it.readBytes()) }
                    zip.getInputStream(zip.getEntry("书/10.jpg")).use { assertArrayEquals(stored, it.readBytes()) }
                }
            }
            verifyZip()
            val requests = server.requestCount
            assertTrue(requests > 1)
            verifyZip()
            assertEquals(requests, server.requestCount)
        }
    }

    private fun channel(server: MockWebServer, bytes: ByteArray, blockSize: Int) =
        HttpRangeSeekableByteChannel(
            RemoteLibraryClient(), source.copy(webDavBaseUrl = server.url("/").toString()),
            null, server.url("/test.cbz").toString(),
            bytes.size.toLong(), blockSize, cache, "A"
        )

    private fun withServer(bytes: ByteArray, test: (MockWebServer) -> Unit) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val range = request.getHeader("Range") ?: return MockResponse().setResponseCode(400)
                    val (start, end) = range.removePrefix("bytes=").split("-").map(String::toInt)
                    return MockResponse().setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-$end/${bytes.size}")
                        .setBody(Buffer().write(bytes, start, end - start + 1))
                }
            }
            server.start()
            test(server)
        }
    }
}
