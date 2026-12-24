package com.ice.hitomimanager.domain.reader

import kotlinx.coroutines.CancellationException
import java.nio.channels.SeekableByteChannel
import android.content.Context
import com.ice.hitomimanager.data.model.BookItem
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.RemoteArchiveReadMode
import com.ice.hitomimanager.data.model.RemoteArchiveSettings
import com.ice.hitomimanager.data.model.RemoteReaderProgress
import com.ice.hitomimanager.data.remote.RangeNotSupportedException
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import com.ice.hitomimanager.domain.util.NaturalOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.Closeable
import java.io.File
import java.util.Enumeration

interface ComicArchiveSession : Closeable {
    suspend fun listPages(): List<String>
    suspend fun extractPage(entryName: String, pageIndex: Int): ComicArchiveReader.ExtractedPage?
    suspend fun extractPersistentCover(): File?
}

class ComicArchiveSessionFactory(
    private val context: Context,
    private val client: RemoteLibraryClient,
    private val cache: RemoteArchiveCache
) {
    // Callers own the IO context and keep the session inside use {}.
    fun openRemote(
        book: BookItem,
        source: LibrarySource,
        password: String?,
        settings: RemoteArchiveSettings,
        allowFullDownload: Boolean,
        onProgress: (RemoteReaderProgress) -> Unit = {}
    ): ComicArchiveSession {
        require(book.fileSize > 0L) { "远程压缩包缺少文件大小，需重新扫描来源" }
        val key = archiveKey(
            sourceId = source.id,
            url = book.uriString,
            etag = book.remoteEtag,
            size = book.fileSize,
            lastModified = book.lastModified
        )
        cache.acquire(key)
        val release = { cache.release(key, settings.cachePolicy, settings.cacheLimitBytes) }
        try {
            val zip = openRemoteZip(book, source, password, key, settings, allowFullDownload, onProgress)
            return ZipComicArchiveSession(context, zip, key, release)
        } catch (failure: Throwable) {
            release()
            throw failure
        }
    }

    private fun openRemoteZip(
        book: BookItem,
        source: LibrarySource,
        password: String?,
        key: String,
        settings: RemoteArchiveSettings,
        allowFullDownload: Boolean,
        onProgress: (RemoteReaderProgress) -> Unit
    ): ZipFile {
        val complete = cache.cachedArchive(key, book.fileSize)
        val cachedZip = complete?.let { file -> runCatching { openZipFile(file) }.getOrNull() }
        return when {
            cachedZip != null -> {
                onProgress(RemoteReaderProgress("使用完整缓存", book.fileSize, book.fileSize))
                cachedZip
            }
            settings.readMode == RemoteArchiveReadMode.DownloadOnly -> {
                require(allowFullDownload) { "当前操作不允许完整下载远程压缩包" }
                openZipFile(download(source, password, book, key, onProgress))
            }
            else -> {
                try {
                    onProgress(RemoteReaderProgress("读取远程压缩包目录", 0L, book.fileSize))
                    val channel = HttpRangeSeekableByteChannel(
                        client = client,
                        source = source,
                        password = password,
                        url = book.uriString,
                        contentLength = book.fileSize,
                        blockSize = settings.rangeBlockSizeBytes,
                        cache = cache,
                        cacheKey = key
                    )
                    openSeekableZip(channel)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    val canFallback = settings.readMode == RemoteArchiveReadMode.RangeWithDownloadFallback &&
                        allowFullDownload
                    if (!canFallback) {
                        if (error is RangeNotSupportedException) throw error
                        throw IllegalStateException("远程 ZIP Range 读取失败：${error.message.orEmpty()}", error)
                    }
                    onProgress(RemoteReaderProgress("Range 不可用，准备完整下载", 0L, book.fileSize))
                    openZipFile(download(source, password, book, key, onProgress))
                }
            }
        }
    }

    private fun download(
        source: LibrarySource,
        password: String?,
        book: BookItem,
        key: String,
        onProgress: (RemoteReaderProgress) -> Unit
    ): File {
        return cache.download(key, book.fileSize) { partial ->
            client.download(
                source = source,
                password = password,
                url = book.uriString,
                target = partial,
                expectedSize = book.fileSize
            ) { done, total ->
                onProgress(RemoteReaderProgress("下载完整压缩包", done, total))
            }
        }
    }

    private fun openZipFile(file: File): ZipFile = ZipFile.builder().setFile(file).get()
}

// The central directory is sufficient for indexing. Read each local header only on demand.
internal fun openSeekableZip(channel: SeekableByteChannel): ZipFile = try {
    ZipFile.builder().setSeekableByteChannel(channel).setIgnoreLocalFileHeader(true).get()
} catch (error: Throwable) {
    channel.close()
    throw error
}

internal class ZipComicArchiveSession(
    private val context: Context,
    private val zip: ZipFile,
    private val archiveKey: String,
    private val onClose: () -> Unit = {}
) : ComicArchiveSession {
    private val mutex = Mutex()
    private var pageNames: List<String>? = null

    override suspend fun listPages(): List<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            pageNames ?: zip.entries.toList()
                .filter { !it.isDirectory && ComicArchiveReader.isImageEntryName(it.name) }
                .map(ZipArchiveEntry::getName)
                .sortedWith(NaturalOrder::compare)
                .also { pageNames = it }
        }
    }

    override suspend fun extractPage(
        entryName: String,
        pageIndex: Int
    ): ComicArchiveReader.ExtractedPage? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entry = zip.getEntry(entryName) ?: return@withLock null
            val output = extract(entry, pageIndex)
            ComicArchiveReader.describe(output, entryName, entry.time)
        }
    }

    override suspend fun extractPersistentCover(): File? {
        val pages = listPages()
        val first = pages.firstOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val entry = zip.getEntry(first) ?: return@withLock null
                extract(entry, null)
            }
        }
    }

    private suspend fun extract(entry: ZipArchiveEntry, pageIndex: Int?): File {
        val output = ComicArchiveReader.outputFile(context, archiveKey, entry.name, pageIndex)
        if (!output.isFile || output.length() <= 0L || (entry.size >= 0L && output.length() != entry.size)) {
            check(!entry.generalPurposeBit.usesEncryption()) { "不支持加密压缩包" }
            check(zip.canReadEntryData(entry)) { "不支持此压缩方式" }
            zip.getInputStream(entry).use { input ->
                ComicArchiveReader.writeEntry(input, output, entry.size)
            }
        }
        return output
    }

    override fun close() {
        try {
            zip.close()
        } finally {
            onClose()
        }
    }

    private fun <T> Enumeration<T>.toList(): List<T> = buildList {
        while (hasMoreElements()) add(nextElement())
    }
}
