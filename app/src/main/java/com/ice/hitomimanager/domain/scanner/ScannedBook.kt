package com.ice.hitomimanager.domain.scanner

data class ScannedBook(
    val displayName: String,
    val uriString: String,
    val fileSize: Long,
    val lastModified: Long,
    val coverFilePath: String?,
    val localPageCount: Int? = null,
    val remoteEtag: String? = null,
    val relativePath: String? = null,
    val parentPath: String? = null
)

data class ScannedFolder(
    val path: String,
    val parentPath: String?,
    val name: String
)

data class KnownBook(
    val uriString: String,
    val fileSize: Long,
    val lastModified: Long,
    val coverFilePath: String?,
    val localPageCount: Int?,
    val remoteEtag: String?
)

internal fun isComicArchive(name: String): Boolean =
    name.endsWith(".zip", ignoreCase = true) || name.endsWith(".cbz", ignoreCase = true)
