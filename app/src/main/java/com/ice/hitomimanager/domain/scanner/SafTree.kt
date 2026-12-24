package com.ice.hitomimanager.domain.scanner

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.ice.hitomimanager.domain.util.NaturalOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

internal data class SafFile(
    val uri: Uri,
    val name: String,
    val parent: String,
    val size: Long,
    val lastModified: Long
) {
    val path: String get() = if (parent.isEmpty()) name else "$parent/$name"
}

internal data class SafTree(val files: List<SafFile>, val folders: List<ScannedFolder>)

// Query once per folder. DocumentFile getters would each make a separate provider call,
// including for every comparison while sorting.
internal suspend fun readSafTree(
    context: Context,
    root: Uri,
    accept: (String) -> Boolean,
    onDirectory: (String) -> Unit
): SafTree {
    val projection = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
    )
    val directories = ArrayDeque<Pair<String, String>>()
    directories.add(DocumentsContract.getTreeDocumentId(root) to "")
    val visited = hashSetOf<String>()
    val files = mutableListOf<SafFile>()
    val folders = mutableListOf<ScannedFolder>()
    val job = currentCoroutineContext()
    while (directories.isNotEmpty()) {
        job.ensureActive()
        val (id, parent) = directories.removeFirst()
        if (!visited.add(id)) continue
        val path = parent.ifEmpty { "/" }
        onDirectory(path)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, id)
        val cursor = context.contentResolver.query(children, projection, null, null, null)
            ?: throw IOException("无法读取目录：$path，请检查授权")
        cursor.use {
            val docId = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val displayName = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            val mime = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            val size = it.getColumnIndex(Document.COLUMN_SIZE)
            val modified = it.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
            while (it.moveToNext()) {
                job.ensureActive()
                val child = it.getString(docId) ?: throw IOException("目录条目缺少标识：$path")
                val name = it.getString(displayName) ?: throw IOException("目录条目缺少名称：$path")
                if (it.getString(mime) == Document.MIME_TYPE_DIR) {
                    if (child in visited) continue
                    val nested = if (parent.isEmpty()) name else "$parent/$name"
                    folders += ScannedFolder(nested, parent.ifEmpty { null }, name)
                    directories.add(child to nested)
                } else if (accept(name)) {
                    files += SafFile(
                        DocumentsContract.buildDocumentUriUsingTree(root, child), name, parent,
                        if (size >= 0 && !it.isNull(size)) it.getLong(size) else 0L,
                        if (modified >= 0 && !it.isNull(modified)) it.getLong(modified) else 0L
                    )
                }
            }
            // A provider can return a partial cursor while it is fetching the rest.
            val extras = it.extras
            if (extras.getBoolean(DocumentsContract.EXTRA_LOADING)) {
                throw IOException("目录尚未加载完成：$path，请稍后重新扫描")
            }
            extras.getString(DocumentsContract.EXTRA_ERROR)?.let { message ->
                throw IOException("无法读取目录：$path，$message")
            }
        }
    }
    files.sortWith { a, b -> NaturalOrder.compare(a.name, b.name) }
    return SafTree(files, folders.distinctBy(ScannedFolder::path))
}
