package com.ice.hitomimanager.data.local.dao

import com.ice.hitomimanager.data.model.AWAITING_RESCAN
import com.ice.hitomimanager.domain.scanner.KnownBook
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import androidx.paging.PagingSource
import com.ice.hitomimanager.data.local.entity.BookEntity
import com.ice.hitomimanager.data.local.entity.LibraryFolderEntity
import com.ice.hitomimanager.data.local.entity.LibrarySourceEntity
import com.ice.hitomimanager.data.model.TagCountItem
import kotlinx.coroutines.flow.Flow

private const val ACTIVE_BOOK_FILTER = """
AND EXISTS (
    SELECT 1 FROM library_source AS active_source
    WHERE active_source.id = b.sourceId
      AND (
          active_source.lastCompletedScanAt IS NULL
          OR b.lastSeenAt >= active_source.lastCompletedScanAt
      )
)
"""

private const val SCOPED_BOOKS = """
FROM book AS b
WHERE (:sourceCount = 0 OR b.sourceId IN (:sourceIds))
$ACTIVE_BOOK_FILTER
"""

private const val FILTERED_BOOKS = """
$SCOPED_BOOKS
AND (
  :query = ''
  OR INSTR(LOWER(b.displayName), LOWER(:query)) > 0
  OR INSTR(LOWER(b.title), LOWER(:query)) > 0
  OR INSTR(LOWER(b.japaneseTitle), LOWER(:query)) > 0
  OR INSTR(LOWER(b.sourceGalleryId), LOWER(:query)) > 0
)
AND (
  :tagCount = 0
  OR b.uriString IN (
    SELECT effective_tags.bookUriString
    FROM (
      SELECT bt.bookUriString AS bookUriString, LOWER(bt.tagKey) AS tagKey
      FROM book_tag bt
      UNION ALL
      SELECT book.uriString, 'language:' || LOWER(book.language)
      FROM book
      WHERE book.language IS NOT NULL AND book.language != ''
      UNION ALL
      SELECT book.uriString, 'type:' || LOWER(book.type)
      FROM book
      WHERE book.type IS NOT NULL AND book.type != ''
      UNION ALL
      SELECT bt.bookUriString, 'gender:' || SUBSTR(LOWER(bt.tagKey), INSTR(bt.tagKey, ':') + 1)
      FROM book_tag bt
      WHERE LOWER(bt.tagKey) LIKE 'male:%' OR LOWER(bt.tagKey) LIKE 'female:%'
    ) AS effective_tags
    WHERE effective_tags.tagKey IN (:tagKeys)
    GROUP BY effective_tags.bookUriString
    HAVING COUNT(DISTINCT effective_tags.tagKey) = :tagCount
  )
)
"""

private const val BOOK_PAGES = "COALESCE(NULLIF(b.localPageCount, 0), b.pageCount)"
private const val BOOK_ORDER = """
ORDER BY
  CASE WHEN :sortMode = 'NameDesc' THEN b.displayName END COLLATE NOCASE DESC,
  CASE WHEN :sortMode = 'FileTimeDesc' THEN b.lastModified END DESC,
  CASE WHEN :sortMode = 'FileTimeAsc' THEN b.lastModified END ASC,
  CASE WHEN :sortMode IN ('PageCountAsc', 'PageCountDesc') AND $BOOK_PAGES IS NULL THEN 1 ELSE 0 END,
  CASE WHEN :sortMode = 'PageCountDesc' THEN $BOOK_PAGES END DESC,
  CASE WHEN :sortMode = 'PageCountAsc' THEN $BOOK_PAGES END ASC,
  b.displayName COLLATE NOCASE, b.uriString
"""

private const val UNQUEUED_BOOK_FILTER = """
AND (b.sourceGalleryId IS NULL OR b.sourceGalleryId = '')
AND NOT EXISTS (SELECT 1 FROM match_task WHERE match_task.bookUriString = b.uriString)
"""
private const val UNQUEUED_BOOKS = "$SCOPED_BOOKS $UNQUEUED_BOOK_FILTER"
private const val UNQUEUED_BOOK_LIST = "SELECT b.* $UNQUEUED_BOOKS ORDER BY b.displayName COLLATE NOCASE, b.uriString"

@Dao
interface BookDao {

    @Query("SELECT * FROM library_source")
    fun observeSources(): Flow<List<LibrarySourceEntity>>

    @Query("SELECT * FROM library_source")
    suspend fun getSources(): List<LibrarySourceEntity>

    @Query("SELECT * FROM library_source WHERE id = :sourceId LIMIT 1")
    suspend fun getSource(sourceId: String): LibrarySourceEntity?

    @Query("SELECT * FROM library_source WHERE rootUriString = :rootUriString LIMIT 1")
    suspend fun getSourceByRoot(rootUriString: String): LibrarySourceEntity?

    @Upsert
    suspend fun upsertSource(source: LibrarySourceEntity)

    @Query("UPDATE library_source SET lastCompletedScanAt = :scanBoundary, updatedAt = :updatedAt")
    suspend fun markAllSourcesAwaitingRescan(scanBoundary: Long, updatedAt: Long)

    @Query("DELETE FROM library_source WHERE id = :sourceId")
    suspend fun deleteSource(sourceId: String)

    @Query("UPDATE library_folder SET sourceName = :name WHERE sourceId = :sourceId AND sourceName != :name")
    suspend fun updateFolderSourceName(sourceId: String, name: String)

    @Query(
        """
        SELECT folder.* FROM library_folder AS folder
        WHERE folder.sourceId = :sourceId
          AND COALESCE(folder.parentPath, '') = :parentPath
          AND EXISTS (
              SELECT 1 FROM library_source AS active_source
              WHERE active_source.id = folder.sourceId
                AND (
                    active_source.lastCompletedScanAt IS NULL
                    OR folder.updatedAt >= active_source.lastCompletedScanAt
                )
          )
          AND EXISTS (
              SELECT 1 FROM book AS active_book
              INNER JOIN library_source AS book_source ON book_source.id = active_book.sourceId
              WHERE active_book.sourceId = folder.sourceId
                AND (
                    active_book.parentPath = folder.path
                    OR active_book.relativePath LIKE folder.path || '/%'
                )
                AND (
                    book_source.lastCompletedScanAt IS NULL
                    OR active_book.lastSeenAt >= book_source.lastCompletedScanAt
                )
          )
            """
    )
    fun observeChildFolders(sourceId: String, parentPath: String): Flow<List<LibraryFolderEntity>>

    @Query("DELETE FROM library_folder WHERE sourceId = :sourceId")
    suspend fun deleteFoldersForSource(sourceId: String)

    @Upsert
    suspend fun upsertFolders(folders: List<LibraryFolderEntity>)

    @Query("DELETE FROM library_folder")
    suspend fun clearFolders(): Int

    @Query(
        """
        DELETE FROM library_folder
        WHERE :sourceCount > 0
          AND sourceId NOT IN (:sourceIds)
        """
    )
    suspend fun deleteFoldersOutsideSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Int

    @Query("SELECT b.* $FILTERED_BOOKS $BOOK_ORDER")
    fun pagingBooksForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int,
        tagKeys: List<String>,
        tagCount: Int,
        query: String,
        sortMode: String
    ): PagingSource<Int, BookEntity>

    @Query("SELECT COUNT(*) $FILTERED_BOOKS")
    fun observeBookCountByFiltersForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int,
        tagKeys: List<String>,
        tagCount: Int,
        query: String
    ): Flow<Int>

    @Query(
        """
    SELECT
        'language:' || lower(b.language) AS tagKey,
        'language' AS namespace,
        b.language AS name,
        NULL AS translatedName,
        COUNT(*) AS bookCount
    FROM book AS b
    WHERE (:sourceCount = 0 OR b.sourceId IN (:sourceIds))
    """ + ACTIVE_BOOK_FILTER + """
      AND b.language IS NOT NULL
      AND b.language != ''
    GROUP BY lower(b.language), b.language
    """
    )
    fun observeLanguageFacetCountsForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Flow<List<TagCountItem>>

    @Query(
        """
    SELECT
        'type:' || lower(b.type) AS tagKey,
        'type' AS namespace,
        b.type AS name,
        NULL AS translatedName,
        COUNT(*) AS bookCount
    FROM book AS b
    WHERE (:sourceCount = 0 OR b.sourceId IN (:sourceIds))
    """ + ACTIVE_BOOK_FILTER + """
      AND b.type IS NOT NULL
      AND b.type != ''
    GROUP BY lower(b.type), b.type
    """
    )
    fun observeTypeFacetCountsForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Flow<List<TagCountItem>>

    @Query("SELECT * FROM book WHERE uriString = :uriString LIMIT 1")
    suspend fun findByUri(uriString: String): BookEntity?

    @Query("SELECT * FROM book WHERE uriString = :uriString LIMIT 1")
    fun observeByUri(uriString: String): Flow<BookEntity?>

    @Upsert
    suspend fun upsert(book: BookEntity)

    @Query(
        """
    UPDATE book
    SET
        source = 'hitomi',
        sourceGalleryId = :galleryId,
        title = :title,
        japaneseTitle = :japaneseTitle,
        language = :language,
        type = :type,
        pageCount = :pageCount,
        matchStatus = :matchStatus,
        updatedAt = :updatedAt
    WHERE uriString = :uriString
    """
    )
    suspend fun updateHitomiMeta(
        uriString: String,
        galleryId: String,
        title: String?,
        japaneseTitle: String?,
        language: String?,
        type: String?,
        pageCount: Int?,
        matchStatus: String,
        updatedAt: Long
    ): Int

    // The batch snapshot or a second tap can outlive the unqueued row.
    @Query("""
        INSERT INTO match_task (
            libraryRootUriString, bookUriString, displayName, coverFilePath, `query`, localPageCount,
            status, candidateCount, errorMessage, createdAt, updatedAt
        )
        SELECT b.sourceId, b.uriString, b.displayName, b.coverFilePath, :query, b.localPageCount,
               :status, 0, :message, :now, :now
        FROM book AS b
        WHERE b.uriString = :uri AND b.sourceId = :sourceId
        $ACTIVE_BOOK_FILTER
        $UNQUEUED_BOOK_FILTER
    """)
    suspend fun enqueueIfUnmatched(
        uri: String, sourceId: String, query: String, status: String, message: String?, now: Long
    ): Long

    @Query(UNQUEUED_BOOK_LIST)
    suspend fun getUnmatchedBooksForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): List<BookEntity>

    @Query(UNQUEUED_BOOK_LIST)
    fun observeUnqueuedUnmatchedBooksForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Flow<List<BookEntity>>

    @Query("SELECT COUNT(*) $UNQUEUED_BOOKS")
    fun observeUnqueuedUnmatchedBookCountForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Flow<Int>

    @Query("""
        SELECT b.* FROM book AS b
        WHERE b.sourceId = :sourceId AND COALESCE(b.parentPath, '') = :parentPath
        $ACTIVE_BOOK_FILTER
        $BOOK_ORDER
    """)
    fun observeBooksInFolder(
        sourceId: String,
        parentPath: String,
        sortMode: String
    ): Flow<List<BookEntity>>

    @Query(
        """
    SELECT uriString
    FROM book
    WHERE sourceId = :sourceId
      AND :lastCompletedScanAt IS NOT NULL
        AND :lastCompletedScanAt != $AWAITING_RESCAN
      AND (lastSeenAt IS NULL OR lastSeenAt < :lastCompletedScanAt)
    """
    )
    suspend fun getBookUrisMissingFromLastScan(
        sourceId: String,
        lastCompletedScanAt: Long?
    ): List<String>

    @Query(
        """
    SELECT uriString
    FROM book
    WHERE :sourceCount > 0
      AND sourceId NOT IN (:sourceIds)
    """
    )
    suspend fun getBookUrisOutsideSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): List<String>

    @Query("SELECT uriString FROM book")
    suspend fun getAllBookUris(): List<String>

    @Query(
        """
        SELECT b.uriString FROM book b
        INNER JOIN library_source s ON s.id = b.sourceId
        WHERE s.type = 'LocalSaf'
          AND (s.lastCompletedScanAt IS NULL OR b.lastSeenAt >= s.lastCompletedScanAt)
        """
    )
    suspend fun getLocalBookUris(): List<String>

    @Query("""
        SELECT uriString, fileSize, lastModified, coverFilePath, localPageCount, remoteEtag
        FROM book WHERE sourceId = :sourceId
    """)
    suspend fun getBooksForSource(sourceId: String): List<KnownBook>

    @Query(
        """
        UPDATE book
        SET coverFilePath = COALESCE(:coverFilePath, coverFilePath),
            localPageCount = COALESCE(:localPageCount, localPageCount),
            remoteEtag = COALESCE(:remoteEtag, remoteEtag),
            updatedAt = :updatedAt
        WHERE uriString = :uriString
        """
    )
    suspend fun updateArchiveIndex(
        uriString: String,
        coverFilePath: String?,
        localPageCount: Int?,
        remoteEtag: String?,
        updatedAt: Long
    )

    @Query("UPDATE book SET lastSeenAt = NULL WHERE uriString = :uriString")
    suspend fun markBookUnavailable(uriString: String)

    @Query("UPDATE book SET lastSeenAt = NULL WHERE uriString IN (:uriStrings)")
    suspend fun markBooksUnavailable(uriStrings: List<String>)

    @Query("DELETE FROM book WHERE uriString IN (:uriStrings)")
    suspend fun deleteByUris(uriStrings: List<String>)

    @Query(
        """
    SELECT *
    FROM book
    WHERE displayName = :displayName
      AND fileSize = :fileSize
      AND uriString != :uriString AND :fileSize > 0
      AND (sourceId = :scanningSourceId OR NOT EXISTS (
          SELECT 1 FROM library_source AS s
          WHERE s.id = book.sourceId
            AND (s.lastCompletedScanAt IS NULL OR book.lastSeenAt >= s.lastCompletedScanAt)
      ))
    """
    )
    suspend fun findReusableMovedBooks(
        displayName: String,
        fileSize: Long,
        uriString: String,
        scanningSourceId: String
    ): List<BookEntity>

    @Query(
        """
    UPDATE book
    SET
        uriString = :newUriString,
        libraryRootUriString = :libraryRootUriString,
        sourceId = :sourceId,
        relativePath = :relativePath,
        parentPath = :parentPath,
        displayName = :displayName,
        fileSize = :fileSize,
        lastModified = :lastModified,
        coverFilePath = COALESCE(:coverFilePath, coverFilePath),
        lastSeenAt = :lastSeenAt,
        updatedAt = :updatedAt
    WHERE uriString = :oldUriString
    """
    )
    suspend fun migrateBookUri(
        oldUriString: String,
        newUriString: String,
        libraryRootUriString: String,
        sourceId: String,
        relativePath: String?,
        parentPath: String?,
        displayName: String,
        fileSize: Long,
        lastModified: Long,
        coverFilePath: String?,
        lastSeenAt: Long,
        updatedAt: Long
    )
}
