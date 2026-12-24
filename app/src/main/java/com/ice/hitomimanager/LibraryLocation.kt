package com.ice.hitomimanager

import com.ice.hitomimanager.domain.util.NaturalOrder
import com.ice.hitomimanager.data.model.LibraryFolderNode
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceScope
import com.ice.hitomimanager.data.model.LibrarySourceType

internal const val ALL_SOURCES_KEY = "all"
internal const val LOCAL_SOURCES_KEY = "local"

internal fun sourceScopeKey(sourceId: String) = "source:$sourceId"

private val sourceOrder = compareBy<LibrarySource> { it.type }
    .thenComparator { left, right -> NaturalOrder.compare(left.name, right.name) }
    .thenBy { it.id }

private fun buildSourceScopes(sources: List<LibrarySource>): List<LibrarySourceScope> = buildList {
    if (sources.isEmpty()) return@buildList
    add(LibrarySourceScope(ALL_SOURCES_KEY, "全部", emptyList()))
    val localIds = sources.filter { it.type == LibrarySourceType.LocalSaf }.map { it.id }
    if (localIds.isNotEmpty()) add(LibrarySourceScope(LOCAL_SOURCES_KEY, "本地", localIds))
    sources.forEach { source ->
        add(LibrarySourceScope(sourceScopeKey(source.id), source.name, listOf(source.id), source.id, ""))
    }
}

// A scan or rename also emits sources. Only discard a location when it is no longer in scope.
internal fun LibraryUiState.withSources(
    sources: List<LibrarySource>,
    requestedKey: String = selectedSourceScopeKey
): LibraryUiState {
    val ordered = sources.sortedWith(sourceOrder)
    val scopes = buildSourceScopes(ordered)
    val scope = scopes.firstOrNull { it.key == requestedKey } ?: scopes.firstOrNull()
    val key = scope?.key ?: ALL_SOURCES_KEY
    val changed = key != selectedSourceScopeKey
    val sourceId = scope?.sourceIds?.singleOrNull() ?: currentDirectorySourceId?.takeIf { id ->
        !changed && sources.any { it.id == id } && (key == ALL_SOURCES_KEY || scope?.sourceIds?.contains(id) == true)
    }
    val reset = changed || sourceId != currentDirectorySourceId
    return copy(
        librarySources = ordered,
        sourceScopes = scopes,
        selectedSourceScopeKey = key,
        currentDirectorySourceId = sourceId,
        currentDirectoryPath = if (reset || sourceId == null) "" else currentDirectoryPath,
        directoryFolders = if (reset) emptyList() else directoryFolders,
        directoryBooks = if (reset) emptyList() else directoryBooks,
        selectedTagKeys = if (changed) emptySet() else selectedTagKeys,
        searchQuery = if (changed) "" else searchQuery
    )
}

internal fun LibraryUiState.sourceFolders(): List<LibraryFolderNode> {
    val ids = sourceScopes.firstOrNull { it.key == selectedSourceScopeKey }?.sourceIds.orEmpty()
    return librarySources.filter { ids.isEmpty() || it.id in ids }.map { source ->
        LibraryFolderNode(source.id, source.name, path = "", parentPath = null, name = source.name)
    }
}
