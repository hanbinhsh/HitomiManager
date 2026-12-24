package com.ice.hitomimanager.domain.scanner

import android.content.Context
import android.net.Uri
import com.ice.hitomimanager.domain.reader.ComicArchiveReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

class DocumentTreeScanner(private val context: Context) {
    suspend fun scan(
        treeUri: Uri,
        known: Map<String, KnownBook>,
        onProgress: (ScanProgress) -> Unit = {},
        onDiscovered: (Set<String>) -> Unit = {},
        onBook: suspend (ScannedBook) -> Unit
    ): List<ScannedFolder> = withContext(Dispatchers.IO) {
        val tree = readSafTree(context, treeUri, ::isComicArchive) { path ->
            onProgress(ScanProgress(0, 0, path))
        }
        val total = tree.files.size
        onDiscovered(tree.files.mapTo(hashSetOf()) { it.uri.toString() })
        onProgress(ScanProgress(0, total, null))
        tree.files.forEachIndexed { index, file ->
            ensureActive()
            val uri = file.uri.toString()
            onProgress(ScanProgress(index, total, file.name))
            val old = known[uri]
            val unchanged = old != null && old.fileSize == file.size && old.lastModified == file.lastModified
            var cover = old?.coverFilePath?.takeIf { unchanged && File(it).length() > 0 }
            var pageCount = old?.localPageCount?.takeIf { unchanged && it > 0 }
            if (cover == null || pageCount == null) {
                try {
                    ComicArchiveReader.openLocal(context, file.uri, file.size, file.lastModified).use { session ->
                        pageCount = session.listPages().size.takeIf { it > 0 }
                        if (cover == null) cover = session.extractPersistentCover()?.absolutePath
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    onProgress(ScanProgress(index, total, "${file.name} · 索引失败：${error.message.orEmpty()}"))
                }
            }
            onBook(ScannedBook(
                displayName = file.name,
                uriString = uri,
                fileSize = file.size,
                lastModified = file.lastModified,
                coverFilePath = cover,
                localPageCount = pageCount,
                relativePath = file.path,
                parentPath = file.parent.ifEmpty { null }
            ))
            onProgress(ScanProgress(index + 1, total, file.name))
        }
        tree.folders
    }
}
