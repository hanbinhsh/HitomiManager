package com.ice.hitomimanager.domain.scanner

import com.ice.hitomimanager.data.model.BookItem
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.RemoteArchiveSettings
import com.ice.hitomimanager.data.model.RemoteIndexMode
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import com.ice.hitomimanager.domain.reader.ComicArchiveSessionFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

class WebDavArchiveScanner(
    private val client: RemoteLibraryClient,
    private val sessionFactory: ComicArchiveSessionFactory
) {
    suspend fun scan(
        source: LibrarySource,
        password: String?,
        known: Map<String, KnownBook>,
        archiveSettings: RemoteArchiveSettings,
        onProgress: (ScanProgress) -> Unit = {},
        onDiscovered: (Collection<String>) -> Unit,
        onDirectoryFailure: (String) -> Unit,
        onBook: suspend (ScannedBook) -> Unit
    ): List<ScannedFolder> = withContext(Dispatchers.IO) {
        val tree = readRemoteTree(
            client.buildUrl(source, ""), source.name, ::isComicArchive, onProgress
        ) { url -> client.listUrl(source, password, url) }
        tree.firstFailure?.let {
            // An inaccessible subtree is not evidence that any of its files moved.
            onDirectoryFailure(it)
            onDiscovered(known.keys)
        }
        onDiscovered(tree.files.map { it.entry.url })
        val total = tree.files.size
        tree.files.forEachIndexed { index, (entry, childPath, parent) ->
            coroutineContext.ensureActive()
            val done = index + 1
            onProgress(ScanProgress(done, total, childPath))
            val actualSize = if (entry.size > 0L) {
                entry.size
            } else {
                try {
                    client.contentLength(source, password, entry.url)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    coroutineContext.ensureActive()
                    0L
                }
            }
            val old = known[entry.url]
            val unchanged = old != null &&
                old.fileSize == actualSize &&
                old.lastModified == entry.lastModified &&
                (entry.etag.isNullOrBlank() || old.remoteEtag == entry.etag)
            var coverPath = old?.coverFilePath
            var localPageCount = old?.localPageCount
            val coverUsable = coverPath?.let { File(it).isFile && File(it).length() > 0L } == true
            if (
                source.remoteIndexMode == RemoteIndexMode.Full &&
                (!unchanged || !coverUsable || localPageCount == null)
            ) {
                val remoteBook = BookItem(
                    displayName = entry.name,
                    uriString = entry.url,
                    sourceId = source.id,
                    fileSize = actualSize,
                    lastModified = entry.lastModified,
                    remoteEtag = entry.etag
                )
                val scanContext = coroutineContext
                try {
                    sessionFactory.openRemote(
                        book = remoteBook,
                        source = source,
                        password = password,
                        settings = archiveSettings,
                        allowFullDownload = true
                    ) { progress ->
                        scanContext.ensureActive()
                        onProgress(ScanProgress(done, total, "$childPath · ${progress.stage}"))
                    }.use { session ->
                        val pages = session.listPages()
                        localPageCount = pages.size
                        coverPath = session.extractPersistentCover()?.absolutePath ?: coverPath
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    onProgress(
                        ScanProgress(
                            done,
                            total,
                            "$childPath · 索引失败：${error.message.orEmpty().lineSequence().firstOrNull().orEmpty()}"
                        )
                    )
                }
            }
            onBook(
                ScannedBook(
                    displayName = entry.name,
                    uriString = entry.url,
                    fileSize = actualSize,
                    lastModified = entry.lastModified,
                    coverFilePath = coverPath,
                    localPageCount = localPageCount,
                    remoteEtag = entry.etag,
                    relativePath = childPath,
                    parentPath = parent
                )
            )
        }
        tree.folders
    }
}
