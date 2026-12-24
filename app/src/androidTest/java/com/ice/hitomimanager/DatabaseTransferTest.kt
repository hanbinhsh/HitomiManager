package com.ice.hitomimanager

import com.ice.hitomimanager.data.local.dao.SKIPPED_UNQUEUED
import androidx.paging.PagingSource
import com.ice.hitomimanager.data.local.entity.TagEntity
import com.ice.hitomimanager.data.local.entity.BookTagEntity
import com.ice.hitomimanager.data.local.entity.MatchTaskEntity
import com.ice.hitomimanager.data.local.entity.MatchCandidateEntity
import com.ice.hitomimanager.data.model.MatchTaskStatus
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ice.hitomimanager.data.local.AppDatabase
import com.ice.hitomimanager.data.local.DatabaseTransfer
import com.ice.hitomimanager.data.local.entity.BookEntity
import com.ice.hitomimanager.data.local.entity.LibraryFolderEntity
import com.ice.hitomimanager.data.local.entity.LibrarySourceEntity
import com.ice.hitomimanager.data.model.AWAITING_RESCAN
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DatabaseTransferTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "test-transfer-${UUID.randomUUID()}.db"
    private val file = File(context.cacheDir, dbName)
    private val uri = Uri.fromFile(file)
    private var db = AppDatabase.openNamed(context, dbName)
    private val transfer = DatabaseTransfer(context, dbName)
    private val sources get() = db.bookDao()
    private val media get() = db.bookDao()

    @After
    fun cleanup() {
        db.close()
        context.deleteDatabase(dbName)
        file.delete()
    }

    private suspend fun seed() {
        sources.upsertSource(LibrarySourceEntity(
            id = "A", name = "saved", type = "LocalSaf", rootUriString = "A",
            webDavBaseUrl = null, webDavRootPath = null, webDavUsername = null,
            webDavAllowInsecureTls = false, remoteIndexMode = "Full",
            connectTimeoutSeconds = 15, readTimeoutSeconds = 30,
            createdAt = 5L, updatedAt = 5L, lastCompletedScanAt = 5L
        ))
        sources.upsertFolders(listOf(LibraryFolderEntity("A", "saved", "dir", null, "dir", 5L)))
        val row = BookEntity(
            uriString = "item", displayName = "fixture", libraryRootUriString = "A",
            parentPath = "dir", relativePath = "dir/fixture", fileSize = 500, lastModified = 1L,
            coverFilePath = "cover", title = "record", createdAt = 5L, updatedAt = 5L, lastSeenAt = 5L,
            sourceGalleryId = "123", pageCount = 5, localPageCount = 5
        )
        media.upsert(row)
        transfer.exportTo(uri, db)
        sources.upsertSource(sources.getSources().single().copy(name = "current"))
    }

    private suspend fun restore(failFirstOpen: Boolean = false) {
        var first = true
        transfer.importFrom(uri, db, close = { db.close() }, reopen = {
            if (first && failFirstOpen) {
                first = false
                error("simulated reopen failure")
            }
            AppDatabase.openNamed(context, dbName).also { db = it }
        })
    }

    private suspend fun visibleCount(): Int =
        media.observeBookCountByFiltersForSourceIds(listOf("A"), 1, emptyList(), 0, "").first()

    private suspend fun assertOriginal() {
        assertEquals("current", sources.observeSources().first().single().name)
        assertEquals(1, visibleCount())
        assertEquals("cover", media.findByUri("item")?.coverFilePath)
    }

    private suspend fun <T : Any> firstPage(source: PagingSource<Int, T>): List<T> {
        val result = source.load(PagingSource.LoadParams.Refresh(null, 30, false))
        return (result as PagingSource.LoadResult.Page).data
    }

    @Test
    fun enqueueOnceAndUndoSkipForTheOriginalQueue() = runBlocking {
        seed()
        val tasks = db.matchTaskDao()
        val fresh = requireNotNull(media.findByUri("item")).copy(
            id = 0L, sourceGalleryId = null, uriString = "fresh"
        )
        media.upsert(fresh)
        suspend fun skip(uri: String, source: String = "A") = media.enqueueIfUnmatched(
            uri, source, "fixture", MatchTaskStatus.Skipped, SKIPPED_UNQUEUED, 12L
        )
        assertEquals(-1L, skip("item"))
        assertEquals(-1L, skip("fresh", "wrong"))
        val skippedId = skip("fresh")
        assertTrue(skippedId > 0)
        assertEquals(-1L, skip("fresh"))
        val skipped = tasks.observeTasksForSourceIds(listOf("A"), 1).first().single()
        assertEquals(MatchTaskStatus.Skipped, skipped.status)
        assertEquals(5, skipped.localPageCount)
        tasks.toggleSkip(skipped)
        assertTrue(tasks.getTask(skippedId) == null)

        val taskId = media.enqueueIfUnmatched("fresh", "A", "fixture", MatchTaskStatus.Running, null, 14L)
        assertTrue(taskId > 0)
        val task = requireNotNull(tasks.getTask(taskId))
        db.matchTaskDao().insertCandidates(listOf(MatchCandidateEntity(
            taskId = taskId, title = "candidate", galleryId = "123", japaneseTitle = null,
            language = null, type = null, date = null, pageCount = 5
        )))
        for (status in listOf(MatchTaskStatus.Failed, MatchTaskStatus.NeedReview)) {
            val prior = task.copy(status = status, candidateCount = 1, errorMessage = "original\ndiagnostic")
            tasks.updateTask(prior)
            tasks.toggleSkip(prior)
            val current = requireNotNull(tasks.getTask(taskId))
            assertEquals(MatchTaskStatus.Skipped, current.status)
            tasks.toggleSkip(current)
            val restored = requireNotNull(tasks.getTask(taskId))
            assertEquals(status, restored.status)
            assertEquals(prior.errorMessage, restored.errorMessage)
            assertEquals("candidate", tasks.observeCandidatesForTask(taskId).first().single().title)
            val success = restored.copy(status = MatchTaskStatus.AutoMatched)
            tasks.updateTask(success)
            tasks.toggleSkip(current)
            tasks.toggleSkip(success)
            assertEquals(success, tasks.getTask(taskId))
        }
    }

    @Test
    fun renameAndImportBoundaryDoNotActivateOldFoldersOrTasks() = runBlocking {
        seed()
        sources.updateFolderSourceName("A", "renamed")
        assertEquals("renamed", sources.observeChildFolders("A", "").first().single().sourceName)
        val fresh = requireNotNull(media.findByUri("item")).copy(
            id = 0L, sourceGalleryId = null, uriString = "fresh"
        )
        media.upsert(fresh)
        sources.markAllSourcesAwaitingRescan(AWAITING_RESCAN, 20L)
        assertTrue(sources.observeChildFolders("A", "").first().isEmpty())
        assertTrue(media.getLocalBookUris().isEmpty())
        assertEquals(-1L, media.enqueueIfUnmatched("fresh", "A", "fixture", MatchTaskStatus.Running, null, 21L))
        assertTrue(media.findByUri("fresh") != null)
    }

    @Test
    fun directoryAndPagingUseDisplayedValuesAndSearchTreatsWildcardsLiterally() = runBlocking {
        seed()
        val base = requireNotNull(media.findByUri("item")).copy(id = 0L)
        val rows = listOf(
            base.copy(uriString = "short", displayName = "100%_A", localPageCount = 2, pageCount = 200),
            base.copy(uriString = "long", displayName = "100-BA", localPageCount = null, pageCount = 8),
            base.copy(uriString = "unknown", displayName = "Other", localPageCount = null, pageCount = null)
        )
        rows.forEach { media.upsert(it) }
        val scope = listOf("A")
        val sort = "PageCountAsc"
        val expected = listOf("short", "item", "long", "unknown")
        val listed = media.observeBooksInFolder("A", "dir", sort).first()
        assertEquals(expected, listed.map { it.uriString })
        fun page(query: String) = media.pagingBooksForSourceIds(scope, 1, emptyList(), 0, query, sort)
        assertEquals(expected, firstPage(page("")).map { it.uriString })
        for (query in listOf("%", "_", "%_a")) {
            val count = media.observeBookCountByFiltersForSourceIds(scope, 1, emptyList(), 0, query).first()
            assertEquals(1, count)
            assertEquals("short", firstPage(page(query)).single().uriString)
        }
    }

    @Test
    fun moveLookupDoesNotStealCopiesFromOtherActiveSources() = runBlocking {
        seed()
        suspend fun lookup(id: String) =
            media.findReusableMovedBooks("fixture", 500L, "new", id).map { it.uriString }
        assertEquals(listOf("item"), lookup("A"))
        assertTrue(lookup("B").isEmpty())
        sources.upsertSource(sources.getSources().single().copy(lastCompletedScanAt = 6L))
        assertEquals(listOf("item"), lookup("B"))
        restore()
        assertEquals(listOf("item"), lookup("B"))
    }

    @Test
    fun exportedRowsAreHiddenButKeptUntilNextScan() = runBlocking {
        seed()
        restore()
        val restored = sources.observeSources().first().single()
        assertEquals("saved", restored.name)
        assertEquals(AWAITING_RESCAN, restored.lastCompletedScanAt)
        assertEquals(0, visibleCount())
        assertTrue(sources.observeChildFolders("A", "").first().isEmpty())
        assertTrue(media.getBookUrisMissingFromLastScan("A", restored.lastCompletedScanAt).isEmpty())
        val row = requireNotNull(media.findByUri("item"))
        assertEquals("123", row.sourceGalleryId)
        assertEquals("record", row.title)
        assertEquals("cover", row.coverFilePath)
        sources.upsertSource(restored.copy(lastCompletedScanAt = 5L))
        assertEquals(1, visibleCount())
        assertEquals("dir", sources.observeChildFolders("A", "").first().single().name)
        assertEquals(listOf("item"), media.getBookUrisMissingFromLastScan("A", 6L))
    }

    @Test
    fun backupRetainsRelationsAndUsesCurrentCoverOnRescan() = runBlocking {
        seed()
        val tags = db.tagDao()
        tags.upsertTags(listOf(TagEntity("tag:a", "tag", "a"), TagEntity("tag:b", "tag", "b")))
        tags.insertBookTags(listOf(BookTagEntity("item", "tag:a")))
        val taskId = db.matchTaskDao().insertTask(MatchTaskEntity(
            bookUriString = "item", libraryRootUriString = "A", displayName = "fixture",
            coverFilePath = "stale", query = "fixture", status = MatchTaskStatus.NeedReview,
            localPageCount = 5, matchedGalleryId = null,
            candidateCount = 1, errorMessage = null, createdAt = 5L, updatedAt = 5L
        ))
        db.matchTaskDao().insertCandidates(listOf(MatchCandidateEntity(
            taskId = taskId, title = "candidate", galleryId = "123", japaneseTitle = null,
            language = null, type = null, date = null, pageCount = 5
        )))
        transfer.exportTo(uri, db)
        restore()
        val tasks = db.matchTaskDao()
        assertTrue(tasks.observeTasksForSourceIds(listOf("A"), 1).first().isEmpty())
        val restored = sources.observeSources().first().single()
        sources.upsertSource(restored.copy(lastCompletedScanAt = 5L))
        val task = tasks.observeTasksForSourceIds(listOf("A"), 1).first().single()
        assertEquals(taskId, task.id)
        assertEquals("cover", task.coverFilePath)
        assertEquals("candidate", tasks.observeCandidatesForTask(taskId).first().single().title)
        val currentTags = db.tagDao().observeTagsForBook("item").first()
        assertEquals(listOf("tag:a"), currentTags.map { it.key })
    }

    @Test
    fun invalidBackupDoesNotCloseOriginal() = runBlocking {
        seed()
        file.writeText("not a database")
        assertTrue(runCatching { restore() }.isFailure)
        assertOriginal()
    }

    @Test
    fun invalidRoomSchemaCannotReplaceOriginal() = runBlocking {
        seed()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE library_folder")
        }
        assertTrue(runCatching { restore() }.isFailure)
        assertOriginal()
    }

    @Test
    fun newerVersionCannotReplaceOriginal() = runBlocking {
        seed()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.version = AppDatabase.VERSION + 1
        }
        assertTrue(runCatching { restore() }.isFailure)
        assertOriginal()
    }

    @Test
    fun failedReopenRollsBackAndReconnects() = runBlocking {
        seed()
        val error = runCatching { restore(failFirstOpen = true) }.exceptionOrNull()
        assertEquals("simulated reopen failure", error?.message)
        assertOriginal()
    }
}
