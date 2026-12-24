package com.ice.hitomimanager.data.model

// Imported entries are hidden until their source has completed a successful scan.
internal const val AWAITING_RESCAN = Long.MAX_VALUE

data class DatabaseImportResult(
    val importedBytes: Long,
    val databaseVersion: Int
)

data class CleanupResult(
    val mediaRecordsDeleted: Int,
    val folderRecordsDeleted: Int
) {
    val totalRecordsDeleted: Int
        get() = mediaRecordsDeleted + folderRecordsDeleted
}
