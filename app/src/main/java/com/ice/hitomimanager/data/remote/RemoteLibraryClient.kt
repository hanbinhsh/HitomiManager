package com.ice.hitomimanager.data.remote

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import com.ice.hitomimanager.data.model.AWAITING_RESCAN
import com.ice.hitomimanager.data.model.WebDavSourceForm
import java.net.URI
import java.util.UUID
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import java.io.File

/** Dispatches remote library operations while retaining the existing persisted network fields. */
class RemoteLibraryClient private constructor(
    private val webDav: WebDavClient,
    private val smb: SmbClient
) : Closeable {
    constructor() : this(WebDavClient(), SmbClient())

    internal suspend fun <T> withScan(
        source: LibrarySource,
        block: suspend (RemoteLibraryClient) -> T
    ): T = coroutineScope {
        val client = RemoteLibraryClient(webDav.forScan(), SmbClient(source))
        // Synchronous streams and SMB sockets are not interrupted by cancelling a Job.
        // The child closes only this scan's active I/O, never a reader or player.
        val monitor = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!this@coroutineScope.isActive) {
                    client.webDav.cancelScan()
                    client.smb.cancelScan()
                }
            }
        }
        try {
            client.use { block(it) }
        } catch (error: Exception) {
            coroutineContext.ensureActive()
            throw error
        } finally {
            monitor.cancel()
        }
    }

    override fun close() = smb.close()

    internal fun sourceFrom(form: WebDavSourceForm, previous: LibrarySource?): LibrarySource {
        require(form.editingSourceId == previous?.id) { "来源已变更，请重新打开" }
        require(form.type != LibrarySourceType.LocalSaf && (previous == null || form.type == previous.type)) {
            "网络来源类型不能更改"
        }
        val base = normalizeBaseUrl(form.baseUrl, form.type)
        val root = form.rootPath.trim().replace('\\', '/').split('/').filter(String::isNotEmpty)
            .joinToString("/", prefix = "/")
        val connect = form.connectTimeoutSecondsText.toIntOrNull()?.takeIf { it in 5..300 }
            ?: error("连接超时必须是 5-300 秒")
        val read = form.readTimeoutSecondsText.toIntOrNull()?.takeIf { it in 5..600 }
            ?: error("读取超时必须是 5-600 秒")
        val now = System.currentTimeMillis()
        val id = previous?.id ?: "${form.type.name.lowercase()}:${UUID.randomUUID()}"
        val changedPath = previous != null &&
            (previous.webDavBaseUrl != base || previous.webDavRootPath != root)
        return LibrarySource(
            id = id,
            name = form.name.trim().ifBlank { URI(base).host ?: form.type.name },
            type = form.type,
            rootUriString = "${form.type.name.lowercase()}|$base|$root",
            webDavBaseUrl = base,
            webDavRootPath = root,
            webDavUsername = form.username.trim().ifBlank { null },
            webDavAllowInsecureTls = form.type == LibrarySourceType.WebDav && form.allowInsecureTls,
            remoteIndexMode = form.indexMode,
            connectTimeoutSeconds = connect,
            readTimeoutSeconds = read,
            createdAt = previous?.createdAt ?: now,
            updatedAt = now,
            lastCompletedScanAt = if (changedPath) AWAITING_RESCAN else previous?.lastCompletedScanAt
        ).also(::validateSource)
    }

    internal fun passwordFor(
        source: LibrarySource,
        previous: LibrarySource?,
        entered: String,
        saved: () -> String?
    ): String? {
        if (source.webDavUsername == null) {
            require(entered.isBlank()) { "使用密码时请填写用户名" }
            return null
        }
        if (entered.isNotBlank()) return entered
        if (source.canReuseCredentialsFrom(previous)) {
            saved()?.takeIf(String::isNotBlank)?.let { return it }
        } else if (!previous?.webDavUsername.isNullOrBlank()) {
            error("服务器、账号或证书选项已变更，请重新输入密码")
        }
        require(source.type == LibrarySourceType.Smb) { "请填写密码，或清空用户名后匿名访问" }
        return null
    }

    fun normalizeBaseUrl(value: String, type: LibrarySourceType = LibrarySourceType.WebDav): String =
        if (type == LibrarySourceType.Smb) SmbAddress.parse(value).url else webDav.normalizeBaseUrl(value)

    fun validateSource(source: LibrarySource) {
        if (source.type == LibrarySourceType.Smb) smb.root(source) else webDav.validateSource(source)
    }

    internal fun openSmb(source: LibrarySource, password: String?, url: String) = smb.open(source, password, url)

    fun buildUrl(source: LibrarySource, path: String): String =
        if (source.type == LibrarySourceType.Smb) smb.root(source).resolve(path).url else webDav.buildUrl(source, path)

    fun testConnection(source: LibrarySource, password: String?): String {
        val entries = listUrl(source, password, buildUrl(source, ""))
        return "连接成功，当前目录 ${entries.size} 个条目"
    }

    fun listUrl(source: LibrarySource, password: String?, url: String): List<WebDavEntry> =
        if (source.type == LibrarySourceType.Smb) smb.list(source, password, url).map {
            WebDavEntry(it.name, it.url, it.isDirectory, it.size, it.lastModified, "${it.size}:${it.lastModified}")
        } else webDav.listUrl(source, password, url)

    fun contentLength(source: LibrarySource, password: String?, url: String): Long =
        if (source.type == LibrarySourceType.Smb) smb.open(source, password, url).use { it.size }
        else webDav.contentLength(source, password, url)

    fun readRange(source: LibrarySource, password: String?, url: String, start: Long, endInclusive: Long): ByteArray =
        if (source.type == LibrarySourceType.Smb) smb.open(source, password, url).use { it.readRange(start, endInclusive) }
        else webDav.readRange(source, password, url, start, endInclusive)

    fun download(source: LibrarySource, password: String?, url: String, target: File,
        expectedSize: Long, onProgress: (Long, Long) -> Unit) {
        if (source.type != LibrarySourceType.Smb) {
            webDav.download(source, password, url, target, expectedSize, onProgress)
            return
        }
        smb.open(source, password, url).use { input ->
            require(input.size == expectedSize) { "SMB 文件大小已变化，请重新扫描" }
            target.parentFile?.mkdirs()
            target.outputStream().use { output ->
                val buffer = ByteArray(512 * 1024)
                var done = 0L
                while (done < input.size) {
                    val count = input.read(buffer, done, length = minOf(buffer.size.toLong(), input.size - done).toInt())
                    if (count <= 0) throw java.io.EOFException("SMB 下载提前结束")
                    output.write(buffer, 0, count)
                    done += count
                    onProgress(done, input.size)
                }
            }
        }
    }
}
