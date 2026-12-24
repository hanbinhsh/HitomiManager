package com.ice.hitomimanager.data.remote

import kotlinx.coroutines.CancellationException
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.share.DiskShare
import com.ice.hitomimanager.data.model.LibrarySource
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class SmbClient internal constructor(private val scanSource: LibrarySource? = null) : Closeable {
    // Only the sequential scanner borrows a connection. Readers own their sessions.
    private var shared: SmbConnection? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var cancelled = false

    internal fun cancelScan() {
        cancelled = true
        runCatching { socket?.close() }
    }

    private fun onSocketCreated(opened: Socket) {
        if (scanSource == null) return
        socket = opened
        if (cancelled) {
            opened.close()
            throw CancellationException("扫描已停止")
        }
    }

    private fun acquire(source: LibrarySource, password: String?, address: SmbAddress): SmbConnection {
        if (scanSource == null) return connect(source, password, address)
        if (cancelled) throw CancellationException("扫描已停止")
        check(source == scanSource) { "扫描来源已更改" }
        shared?.takeIf { it.isReady }?.let { return it }
        close()
        return connect(source, password, address).also { shared = it }
    }

    override fun close() {
        shared?.close()
        shared = null
        socket = null
    }

    fun root(source: LibrarySource): SmbAddress = SmbAddress.parse(source.webDavBaseUrl.orEmpty())
        .resolve(source.webDavRootPath.orEmpty())

    fun list(source: LibrarySource, password: String?, url: String): List<SmbEntry> = readableErrors {
        val address = SmbAddress.parse(url).also { it.requireWithin(root(source)) }
        val session = acquire(source, password, address)
        try {
            session.share.list(address.filePath).filter {
                it.fileName != "." && it.fileName != ".." &&
                    it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value == 0L
            }.map {
                SmbEntry(it.fileName, address.child(it.fileName).url,
                    it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L,
                    it.endOfFile, it.lastWriteTime.toEpochMillis())
            }
        } finally {
            if (scanSource == null) session.close()
        }
    }

    fun open(source: LibrarySource, password: String?, url: String): SmbReadHandle = readableErrors {
        val address = SmbAddress.parse(url).also { it.requireWithin(root(source)) }
        val session = acquire(source, password, address)
        try {
            val file = session.share.openFile(address.filePath,
                EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES),
                EnumSet.noneOf(FileAttributes::class.java), EnumSet.allOf(SMB2ShareAccess::class.java),
                SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE))
            try {
                val size = file.getFileInformation(FileStandardInformation::class.java).endOfFile
                SmbReadHandle(file, session.takeIf { scanSource == null }, size)
            } catch (error: Throwable) {
                runCatching { file.close() }
                throw error
            }
        } catch (error: Throwable) {
            if (scanSource == null) session.close()
            throw error
        }
    }

    private fun connect(source: LibrarySource, password: String?, address: SmbAddress): SmbConnection {
        val config = SmbConfig.builder()
            .withTimeout(source.readTimeoutSeconds.coerceIn(5, 600).toLong(), TimeUnit.SECONDS)
            .withSoTimeout(source.readTimeoutSeconds.coerceIn(5, 600).toLong(), TimeUnit.SECONDS)
            .withSocketFactory(TimeoutSocketFactory(source.connectTimeoutSeconds.coerceIn(5, 300) * 1000, ::onSocketCreated))
            .build()
        val client = SMBClient(config)
        var connection: Connection? = null
        try {
            connection = client.connect(address.host, address.port)
            val account = source.webDavUsername.orEmpty().trim()
            val auth = if (account.isEmpty()) AuthenticationContext.anonymous() else {
                val domain = account.substringBefore('\\', "")
                AuthenticationContext(account.substringAfter('\\'), password.orEmpty().toCharArray(), domain)
            }
            val session = connection.authenticate(auth)
            val share = session.connectShare(address.share) as? DiskShare ?: error("SMB 共享不是文件目录")
            return SmbConnection(client, connection, share)
        } catch (error: Throwable) {
            runCatching { connection?.close(true) }
            runCatching { client.close() }
            throw error
        }
    }
}

data class SmbEntry(val name: String, val url: String, val isDirectory: Boolean, val size: Long, val lastModified: Long)

internal class SmbConnection(
    private val client: SMBClient,
    private val connection: Connection,
    val share: DiskShare
) : Closeable {
    val isReady: Boolean get() = connection.isConnected && share.isConnected

    override fun close() {
        runCatching { share.close() }
        // This connection is dedicated to one read-only share. Disconnect the
        // transport after TREE_DISCONNECT; some servers leave LOGOFF outstanding
        // for the full read timeout even after the requested data was delivered.
        runCatching { connection.close(true) }
        runCatching { client.close() }
    }
}

class SmbReadHandle internal constructor(
    private val file: com.hierynomus.smbj.share.File,
    private val session: SmbConnection?,
    val size: Long
) : Closeable {
    fun read(buffer: ByteArray, position: Long, offset: Int = 0, length: Int = buffer.size): Int = readableErrors {
        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("SMB 读取已取消")
        file.read(buffer, position, offset, length)
    }

    fun readRange(start: Long, endInclusive: Long): ByteArray {
        require(start >= 0 && endInclusive >= start && endInclusive - start < Int.MAX_VALUE)
        val bytes = ByteArray((endInclusive - start + 1).toInt())
        var done = 0
        while (done < bytes.size) {
            val count = read(bytes, start + done, done, bytes.size - done)
            if (count <= 0) throw EOFException("SMB 文件已变化或读取提前结束，请重新扫描")
            done += count
        }
        return bytes
    }

    override fun close() {
        try { file.close() } finally { session?.close() }
    }
}

private inline fun <T> readableErrors(block: () -> T): T = try {
    block()
} catch (error: Exception) {
    if (error is java.util.concurrent.CancellationException ||
        (error is java.io.InterruptedIOException && error !is java.net.SocketTimeoutException)) throw error
    val detail = error.message.orEmpty()
    val reason = when {
        error is java.net.UnknownHostException -> "找不到 SMB 服务器，请检查主机名"
        error is java.net.ConnectException -> "无法连接 SMB 服务器，请检查地址和端口"
        "LOGON_FAILURE" in detail -> "SMB 登录失败，请检查用户名、密码和域"
        "ACCESS_DENIED" in detail -> "SMB 无权读取共享或文件"
        "BAD_NETWORK_NAME" in detail -> "SMB 共享名不存在"
        "NAME_NOT_FOUND" in detail || "PATH_NOT_FOUND" in detail -> "SMB 路径不存在"
        error is java.net.SocketTimeoutException || detail.contains("timeout", true) -> "SMB 连接或读取超时"
        else -> "SMB 访问失败"
    }
    throw IOException("$reason：$detail", error)
}

private class TimeoutSocketFactory(
    private val timeoutMillis: Int,
    private val onCreated: (Socket) -> Unit
) : SocketFactory() {
    override fun createSocket(): Socket = Socket().also(onCreated)
    private fun connect(host: String, port: Int, local: InetAddress? = null, localPort: Int = 0): Socket {
        val socket = createSocket()
        try {
            if (local != null) socket.bind(InetSocketAddress(local, localPort))
            socket.connect(InetSocketAddress(host, port), timeoutMillis)
            return socket
        } catch (error: Throwable) { socket.close(); throw error }
    }
    override fun createSocket(host: String, port: Int): Socket = connect(host, port)
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = connect(host, port, local, localPort)
    override fun createSocket(host: InetAddress, port: Int): Socket = connect(host.hostAddress!!, port)
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = connect(host.hostAddress!!, port, local, localPort)
}
