package com.ice.hitomimanager.domain.reader

import com.ice.hitomimanager.domain.storage.replaceAtomically
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.ice.hitomimanager.data.model.PageInfo
import com.ice.hitomimanager.domain.util.NaturalOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

object ComicArchiveReader {
    data class ExtractedPage(val file: File, val info: PageInfo)

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif")

    /** Open on Dispatchers.IO. Some document providers only expose a non-seekable pipe. */
    fun openLocal(context: Context, uri: Uri, size: Long, lastModified: Long): ComicArchiveSession {
        val key = archiveKey("local", uri.toString(), null, size, lastModified)
        val input = try {
            context.contentResolver.openFileDescriptor(uri, "r")?.let {
                ParcelFileDescriptor.AutoCloseInputStream(it)
            }
        } catch (_: IOException) {
            null
        }
        if (input != null) {
            try {
                val channel = input.channel
                if (channel.size() > 0L) {
                    channel.position(0L)
                    return ZipComicArchiveSession(context, openSeekableZip(channel), key, input::close)
                }
            } catch (_: IOException) {
                // Fall back to the provider's sequential stream.
            } catch (failure: Throwable) {
                input.close()
                throw failure
            }
            input.close()
        }
        return StreamingSession(context, uri, key)
    }

    fun isImageEntryName(name: String): Boolean {
        val path = name.replace('\\', '/').lowercase()
        val fileName = path.substringAfterLast('/')
        return !path.contains("__macosx/") && !fileName.startsWith('.') &&
            fileName.substringAfterLast('.', "") in imageExtensions
    }

    internal fun outputFile(context: Context, key: String, entry: String, index: Int?): File {
        val ext = entry.substringAfterLast('.').lowercase()
        require(ext in imageExtensions)
        return if (index == null) File(context.filesDir, "covers/$key/cover.$ext")
        else File(context.cacheDir, "reader_pages/$key/page_$index.$ext")
    }

    internal suspend fun writeEntry(input: InputStream, target: File, expectedSize: Long) {
        val directory = requireNotNull(target.parentFile)
        directory.mkdirs()
        val temporary = File.createTempFile("image", ".part", directory)
        try {
            val job = currentCoroutineContext()
            temporary.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    job.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                }
            }
            if (temporary.length() == 0L || (expectedSize >= 0L && temporary.length() != expectedSize)) {
                throw IOException("图片内容不完整，请重试")
            }
            temporary.replaceAtomically(target)
        } finally {
            temporary.delete()
        }
    }

    internal fun describe(file: File, name: String, modified: Long): ExtractedPage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return ExtractedPage(file, PageInfo(
            entryName = name,
            modifiedTimeMillis = modified.takeIf { it > 0L },
            sizeBytes = file.length(),
            width = bounds.outWidth.coerceAtLeast(0),
            height = bounds.outHeight.coerceAtLeast(0)
        ))
    }

    private class StreamingSession(
        private val context: Context,
        private val uri: Uri,
        private val key: String
    ) : ComicArchiveSession {
        private val mutex = Mutex()
        private var names: List<String>? = null

        private fun stream(): ZipInputStream {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取压缩包")
            return ZipInputStream(BufferedInputStream(input))
        }

        override suspend fun listPages(): List<String> = withContext(Dispatchers.IO) {
            mutex.withLock {
                names ?: stream().use { zip ->
                    val pages = mutableListOf<String>()
                    while (true) {
                        ensureActive()
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory && isImageEntryName(entry.name)) pages += entry.name
                        zip.closeEntry()
                    }
                    pages.sortedWith(NaturalOrder::compare).also { names = it }
                }
            }
        }

        override suspend fun extractPersistentCover(): File? =
            listPages().firstOrNull()?.let { extract(it, null)?.file }

        override suspend fun extractPage(entryName: String, pageIndex: Int): ExtractedPage? =
            extract(entryName, pageIndex)

        private suspend fun extract(name: String, index: Int?): ExtractedPage? = withContext(Dispatchers.IO) {
            mutex.withLock {
                val target = outputFile(context, key, name, index)
                if (target.isFile && target.length() > 0L) return@withLock describe(target, name, 0L)
                stream().use { zip ->
                    while (true) {
                        ensureActive()
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory && entry.name == name) {
                            writeEntry(zip, target, entry.size)
                            return@withLock describe(target, name, entry.time)
                        }
                        zip.closeEntry()
                    }
                    null
                }
            }
        }

        override fun close() = Unit
    }
}
