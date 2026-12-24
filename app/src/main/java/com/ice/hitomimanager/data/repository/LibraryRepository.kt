package com.ice.hitomimanager.data.repository

import com.ice.hitomimanager.data.local.dao.SKIPPED_UNQUEUED
import androidx.core.net.toUri
import com.ice.hitomimanager.domain.util.NaturalOrder
import com.ice.hitomimanager.data.local.DatabaseTransfer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.ice.hitomimanager.data.local.AppDatabase
import com.ice.hitomimanager.data.local.entity.BookEntity
import com.ice.hitomimanager.data.local.entity.BookTagEntity
import com.ice.hitomimanager.data.local.entity.LibraryFolderEntity
import com.ice.hitomimanager.data.local.entity.TagEntity
import com.ice.hitomimanager.data.model.BookItem
import com.ice.hitomimanager.data.model.BookSortMode
import com.ice.hitomimanager.data.model.CleanupResult
import com.ice.hitomimanager.data.model.DatabaseImportResult
import com.ice.hitomimanager.data.model.HitomiBookMeta
import com.ice.hitomimanager.data.model.LibraryFolderNode
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.model.RemoteArchiveSettings
import com.ice.hitomimanager.data.model.RemoteReaderProgress
import com.ice.hitomimanager.data.model.WebDavSourceForm
import com.ice.hitomimanager.data.model.TagCountItem
import com.ice.hitomimanager.data.model.toBookItem
import com.ice.hitomimanager.data.local.entity.toEntity
import com.ice.hitomimanager.data.local.entity.toLibrarySource
import com.ice.hitomimanager.domain.scanner.DocumentTreeScanner
import com.ice.hitomimanager.domain.scanner.WebDavArchiveScanner
import com.ice.hitomimanager.domain.reader.ComicArchiveReader
import com.ice.hitomimanager.domain.reader.ComicArchiveSession
import com.ice.hitomimanager.domain.reader.ComicArchiveSessionFactory
import com.ice.hitomimanager.domain.reader.RemoteArchiveCache
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import com.ice.hitomimanager.domain.security.WebDavCredentialStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.ice.hitomimanager.data.local.entity.MatchCandidateEntity
import com.ice.hitomimanager.data.local.entity.MatchTaskEntity
import com.ice.hitomimanager.data.model.MatchTaskFilter
import com.ice.hitomimanager.data.model.MatchTaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import androidx.room.withTransaction
import com.ice.hitomimanager.domain.scanner.ScanProgress
import kotlinx.coroutines.flow.combine
import java.io.File
import java.io.FileNotFoundException

class LibraryRepository(
    private val context: Context
) {
    private var db = AppDatabase.get(context)
    private var bookDao = db.bookDao()
    private var tagDao = db.tagDao()
    private val scanner = DocumentTreeScanner(context)
    private val webDavClient = RemoteLibraryClient()
    private val credentialStore = WebDavCredentialStore(context)
    private val remoteArchiveCache = RemoteArchiveCache(context)
    private val archiveSessionFactory = ComicArchiveSessionFactory(
        context,
        webDavClient,
        remoteArchiveCache
    )
    private var matchTaskDao = db.matchTaskDao()

    private fun reconnectDatabase() {
        db = AppDatabase.get(context)
        bookDao = db.bookDao()
        tagDao = db.tagDao()
        matchTaskDao = db.matchTaskDao()
    }

    fun observeSources(): Flow<List<LibrarySource>> {
        return bookDao.observeSources().map { list ->
            list.map { entity ->
                entity.toLibrarySource().let { source ->
                    source.copy(hasStoredPassword = credentialStore.hasPassword(source.id))
                }
            }
        }
    }

    suspend fun getSources(): List<LibrarySource> {
        return bookDao.getSources().map { entity ->
            entity.toLibrarySource().let { source ->
                source.copy(hasStoredPassword = credentialStore.hasPassword(source.id))
            }
        }
    }

    suspend fun validateCachedBookAvailability(): Int = withContext(Dispatchers.IO) {
        val unavailableUris = bookDao.getLocalBookUris().filter { uriString ->
            ensureActive()
            try {
                context.contentResolver.openFileDescriptor(uriString.toUri(), "r")?.close()
                false
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                isUnavailableArchiveError(error)
            }
        }

        unavailableUris.chunked(500).forEach { batch ->
            bookDao.markBooksUnavailable(batch)
        }
        unavailableUris.size
    }

    suspend fun ensureLegacyLocalSource(rootUriString: String?) {
        if (rootUriString.isNullOrBlank()) return
        if (bookDao.getSourceByRoot(rootUriString) != null) return
        val now = System.currentTimeMillis()
        bookDao.upsertSource(
            LibrarySource(
                id = rootUriString,
                name = localDisplayName(rootUriString.toUri()),
                type = LibrarySourceType.LocalSaf,
                rootUriString = rootUriString,
                createdAt = now,
                updatedAt = now
            ).toEntity()
        )
    }

    suspend fun addOrUpdateLocalSource(uri: Uri): LibrarySource {
        val uriString = uri.toString()
        val now = System.currentTimeMillis()
        val old = bookDao.getSourceByRoot(uriString)?.toLibrarySource()
        val source = LibrarySource(
            id = old?.id ?: uriString,
            name = old?.name ?: localDisplayName(uri),
            type = LibrarySourceType.LocalSaf,
            rootUriString = uriString,
            createdAt = old?.createdAt ?: now,
            updatedAt = now,
            lastCompletedScanAt = old?.lastCompletedScanAt
        )
        bookDao.upsertSource(source.toEntity())
        return source
    }

    private suspend fun networkSourceDraft(form: WebDavSourceForm): Pair<LibrarySource, String?> {
        val previous = form.editingSourceId?.let { bookDao.getSource(it)?.toLibrarySource() }
        val source = webDavClient.sourceFrom(form, previous)
        val password = webDavClient.passwordFor(source, previous, form.password) {
            credentialStore.loadPassword(source.id)
        }
        return source to password
    }

    suspend fun saveWebDavSource(form: WebDavSourceForm): LibrarySource = withContext(Dispatchers.IO) {
        val (source, password) = networkSourceDraft(form)
        db.withTransaction {
            bookDao.upsertSource(source.toEntity())
            bookDao.updateFolderSourceName(source.id, source.name)
            if (password == null) credentialStore.deletePassword(source.id)
            else if (form.password.isNotBlank()) credentialStore.savePassword(source.id, password)
        }
        source
    }

    suspend fun testWebDavSource(form: WebDavSourceForm): String = withContext(Dispatchers.IO) {
        val (source, password) = networkSourceDraft(form)
        webDavClient.testConnection(source, password)
    }

    suspend fun renameSource(sourceId: String, name: String): LibrarySource {
        val old = bookDao.getSource(sourceId)?.toLibrarySource() ?: error("目录来源不存在")
        val fixedName = name.trim()
        require(fixedName.isNotBlank()) { "目录名称不能为空" }
        val source = old.copy(
            name = fixedName,
            updatedAt = System.currentTimeMillis()
        )
        db.withTransaction {
            bookDao.upsertSource(source.toEntity())
            bookDao.updateFolderSourceName(sourceId, fixedName)
        }
        return source
    }

    suspend fun removeSourceConfiguration(sourceId: String) = withContext(Dispatchers.IO) {
        bookDao.deleteSource(sourceId)
        credentialStore.deletePassword(sourceId)
    }

    suspend fun remoteCacheUsageBytes(): Long = withContext(Dispatchers.IO) {
        remoteArchiveCache.usageBytes()
    }

    suspend fun clearRemoteArchiveCache() = withContext(Dispatchers.IO) {
        remoteArchiveCache.clear()
    }

    suspend fun <T> withArchive(
        book: BookItem,
        settings: RemoteArchiveSettings,
        allowFullDownload: Boolean,
        onProgress: (RemoteReaderProgress) -> Unit = {},
        block: suspend (ComicArchiveSession) -> T
    ): T = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val uri = book.uriString.toUri()
        val session = if (uri.scheme == "content") {
            ComicArchiveReader.openLocal(context, uri, book.fileSize, book.lastModified)
        } else {
            val source = bookDao.getSource(book.sourceId)?.toLibrarySource()
                ?: error("远程来源配置不存在，请重新添加网络盘")
            require(source.isRemote) { "该作品不是网络盘来源" }
            archiveSessionFactory.openRemote(
                book, source, credentialStore.loadPassword(source.id), settings, allowFullDownload
            ) { progress ->
                job.ensureActive()
                onProgress(progress)
            }
        }
        session.use {
            job.ensureActive()
            block(it)
        }
    }

    suspend fun resolveLocalPageCount(
        book: BookItem,
        settings: RemoteArchiveSettings,
        allowFullDownload: Boolean,
        onProgress: (RemoteReaderProgress) -> Unit = {}
    ): Int? = withContext(Dispatchers.IO) {
        book.localPageCount?.takeIf { it > 0 }?.let { return@withContext it }
        val pageCount = withArchive(book, settings, allowFullDownload, onProgress) {
            it.listPages().size
        }.takeIf { it > 0 }
        if (pageCount != null) {
            bookDao.updateArchiveIndex(
                uriString = book.uriString,
                coverFilePath = null,
                localPageCount = pageCount,
                remoteEtag = book.remoteEtag,
                updatedAt = System.currentTimeMillis()
            )
        }
        pageCount
    }

    fun pagedBooksForSourceIds(
        sourceIds: List<String>,
        tagKeys: Set<String>,
        query: String,
        sortMode: BookSortMode
    ): Flow<PagingData<BookItem>> {
        return Pager(
            PagingConfig(pageSize = 60, enablePlaceholders = false)
        ) {
            bookDao.pagingBooksForSourceIds(
                sourceIds = sourceIds,
                sourceCount = sourceIds.size,
                tagKeys = tagKeys.toList(),
                tagCount = tagKeys.size,
                query = query.trim(),
                sortMode = sortMode.name
            )
        }.flow.map { pagingData -> pagingData.map { it.toBookItem() } }
    }

    fun observeBookCountByFiltersForSourceIds(
        sourceIds: List<String>,
        tagKeys: Set<String>,
        query: String
    ): Flow<Int> {
        return bookDao.observeBookCountByFiltersForSourceIds(
            sourceIds = sourceIds,
            sourceCount = sourceIds.size,
            tagKeys = tagKeys.toList(),
            tagCount = tagKeys.size,
            query = query.trim()
        )
    }

    fun observeChildFolders(sourceId: String, parentPath: String): Flow<List<LibraryFolderNode>> {
        return bookDao.observeChildFolders(sourceId, parentPath)
            .map { list -> list.sortedWith { a, b -> NaturalOrder.compare(a.name, b.name) }.map { it.toNode() } }
    }

    fun observeBooksInFolder(sourceId: String, parentPath: String, sort: BookSortMode): Flow<List<BookItem>> {
        return bookDao.observeBooksInFolder(sourceId, parentPath, sort.name)
            .map { list -> list.map { it.toBookItem() } }
    }

    fun observeMatchTasksByStatusesForSourceIds(
        sourceIds: List<String>,
        statuses: List<String>
    ): Flow<List<MatchTaskEntity>> {
        return if (statuses.isEmpty()) {
            matchTaskDao.observeTasksForSourceIds(sourceIds, sourceIds.size)
        } else {
            matchTaskDao.observeTasksByStatusesForSourceIds(
                sourceIds = sourceIds,
                sourceCount = sourceIds.size,
                statuses = statuses
            )
        }
    }

    fun observeMatchTaskFilterCountsForSourceIds(
        sourceIds: List<String>
    ): Flow<Map<MatchTaskFilter, Int>> {
        return combine(
            matchTaskDao.observeStatusCountsForSourceIds(sourceIds, sourceIds.size),
            bookDao.observeUnqueuedUnmatchedBookCountForSourceIds(sourceIds, sourceIds.size)
        ) { statusCounts, unqueuedCount ->
            buildMatchTaskFilterCounts(statusCounts, unqueuedCount)
        }
    }

    private fun buildMatchTaskFilterCounts(
        statusCounts: List<com.ice.hitomimanager.data.local.dao.MatchTaskStatusCount>,
        unqueuedCount: Int
    ): Map<MatchTaskFilter, Int> {
        val byStatus = statusCounts.associate { it.status to it.count }
        val running = listOf(
            MatchTaskStatus.Pending,
            MatchTaskStatus.Running
        ).sumOf { byStatus[it] ?: 0 }

        return mapOf(
            MatchTaskFilter.All to byStatus.values.sum(),
            MatchTaskFilter.Running to running,
            MatchTaskFilter.Success to (byStatus[MatchTaskStatus.AutoMatched] ?: 0),
            MatchTaskFilter.NeedReview to (byStatus[MatchTaskStatus.NeedReview] ?: 0),
            MatchTaskFilter.Failed to (byStatus[MatchTaskStatus.Failed] ?: 0),
            MatchTaskFilter.Skipped to (byStatus[MatchTaskStatus.Skipped] ?: 0),
            MatchTaskFilter.Unqueued to unqueuedCount
        )
    }

    suspend fun getUnmatchedBooksForSourceIds(
        sourceIds: List<String>
    ): List<BookItem> {
        return bookDao.getUnmatchedBooksForSourceIds(sourceIds, sourceIds.size)
            .map { it.toBookItem() }
    }

    suspend fun repairMissingCover(
        book: BookItem,
        remoteSettings: RemoteArchiveSettings = RemoteArchiveSettings()
    ) {
        withContext(Dispatchers.IO) {
            try {
                val currentPath = book.coverFilePath
                if (!currentPath.isNullOrBlank() && File(currentPath).length() > 0) {
                    return@withContext
                }

                withArchive(book, remoteSettings, allowFullDownload = true) { session ->
                    val pages = session.listPages()
                    val cover = session.extractPersistentCover()
                    val now = System.currentTimeMillis()
                    bookDao.updateArchiveIndex(
                        uriString = book.uriString,
                        coverFilePath = cover?.absolutePath,
                        localPageCount = pages.size.takeIf { it > 0 },
                        remoteEtag = book.remoteEtag,
                        updatedAt = now
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (book.uriString.startsWith("content://") && isUnavailableArchiveError(error)) {
                    bookDao.markBookUnavailable(book.uriString)
                    return@withContext
                }
                throw error
            }
        }
    }

    private fun isUnavailableArchiveError(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is FileNotFoundException || cause is SecurityException) return true
            val message = cause.message.orEmpty()
            if (
                message.contains("Missing file", ignoreCase = true) ||
                message.contains("does not exist", ignoreCase = true) ||
                message.contains("permission", ignoreCase = true)
            ) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    suspend fun clearDatabase() = withContext(Dispatchers.IO) {
        val remoteIds = getSources().filter { it.isRemote }.map { it.id }
        db.clearAllTables()
        remoteIds.forEach { credentialStore.deletePassword(it) }
    }

    suspend fun exportDatabaseTo(uri: Uri) = withContext(Dispatchers.IO) {
        DatabaseTransfer(context).exportTo(uri, db)
    }

    suspend fun importDatabaseFrom(uri: Uri): DatabaseImportResult = withContext(Dispatchers.IO) {
        val oldSources = getSources().filter { it.isRemote }.associateBy { it.id }
        val result = DatabaseTransfer(context).importFrom(
            uri = uri,
            current = db,
            close = { AppDatabase.closeInstance() },
            reopen = { reconnectDatabase(); db }
        )
        val imported = getSources().associateBy { it.id }
        oldSources.forEach { (id, old) ->
            val source = imported[id]
            if (source == null || !source.canReuseCredentialsFrom(old)) {
                credentialStore.deletePassword(id)
            }
        }
        result
    }

    private suspend fun createMatchTask(
        book: BookItem,
        libraryRootUriString: String,
        query: String,
        localPageCount: Int?
    ): Long {
        val now = System.currentTimeMillis()

        return matchTaskDao.insertTask(
            MatchTaskEntity(
                libraryRootUriString = libraryRootUriString,
                bookUriString = book.uriString,
                displayName = book.displayName,
                coverFilePath = book.coverFilePath,
                query = query,
                localPageCount = localPageCount,
                status = MatchTaskStatus.Pending,
                matchedGalleryId = null,
                candidateCount = 0,
                errorMessage = null,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun updateMatchTask(
        task: MatchTaskEntity
    ) {
        matchTaskDao.updateTask(task)
    }

    suspend fun startUnqueuedTask(book: BookItem, query: String): MatchTaskEntity? = db.withTransaction {
        val taskId = bookDao.enqueueIfUnmatched(
            book.uriString, book.sourceId, query, MatchTaskStatus.Running, null, System.currentTimeMillis()
        )
        if (taskId > 0) matchTaskDao.getTask(taskId) else null
    }

    suspend fun skipUnqueued(book: BookItem, query: String) {
        bookDao.enqueueIfUnmatched(
            book.uriString, book.sourceId, query, MatchTaskStatus.Skipped, SKIPPED_UNQUEUED, System.currentTimeMillis()
        )
    }

    suspend fun toggleTaskSkip(task: MatchTaskEntity) = matchTaskDao.toggleSkip(task)

    suspend fun getMatchTask(
        taskId: Long
    ): MatchTaskEntity? {
        return matchTaskDao.getTask(taskId)
    }

    suspend fun replaceCandidatesForTask(
        taskId: Long,
        candidates: List<HitomiBookMeta>,
        selectedGalleryId: String? = null
    ) = db.withTransaction {
        matchTaskDao.deleteCandidatesForTask(taskId)

        val entities = candidates.map { meta ->
            MatchCandidateEntity(
                taskId = taskId,
                galleryId = meta.id,
                title = meta.title,
                japaneseTitle = meta.japaneseTitle,
                language = meta.language,
                type = meta.type,
                date = meta.date,
                pageCount = meta.pageCount,
                selected = selectedGalleryId == meta.id
            )
        }

        if (entities.isNotEmpty()) {
            matchTaskDao.insertCandidates(entities)
        }
    }

    fun observeTagCountsForSourceIds(
        sourceIds: List<String>,
        mergeGenderTags: Boolean = false
    ): Flow<List<TagCountItem>> {
        if (!mergeGenderTags) {
            return combine(
                tagDao.observeTagCountsForSourceIds(sourceIds, sourceIds.size),
                bookDao.observeLanguageFacetCountsForSourceIds(sourceIds, sourceIds.size),
                bookDao.observeTypeFacetCountsForSourceIds(sourceIds, sourceIds.size)
            ) { tagCounts, languageCounts, typeCounts ->
                val normalTags = tagCounts.filterNot {
                    it.namespace == "language" || it.namespace == "type"
                }

                normalTags + languageCounts + typeCounts
            }
        }

        // 合并性别：用按名称去重的性别合并计数替换 male/female 逐键计数
        return combine(
            tagDao.observeTagCountsForSourceIds(sourceIds, sourceIds.size),
            bookDao.observeLanguageFacetCountsForSourceIds(sourceIds, sourceIds.size),
            bookDao.observeTypeFacetCountsForSourceIds(sourceIds, sourceIds.size),
            tagDao.observeGenderMergedTagCountsForSourceIds(sourceIds, sourceIds.size)
        ) { tagCounts, languageCounts, typeCounts, genderMerged ->
            val nonGenderTags = tagCounts.filterNot {
                it.namespace == "language" ||
                        it.namespace == "type" ||
                        it.namespace == "male" ||
                        it.namespace == "female"
            }

            nonGenderTags + genderMerged + languageCounts + typeCounts
        }
    }

    fun observeBook(uriString: String): Flow<BookItem?> =
        bookDao.observeByUri(uriString).map { it?.toBookItem() }

    fun observeTagsForBook(uriString: String): Flow<List<TagEntity>> {
        return tagDao.observeTagsForBook(uriString)
    }

    suspend fun getBookByUriString(
        uriString: String
    ): BookItem? {
        return bookDao.findByUri(uriString)?.toBookItem()
    }

    suspend fun scanSource(
        sourceId: String,
        remoteSettings: RemoteArchiveSettings = RemoteArchiveSettings(),
        onProgress: (ScanProgress) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val source = bookDao.getSource(sourceId)?.toLibrarySource() ?: error("目录来源不存在")
        val scanStartedAt = System.currentTimeMillis()
        val rootUriString = source.rootUriString
        val now = System.currentTimeMillis()
        val scannedUris = linkedSetOf<String>()
        val pendingBooks = mutableListOf<com.ice.hitomimanager.domain.scanner.ScannedBook>()
        var scanFailure: String? = null

        suspend fun flushPendingBooks() {
            if (pendingBooks.isEmpty()) return
            val batch = pendingBooks.toList()
            pendingBooks.clear()
            try {
                persistScannedBooks(
                    source = source,
                    rootUriString = rootUriString,
                    books = batch,
                    scannedUris = scannedUris,
                    scanStartedAt = scanStartedAt,
                    updatedAt = now
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                batch.forEach { book ->
                    try {
                        persistScannedBooks(
                            source = source,
                            rootUriString = rootUriString,
                            books = listOf(book),
                            scannedUris = scannedUris,
                            scanStartedAt = scanStartedAt,
                            updatedAt = now
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (scanFailure == null) scanFailure = "无法保存 ${book.displayName}：${error.message.orEmpty()}"
                    }
                }
            }
        }

        val onScannedBook: suspend (com.ice.hitomimanager.domain.scanner.ScannedBook) -> Unit = { scannedBook ->
            scannedUris += scannedBook.uriString
            pendingBooks += scannedBook
            if (pendingBooks.size >= SCAN_TX_CHUNK) flushPendingBooks()
        }
        val known = bookDao.getBooksForSource(source.id).associateBy { it.uriString }
        val folders = if (source.isRemote) {
            webDavClient.withScan(source) { client ->
                val sessions = ComicArchiveSessionFactory(context, client, remoteArchiveCache)
                WebDavArchiveScanner(client, sessions).scan(
                    source = source,
                    password = credentialStore.loadPassword(source.id),
                    known = known,
                    archiveSettings = remoteSettings,
                    onProgress = onProgress,
                    onDiscovered = { scannedUris.addAll(it) },
                    onDirectoryFailure = { scanFailure = it },
                    onBook = onScannedBook
                )
            }
        } else {
            scanner.scan(
                treeUri = rootUriString.toUri(),
                known = known,
                onProgress = onProgress,
                onDiscovered = { discoveredUris ->
                    scannedUris.clear()
                    scannedUris.addAll(discoveredUris)
                },
                onBook = onScannedBook
            )
        }
        coroutineContext.ensureActive()
        flushPendingBooks()
        coroutineContext.ensureActive()

        db.withTransaction {
            if (scanFailure == null) bookDao.deleteFoldersForSource(source.id)
            val folderEntities = folders.map { folder ->
                LibraryFolderEntity(
                    sourceId = source.id,
                    sourceName = source.name,
                    path = folder.path,
                    parentPath = folder.parentPath,
                    name = folder.name,
                    updatedAt = now
                )
            }
            if (folderEntities.isNotEmpty()) {
                bookDao.upsertFolders(folderEntities)
            }
            bookDao.upsertSource(
                source.copy(
                    updatedAt = now,
                    lastCompletedScanAt = if (scanFailure != null) {
                        source.lastCompletedScanAt
                    } else {
                        scanStartedAt
                    }
                ).toEntity()
            )
        }

        scanFailure?.let { error("扫描未完成，已保留上次记录。$it") }
        Unit
    }

    private suspend fun persistScannedBooks(
        source: LibrarySource,
        rootUriString: String,
        books: List<com.ice.hitomimanager.domain.scanner.ScannedBook>,
        scannedUris: Set<String>,
        scanStartedAt: Long,
        updatedAt: Long
    ) {
        db.withTransaction {
            books.forEach bookLoop@ { scanned ->
                val oldBySameUri = bookDao.findByUri(scanned.uriString)
                if (oldBySameUri != null) {
                    bookDao.upsert(
                        oldBySameUri.copy(
                            libraryRootUriString = rootUriString,
                            sourceId = source.id,
                            relativePath = scanned.relativePath,
                            parentPath = scanned.parentPath,
                            displayName = scanned.displayName,
                            fileSize = scanned.fileSize,
                            lastModified = scanned.lastModified,
                            coverFilePath = scanned.coverFilePath ?: oldBySameUri.coverFilePath,
                            localPageCount = scanned.localPageCount ?: oldBySameUri.localPageCount,
                            remoteEtag = scanned.remoteEtag ?: oldBySameUri.remoteEtag,
                            lastSeenAt = scanStartedAt,
                            updatedAt = updatedAt
                        )
                    )
                    return@bookLoop
                }

                val movedOld = bookDao.findReusableMovedBooks(
                    displayName = scanned.displayName,
                    fileSize = scanned.fileSize,
                    uriString = scanned.uriString,
                    scanningSourceId = source.id
                ).filterNot { it.uriString in scannedUris }
                    .singleOrNull()

                if (movedOld != null) {
                    val coverFilePath = scanned.coverFilePath ?: movedOld.coverFilePath
                    bookDao.migrateBookUri(
                        oldUriString = movedOld.uriString,
                        newUriString = scanned.uriString,
                        libraryRootUriString = rootUriString,
                        sourceId = source.id,
                        relativePath = scanned.relativePath,
                        parentPath = scanned.parentPath,
                        displayName = scanned.displayName,
                        fileSize = scanned.fileSize,
                        lastModified = scanned.lastModified,
                        coverFilePath = coverFilePath,
                        lastSeenAt = scanStartedAt,
                        updatedAt = updatedAt
                    )
                    tagDao.migrateBookUri(movedOld.uriString, scanned.uriString)
                    matchTaskDao.migrateBookUri(
                        oldUriString = movedOld.uriString,
                        newUriString = scanned.uriString,
                        libraryRootUriString = source.id,
                        displayName = scanned.displayName,
                        coverFilePath = coverFilePath,
                        updatedAt = updatedAt
                    )
                    bookDao.updateArchiveIndex(
                        uriString = scanned.uriString,
                        coverFilePath = coverFilePath,
                        localPageCount = scanned.localPageCount ?: movedOld.localPageCount,
                        remoteEtag = scanned.remoteEtag ?: movedOld.remoteEtag,
                        updatedAt = updatedAt
                    )
                    return@bookLoop
                }

                bookDao.upsert(
                    BookEntity(
                        displayName = scanned.displayName,
                        uriString = scanned.uriString,
                        libraryRootUriString = rootUriString,
                        sourceId = source.id,
                        relativePath = scanned.relativePath,
                        parentPath = scanned.parentPath,
                        fileSize = scanned.fileSize,
                        lastModified = scanned.lastModified,
                        coverFilePath = scanned.coverFilePath,
                        localPageCount = scanned.localPageCount,
                        remoteEtag = scanned.remoteEtag,
                        createdAt = updatedAt,
                        updatedAt = updatedAt,
                        lastSeenAt = scanStartedAt
                    )
                )
            }
        }
    }

    fun observeMatchTask(taskId: Long): Flow<MatchTaskEntity?> {
        return matchTaskDao.observeTask(taskId)
    }

    fun observeUnqueuedUnmatchedBooksForSourceIds(
        sourceIds: List<String>
    ): Flow<List<BookItem>> {
        return bookDao.observeUnqueuedUnmatchedBooksForSourceIds(sourceIds, sourceIds.size)
            .map { list ->
                list.map { it.toBookItem() }
            }
    }

    fun observeCandidatesForTask(taskId: Long): Flow<List<MatchCandidateEntity>> {
        return matchTaskDao.observeCandidatesForTask(taskId)
    }

    suspend fun bindManualMatch(
        book: BookItem,
        meta: HitomiBookMeta,
        sourceTaskId: Long?,
        query: String,
        localPageCount: Int?,
        candidates: List<HitomiBookMeta>
    ) = db.withTransaction {
        bindHitomiMeta(book.uriString, meta)
        val task = sourceTaskId?.let { matchTaskDao.getTask(it) }
            ?: matchTaskDao.getTasksByBookUri(book.uriString).firstOrNull()
            ?: matchTaskDao.getTask(createMatchTask(book, book.sourceId, query, localPageCount))
            ?: error("无法保存匹配任务")
        require(task.bookUriString == book.uriString) { "任务对应的文件已变更" }
        val options = candidates.ifEmpty { listOf(meta) }
        replaceCandidatesForTask(task.id, options, meta.id)
        matchTaskDao.updateTask(task.copy(
            query = query,
            localPageCount = localPageCount ?: task.localPageCount,
            status = MatchTaskStatus.AutoMatched,
            matchedGalleryId = meta.id,
            candidateCount = options.size,
            errorMessage = null,
            updatedAt = System.currentTimeMillis()
        ))
    }

    suspend fun confirmReview(task: MatchTaskEntity, meta: HitomiBookMeta) = db.withTransaction {
        bindHitomiMeta(task.bookUriString, meta)
        matchTaskDao.markSelectedCandidate(task.id, meta.id)
        matchTaskDao.updateTask(task.copy(
            status = MatchTaskStatus.AutoMatched,
            matchedGalleryId = meta.id,
            errorMessage = null,
            updatedAt = System.currentTimeMillis()
        ))
    }

    suspend fun markInterruptedMatchTasksAsFailed() {
        matchTaskDao.markTasksByStatuses(
            oldStatuses = listOf(
                MatchTaskStatus.Pending,
                MatchTaskStatus.Running
            ),
            newStatus = MatchTaskStatus.Failed,
            errorMessage = "应用关闭或进程被系统回收，任务已中断",
            updatedAt = System.currentTimeMillis()
        )
    }

    suspend fun bindHitomiMeta(
        uriString: String,
        meta: HitomiBookMeta,
        automatic: Boolean = false
    ) = db.withTransaction {
        val now = System.currentTimeMillis()
        val updated = bookDao.updateHitomiMeta(
            uriString = uriString,
            galleryId = meta.id,
            title = meta.title,
            japaneseTitle = meta.japaneseTitle,
            language = meta.language,
            type = meta.type,
            pageCount = meta.pageCount,
            matchStatus = if (automatic) "auto_matched" else "manual_matched",
            updatedAt = now
        )
        check(updated == 1) { "作品已移动或不存在，请刷新书库后重试" }

        val extraTags = buildList {
            meta.language?.takeIf { it.isNotBlank() }?.let { add("language" to it) }
            meta.type?.takeIf { it.isNotBlank() }?.let { add("type" to it) }
            meta.artists.forEach { add("artist" to it) }
            meta.groups.forEach { add("group" to it) }
            meta.series.forEach { add("series" to it) }
            meta.characters.forEach { add("character" to it) }
            meta.tags.forEach { add(it.namespace to it.name) }
        }.distinctBy { "${it.first}:${it.second}" }

        val tagEntities = extraTags.map { (namespace, name) ->
            TagEntity(
                key = makeTagKey(namespace, name),
                namespace = namespace,
                name = name
            )
        }

        val bookTags = tagEntities.map { tag ->
            BookTagEntity(
                bookUriString = uriString,
                tagKey = tag.key
            )
        }

        tagDao.deleteTagsForBook(uriString)

        if (tagEntities.isNotEmpty()) {
            tagDao.upsertTags(tagEntities)
            tagDao.insertBookTags(bookTags)
        }
    }

    suspend fun getNextNeedReviewTask(
        currentTaskId: Long,
        currentUpdatedAt: Long,
        sourceIds: List<String>
    ): MatchTaskEntity? {
        return matchTaskDao.getNextTaskByStatusAfterCursor(
            sourceIds = sourceIds,
            sourceCount = sourceIds.size,
            status = MatchTaskStatus.NeedReview,
            currentTaskId = currentTaskId,
            currentUpdatedAt = currentUpdatedAt
        ) ?: matchTaskDao.getFirstTaskByStatus(
            sourceIds = sourceIds,
            sourceCount = sourceIds.size,
            status = MatchTaskStatus.NeedReview,
            currentTaskId = currentTaskId
        )
    }

    suspend fun getMatchTasksByStatusesForSourceIds(
        sourceIds: List<String>,
        statuses: List<String>
    ): List<MatchTaskEntity> {
        return matchTaskDao.getTasksByStatusesForSourceIds(
            sourceIds = sourceIds,
            sourceCount = sourceIds.size,
            statuses = statuses
        )
    }

    suspend fun cleanupOrphanedRecords(
        sourceIds: List<String>
    ): CleanupResult = withContext(Dispatchers.IO) {
        db.withTransaction {
            val configuredSources = bookDao.getSources().map { it.toLibrarySource() }
            val configuredIds = configuredSources.map { it.id }
            val cleanupScope = resolveCleanupScope(configuredIds, sourceIds)
            val coversAllConfiguredSources = cleanupScope.coversAllConfiguredSources
            val targetSources = configuredSources.filter { it.id in cleanupScope.targetSourceIds }

            val mediaUris = buildList {
                targetSources.forEach { source ->
                    addAll(
                        bookDao.getBookUrisMissingFromLastScan(
                            sourceId = source.id,
                            lastCompletedScanAt = source.lastCompletedScanAt
                        )
                    )
                }
                if (coversAllConfiguredSources) {
                    addAll(
                        if (configuredIds.isEmpty()) {
                            bookDao.getAllBookUris()
                        } else {
                            bookDao.getBookUrisOutsideSourceIds(
                                sourceIds = configuredIds,
                                sourceCount = configuredIds.size
                            )
                        }
                    )
                }
            }.distinct()
            val deletedCount = deleteBookRecordsInTransaction(mediaUris)
            val deletedFolders = if (coversAllConfiguredSources) {
                if (configuredIds.isEmpty()) {
                    bookDao.clearFolders()
                } else {
                    bookDao.deleteFoldersOutsideSourceIds(
                        sourceIds = configuredIds,
                        sourceCount = configuredIds.size
                    )
                }
            } else {
                0
            }

            CleanupResult(
                mediaRecordsDeleted = deletedCount,
                folderRecordsDeleted = deletedFolders
            )
        }
    }

    private suspend fun deleteBookRecordsInTransaction(
        uriStrings: List<String>
    ): Int {
        uriStrings.chunked(300).forEach { chunk ->
            matchTaskDao.deleteCandidatesForBooks(chunk)
            matchTaskDao.deleteTasksForBooks(chunk)
            tagDao.deleteTagsForBooks(chunk)
            bookDao.deleteByUris(chunk)
        }
        return uriStrings.size
    }

    private fun LibraryFolderEntity.toNode(): LibraryFolderNode {
        return LibraryFolderNode(
            sourceId = sourceId,
            sourceName = sourceName,
            path = path,
            parentPath = parentPath,
            name = name
        )
    }

    private suspend fun localDisplayName(uri: Uri): String = withContext(Dispatchers.IO) {
        val name = try {
            DocumentFile.fromTreeUri(context, uri)?.name
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "本地目录"
    }

    private fun makeTagKey(
        namespace: String,
        name: String
    ): String {
        return "${namespace.lowercase()}:${name.lowercase()}"
    }

    private companion object {
        // 扫描入库时每个事务处理的书本数量
        private const val SCAN_TX_CHUNK = 200
    }
}
