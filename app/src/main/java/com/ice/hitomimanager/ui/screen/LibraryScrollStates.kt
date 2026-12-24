package com.ice.hitomimanager.ui.screen

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.HomeTab as LibraryTab

internal data class DirectoryScrollPosition(val index: Int, val offset: Int)

internal class DirectoryHistory {
    private val positions = mutableMapOf<String, DirectoryScrollPosition>()

    fun record(key: String, position: DirectoryScrollPosition) {
        positions[key] = position
    }

    fun take(key: String) = positions.remove(key) ?: DirectoryScrollPosition(0, 0)

    companion object {
        val Saver = listSaver<DirectoryHistory, Any>(
            save = { history ->
                history.positions.flatMap { (key, position) -> listOf(key, position.index, position.offset) }
            },
            restore = { data ->
                DirectoryHistory().apply {
                    data.chunked(3).forEach { (key, index, offset) ->
                        record(key as String, DirectoryScrollPosition(index as Int, offset as Int))
                    }
                }
            }
        )
    }
}

// Only request a remeasure. A hidden tab may have no attached LazyLayout yet.
internal class LibraryScrollStates(
    val library: LazyListState,
    val grid: LazyGridState,
    val directory: LazyListState,
    val filters: LazyListState,
    val search: LazyListState,
    val searchGrid: LazyGridState,
    val tasks: LazyListState
) {
    fun resetTab(tab: LibraryTab, layout: LibraryLayoutMode) {
        when (tab) {
            LibraryTab.Library -> when (layout) {
                LibraryLayoutMode.List -> library.requestScrollToItem(0)
                LibraryLayoutMode.Grid -> grid.requestScrollToItem(0)
                LibraryLayoutMode.Directory -> directory.requestScrollToItem(0)
            }
            LibraryTab.Tags -> filters.requestScrollToItem(0)
            LibraryTab.Search -> if (layout == LibraryLayoutMode.Grid) searchGrid.requestScrollToItem(0)
                else search.requestScrollToItem(0)
            LibraryTab.Tasks -> tasks.requestScrollToItem(0)
        }
    }

    fun resetLibrary() {
        library.requestScrollToItem(0)
        grid.requestScrollToItem(0)
    }

    fun resetSearch() {
        search.requestScrollToItem(0)
        searchGrid.requestScrollToItem(0)
    }
}

@Composable
internal fun rememberLibraryScrollStates(): LibraryScrollStates {
    val library = rememberLazyListState()
    val grid = rememberLazyGridState()
    val directory = rememberLazyListState()
    val filters = rememberLazyListState()
    val search = rememberLazyListState()
    val searchGrid = rememberLazyGridState()
    val tasks = rememberLazyListState()
    return remember { LibraryScrollStates(library, grid, directory, filters, search, searchGrid, tasks) }
}
