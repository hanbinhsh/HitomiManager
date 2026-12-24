package com.ice.hitomimanager.data.local.dao

import androidx.room.Transaction
import com.ice.hitomimanager.data.model.MatchTaskStatus
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.ice.hitomimanager.data.local.entity.MatchCandidateEntity
import com.ice.hitomimanager.data.local.entity.MatchTaskEntity
import kotlinx.coroutines.flow.Flow

// Retain the original marker so old manual skips can still be undone.
internal const val SKIPPED_UNQUEUED = "用户从未匹配列表手动跳过"
private const val SKIPPED_REVIEW = "用户从需复核列表手动跳过"
private const val SKIPPED_FAILED = "用户从失败列表手动跳过"

private const val ACTIVE_TASK_BOOK_FILTER = """
AND EXISTS (
    SELECT 1
    FROM book AS active_book
    INNER JOIN library_source AS active_source ON active_source.id = active_book.sourceId
    WHERE active_book.uriString = match_task.bookUriString
      AND (
          active_source.lastCompletedScanAt IS NULL
          OR active_book.lastSeenAt >= active_source.lastCompletedScanAt
      )
)
"""

private const val TASK_WITH_CURRENT_BOOK = """
SELECT match_task.id, match_task.libraryRootUriString, match_task.bookUriString,
       match_task.displayName, match_task.`query`, match_task.status, match_task.matchedGalleryId,
       match_task.candidateCount, match_task.errorMessage, match_task.createdAt, match_task.updatedAt,
       COALESCE((SELECT NULLIF(coverFilePath, '') FROM book WHERE uriString = match_task.bookUriString),
                match_task.coverFilePath) AS coverFilePath,
       COALESCE((SELECT localPageCount FROM book WHERE uriString = match_task.bookUriString),
                match_task.localPageCount) AS localPageCount
FROM match_task
"""

data class MatchTaskStatusCount(
    val status: String,
    val count: Int
)

@Dao
interface MatchTaskDao {

    @Query(
        TASK_WITH_CURRENT_BOOK + """
    WHERE (:sourceCount = 0 OR libraryRootUriString IN (:sourceIds))
    """ + ACTIVE_TASK_BOOK_FILTER + """
    ORDER BY updatedAt DESC, id DESC
    """
    )
    fun observeTasksForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Flow<List<MatchTaskEntity>>

    @Query(
        TASK_WITH_CURRENT_BOOK + """
    WHERE (:sourceCount = 0 OR libraryRootUriString IN (:sourceIds))
    """ + ACTIVE_TASK_BOOK_FILTER + """
      AND status IN (:statuses)
    ORDER BY updatedAt DESC, id DESC
    """
    )
    fun observeTasksByStatusesForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int,
        statuses: List<String>
    ): Flow<List<MatchTaskEntity>>

    @Query(
        """
    SELECT status, COUNT(*) AS count
    FROM match_task
    WHERE (:sourceCount = 0 OR libraryRootUriString IN (:sourceIds))
    """ + ACTIVE_TASK_BOOK_FILTER + """
    GROUP BY status
    """
    )
    fun observeStatusCountsForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int
    ): Flow<List<MatchTaskStatusCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: MatchTaskEntity): Long

    @Update
    suspend fun updateTask(task: MatchTaskEntity)

    @Query(TASK_WITH_CURRENT_BOOK + " WHERE id = :taskId LIMIT 1")
    suspend fun getTask(taskId: Long): MatchTaskEntity?

    @Transaction
    suspend fun toggleSkip(expected: MatchTaskEntity) {
        val task = getTask(expected.id) ?: return
        if (task.status != expected.status || task.updatedAt != expected.updatedAt) return
        val now = System.currentTimeMillis()
        val reason = task.errorMessage.orEmpty()
        when (task.status) {
            MatchTaskStatus.Failed, MatchTaskStatus.NeedReview -> {
                val marker = if (task.status == MatchTaskStatus.NeedReview) SKIPPED_REVIEW else SKIPPED_FAILED
                updateTask(task.copy(
                    status = MatchTaskStatus.Skipped,
                    errorMessage = if (reason.isBlank()) marker else "$marker\n$reason",
                    updatedAt = now
                ))
            }
            MatchTaskStatus.Skipped -> {
                if (reason == SKIPPED_UNQUEUED && task.candidateCount == 0 && task.matchedGalleryId == null) {
                    deleteCandidatesForTask(task.id)
                    deleteTask(task.id)
                    return
                }
                val marker = reason.substringBefore('\n')
                val review = marker == SKIPPED_REVIEW ||
                    (marker == "用户手动标记跳过" && task.candidateCount > 0)
                updateTask(task.copy(
                    status = if (review) MatchTaskStatus.NeedReview else MatchTaskStatus.Failed,
                    errorMessage = if (marker == SKIPPED_REVIEW || marker == SKIPPED_FAILED) {
                        reason.substringAfter('\n', "").ifEmpty { null }
                    } else "已取消跳过",
                    updatedAt = now
                ))
            }
        }
    }

    @Query("DELETE FROM match_task WHERE id = :taskId")
    suspend fun deleteTask(taskId: Long)

    @Query("DELETE FROM match_candidate WHERE taskId = :taskId")
    suspend fun deleteCandidatesForTask(taskId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCandidates(candidates: List<MatchCandidateEntity>)

    @Query("SELECT * FROM match_candidate WHERE taskId = :taskId ORDER BY id ASC")
    fun observeCandidatesForTask(taskId: Long): Flow<List<MatchCandidateEntity>>

    @Query(TASK_WITH_CURRENT_BOOK + " WHERE id = :taskId LIMIT 1")
    fun observeTask(taskId: Long): Flow<MatchTaskEntity?>

    @Query("UPDATE match_candidate SET selected = (galleryId = :galleryId) WHERE taskId = :taskId")
    suspend fun markSelectedCandidate(
        taskId: Long,
        galleryId: String
    )

    @Query(
        TASK_WITH_CURRENT_BOOK + """
    WHERE (:sourceCount = 0 OR libraryRootUriString IN (:sourceIds))
    """ + ACTIVE_TASK_BOOK_FILTER + """
      AND status IN (:statuses)
    ORDER BY updatedAt DESC, id DESC
    """
    )
    suspend fun getTasksByStatusesForSourceIds(
        sourceIds: List<String>,
        sourceCount: Int,
        statuses: List<String>
    ): List<MatchTaskEntity>

    @Query(
        TASK_WITH_CURRENT_BOOK + """
    WHERE (:sourceCount = 0 OR libraryRootUriString IN (:sourceIds))
    """ + ACTIVE_TASK_BOOK_FILTER + """
      AND status = :status
      AND (
          updatedAt < :currentUpdatedAt
          OR (updatedAt = :currentUpdatedAt AND id < :currentTaskId)
      )
    ORDER BY updatedAt DESC, id DESC
    LIMIT 1
    """
    )
    suspend fun getNextTaskByStatusAfterCursor(
        sourceIds: List<String>,
        sourceCount: Int,
        status: String,
        currentTaskId: Long,
        currentUpdatedAt: Long
    ): MatchTaskEntity?

    @Query(
        TASK_WITH_CURRENT_BOOK + """
    WHERE (:sourceCount = 0 OR libraryRootUriString IN (:sourceIds))
    """ + ACTIVE_TASK_BOOK_FILTER + """
      AND status = :status
      AND id != :currentTaskId
    ORDER BY updatedAt DESC, id DESC
    LIMIT 1
    """
    )
    suspend fun getFirstTaskByStatus(
        sourceIds: List<String>,
        sourceCount: Int,
        status: String,
        currentTaskId: Long
    ): MatchTaskEntity?

    @Query(
        TASK_WITH_CURRENT_BOOK + """
    WHERE bookUriString = :bookUriString
    ORDER BY updatedAt DESC, id DESC
    """
    )
    suspend fun getTasksByBookUri(
        bookUriString: String
    ): List<MatchTaskEntity>

    @Query(
        """
    UPDATE match_task
    SET
        status = :newStatus,
        errorMessage = :errorMessage,
        updatedAt = :updatedAt
    WHERE status IN (:oldStatuses)
    """
    )
    suspend fun markTasksByStatuses(
        oldStatuses: List<String>,
        newStatus: String,
        errorMessage: String,
        updatedAt: Long
    )

    @Query(
        """
    UPDATE match_task
    SET
        bookUriString = :newUriString,
        libraryRootUriString = :libraryRootUriString,
        displayName = :displayName,
        coverFilePath = COALESCE(:coverFilePath, coverFilePath),
        updatedAt = :updatedAt
    WHERE bookUriString = :oldUriString
    """
    )
    suspend fun migrateBookUri(
        oldUriString: String,
        newUriString: String,
        libraryRootUriString: String,
        displayName: String,
        coverFilePath: String?,
        updatedAt: Long
    )

    @Query("DELETE FROM match_candidate WHERE taskId IN (SELECT id FROM match_task WHERE bookUriString IN (:bookUriStrings))")
    suspend fun deleteCandidatesForBooks(bookUriStrings: List<String>)

    @Query("DELETE FROM match_task WHERE bookUriString IN (:bookUriStrings)")
    suspend fun deleteTasksForBooks(bookUriStrings: List<String>)
}
