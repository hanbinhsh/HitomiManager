package com.ice.hitomimanager.domain.reader

import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import com.ice.hitomimanager.data.remote.SmbReadHandle
import com.ice.hitomimanager.data.model.LibrarySourceType
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import kotlin.math.min

class HttpRangeSeekableByteChannel(
    private val client: RemoteLibraryClient,
    private val source: LibrarySource,
    private val password: String?,
    private val url: String,
    private val contentLength: Long,
    private val blockSize: Int,
    private val cache: RemoteArchiveCache,
    private val cacheKey: String
) : SeekableByteChannel {
    private var currentPosition = 0L
    private var open = true
    private var hotStart = -1L
    private var hotBlock: ByteArray? = null
    private var smbHandle: SmbReadHandle? = null

    private fun readRemoteBlock(start: Long, end: Long): ByteArray {
        if (source.type != LibrarySourceType.Smb) return client.readRange(source, password, url, start, end)
        // Keep one authenticated handle for all cache misses in this archive session.
        val handle = smbHandle ?: client.openSmb(source, password, url).also {
            if (it.size != contentLength) { it.close(); error("SMB 文件大小已变化，请重新扫描") }
            smbHandle = it
        }
        return handle.readRange(start, end)
    }

    @Synchronized
    override fun read(destination: ByteBuffer): Int {
        ensureOpen()
        if (!destination.hasRemaining()) return 0
        if (currentPosition >= contentLength) return -1
        var copied = 0
        while (destination.hasRemaining() && currentPosition < contentLength) {
            val blockIndex = currentPosition / blockSize
            val blockStart = blockIndex * blockSize
            val blockEnd = min(contentLength - 1L, blockStart + blockSize - 1L)
            val length = (blockEnd - blockStart + 1).toInt()
            val bytes = hotBlock?.takeIf { hotStart == blockStart }
                ?: (cache.readBlock(cacheKey, blockStart, length)
                    ?: readRemoteBlock(blockStart, blockEnd).also { block ->
                        if (block.size != length) throw java.io.EOFException("远程文件分块读取不完整")
                        cache.writeBlock(cacheKey, blockStart, block)
                    }).also { block ->
                        hotBlock = block
                        hotStart = blockStart
                    }
            val offset = (currentPosition - blockStart).toInt()
            if (offset >= bytes.size) break
            val count = min(destination.remaining(), bytes.size - offset)
            destination.put(bytes, offset, count)
            currentPosition += count
            copied += count
        }
        return if (copied == 0) -1 else copied
    }

    override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()

    @Synchronized
    override fun position(): Long {
        ensureOpen()
        return currentPosition
    }

    @Synchronized
    override fun position(newPosition: Long): SeekableByteChannel {
        ensureOpen()
        require(newPosition >= 0L) { "position must be non-negative" }
        currentPosition = newPosition
        return this
    }

    override fun size(): Long = contentLength

    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()

    override fun isOpen(): Boolean = open

    @Synchronized
    override fun close() {
        open = false
        hotBlock = null
        smbHandle?.close()
        smbHandle = null
    }

    private fun ensureOpen() {
        if (!open) throw ClosedChannelException()
    }
}
