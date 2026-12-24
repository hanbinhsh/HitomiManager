package com.ice.hitomimanager.domain.scanner

import com.ice.hitomimanager.data.remote.WebDavEntry
import com.ice.hitomimanager.domain.util.NaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class RemoteFile(val entry: WebDavEntry, val path: String, val parent: String?)

internal data class RemoteTree(
    val folders: List<ScannedFolder>,
    val files: List<RemoteFile>,
    val firstFailure: String?
)

// Inventory first: a later directory can still contain an apparent move's original file.
internal suspend fun readRemoteTree(
    root: String,
    sourceName: String,
    accept: (String) -> Boolean,
    onProgress: (ScanProgress) -> Unit,
    list: (String) -> List<WebDavEntry>
): RemoteTree {
    val folders = mutableListOf<ScannedFolder>()
    val files = mutableListOf<RemoteFile>()
    val pending = ArrayDeque<Pair<String, String>>()
    val visited = hashSetOf(root.trimEnd('/'))
    var firstFailure: String? = null
    pending.addLast("" to root)
    while (pending.isNotEmpty()) {
        coroutineContext.ensureActive()
        val (parent, url) = pending.removeFirst()
        onProgress(ScanProgress(0, 0, parent.ifEmpty { null }, sourceName))
        val entries = try {
            list(url)
        } catch (error: Exception) {
            if (error is CancellationException || parent.isEmpty()) throw error
            coroutineContext.ensureActive()
            val message = "无法读取 $parent：${error.message.orEmpty().substringBefore('\n')}"
            if (firstFailure == null) firstFailure = message
            onProgress(ScanProgress(0, 0, message))
            continue
        }
        for (entry in entries.sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) }) {
            coroutineContext.ensureActive()
            if (!entry.isDirectory && !accept(entry.name)) continue
            if (!visited.add(entry.url.trimEnd('/'))) continue
            val path = if (parent.isEmpty()) entry.name else "$parent/${entry.name}"
            if (entry.isDirectory) {
                folders += ScannedFolder(path, parent.ifEmpty { null }, entry.name)
                pending.addLast(path to entry.url)
            } else {
                files += RemoteFile(entry, path, parent.ifEmpty { null })
            }
        }
    }
    return RemoteTree(folders, files, firstFailure)
}
