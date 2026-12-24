package com.ice.hitomimanager.domain.reader

import com.ice.hitomimanager.domain.storage.replaceAtomically
import android.content.Context
import com.ice.hitomimanager.data.model.RemoteCachePolicy
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class RemoteArchiveCache internal constructor(private val root: File) {
    constructor(context: Context) : this(File(context.filesDir, "remote_archives"))

    private val active = mutableMapOf<String, Int>()
    private var usedBytes: Long? = null

    @Synchronized
    fun acquire(key: String) {
        active[key] = (active[key] ?: 0) + 1
    }

    fun completeFile(key: String): File = File(root, "$key/archive.zip")

    fun cachedArchive(key: String, size: Long): File? =
        completeFile(key).takeIf { it.isFile && it.length() == size }
            ?.also { it.setLastModified(System.currentTimeMillis()) }

    // A block index alone is ambiguous after changing the configured block size.
    private fun blockFile(key: String, start: Long, length: Int): File =
        File(root, "$key/blocks/$start-$length.bin")

    fun readBlock(key: String, start: Long, length: Int): ByteArray? {
        val file = blockFile(key, start, length)
        if (!file.isFile || file.length() != length.toLong()) return null
        return try {
            file.readBytes().takeIf { it.size == length }?.also {
                file.setLastModified(System.currentTimeMillis())
            }
        } catch (_: IOException) {
            null
        }
    }

    fun writeBlock(key: String, start: Long, bytes: ByteArray) {
        save(blockFile(key, start, bytes.size), bytes.size.toLong()) { it.writeBytes(bytes) }
    }

    fun download(key: String, expectedSize: Long, write: (File) -> Unit): File =
        save(completeFile(key), expectedSize, write)

    private fun save(target: File, expectedSize: Long, write: (File) -> Unit): File {
        val directory = requireNotNull(target.parentFile)
        directory.mkdirs()
        val temporary = File.createTempFile("entry", ".part", directory)
        try {
            write(temporary)
            check(expectedSize > 0 && temporary.length() == expectedSize) { "远程文件读取不完整，请重试" }
            // Only the rename and accounting are serialized, never the network transfer.
            synchronized(this) {
                val previousSize = target.length()
                temporary.replaceAtomically(target)
                usedBytes = usedBytes?.let { it - previousSize + expectedSize }
            }
            return target
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun usageBytes(): Long = usedBytes ?: root.walkTopDown()
        .filter { it.isFile && !it.name.endsWith(".part") }
        .sumOf(File::length).also { usedBytes = it }

    @Synchronized
    fun release(key: String, policy: RemoteCachePolicy, cacheLimitBytes: Long) {
        val count = active[key] ?: return
        if (count > 1) {
            active[key] = count - 1
            return
        }
        active.remove(key)
        when (policy) {
            RemoteCachePolicy.Session -> {
                File(root, key).deleteRecursively()
                usedBytes = null
            }
            RemoteCachePolicy.Lru -> trimTo(cacheLimitBytes)
            RemoteCachePolicy.Persistent -> Unit
        }
    }

    private fun trimTo(limit: Long) {
        if (limit <= 0L || usageBytes() <= limit) return
        var remaining = usageBytes()
        val candidates = root.listFiles().orEmpty().asSequence()
            .filterNot { it.name in active }
            .flatMap { it.walkTopDown().filter(File::isFile) }
            .sortedBy(File::lastModified)
        for (file in candidates) {
            val length = file.length()
            if (file.delete() && !file.name.endsWith(".part")) remaining -= length
            if (remaining <= limit) break
        }
        usedBytes = remaining
    }

    @Synchronized
    fun clear() {
        root.listFiles()?.filterNot { it.name in active }?.forEach(File::deleteRecursively)
        usedBytes = null
    }
}

internal fun archiveKey(
    sourceId: String,
    url: String,
    etag: String?,
    size: Long,
    lastModified: Long
): String {
    val value = "$sourceId\n$url\n${etag.orEmpty()}\n$size\n$lastModified"
    return MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
