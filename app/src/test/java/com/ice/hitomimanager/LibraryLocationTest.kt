package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.ui.screen.DirectoryHistory
import com.ice.hitomimanager.ui.screen.DirectoryScrollPosition
import com.ice.hitomimanager.ui.screen.nextMode
import org.junit.Assert.*
import org.junit.Test

class LibraryLocationTest {
    private val local = LibrarySource("a", "Local", LibrarySourceType.LocalSaf, "content://local")
    private val network = LibrarySource("b", "NAS", LibrarySourceType.Smb, "smb://nas/media")
    private val sources = listOf(local, network)

    @Test fun sourceMenuAndFoldersShareTheSameProtocolAndNaturalOrder() {
        val dav = LibrarySource("dav", "Web", LibrarySourceType.WebDav, "https://example.net")
        val early = local.copy(id = "b2", name = "Media 2")
        val later = local.copy(id = "a10", name = "Media 10")
        val shuffled = listOf(network, later, dav, early)
        val state = LibraryUiState().withSources(shuffled)
        val expected = listOf("b2", "a10", "dav", network.id)
        assertEquals(expected, state.librarySources.map { it.id })
        assertEquals(expected, state.sourceFolders().map { it.sourceId })
        assertEquals(expected, state.sourceScopes.mapNotNull { it.folderSourceId })
        val selected = state.withSources(shuffled.reversed(), sourceScopeKey(network.id))
        assertEquals(network.id, selected.currentDirectorySourceId)
        assertEquals(state.librarySources, selected.librarySources)
    }

    @Test fun aggregateShowsSourcesAndLocalExcludesNetwork() {
        val all = LibraryUiState().withSources(sources)
        assertNull(all.currentDirectorySourceId)
        assertEquals(listOf("a", "b"), all.sourceFolders().map { it.sourceId })
        val localOnly = all.withSources(sources, LOCAL_SOURCES_KEY)
        assertEquals("a", localOnly.currentDirectorySourceId)
        assertEquals(listOf("a"), localOnly.sourceFolders().map { it.sourceId })
    }

    @Test fun updatingMetadataDoesNotResetASubdirectory() {
        val renamed = network.copy(name = "Updated", lastCompletedScanAt = 5L)
        for (key in listOf(ALL_SOURCES_KEY, sourceScopeKey(network.id))) {
            val state = LibraryUiState().withSources(sources, key).copy(
                currentDirectorySourceId = network.id, currentDirectoryPath = "2025/01",
                selectedTagKeys = setOf("tag:test")
            ).withSources(listOf(local, renamed))
            assertEquals(network.id, state.currentDirectorySourceId)
            assertEquals("2025/01", state.currentDirectoryPath)
            assertTrue(state.hasLibraryFilters)
            assertEquals("Updated", state.sourceScopes.last().label)
        }
    }

    @Test fun removingActiveSourceGoesToAllAndClearsOldFilters() {
        val state = LibraryUiState().withSources(sources, sourceScopeKey(network.id)).copy(
            currentDirectoryPath = "old", selectedTagKeys = setOf("tag:test"),
            searchQuery = "example"
        ).withSources(listOf(local))
        assertEquals(ALL_SOURCES_KEY, state.selectedSourceScopeKey)
        assertEquals("", state.currentDirectoryPath)
        assertNull(state.currentDirectorySourceId)
        assertFalse(state.hasLibraryFilters)
        assertTrue(state.withSources(emptyList()).sourceFolders().isEmpty())
    }

    @Test fun switchingScopesCannotReuseAnOldPath() {
        val state = LibraryUiState().withSources(sources, sourceScopeKey(local.id)).copy(
            currentDirectoryPath = "old"
        ).withSources(sources, sourceScopeKey(network.id))
        assertEquals(network.id, state.currentDirectorySourceId)
        assertEquals("", state.currentDirectoryPath)
    }

    @Test fun parentPositionIsRestoredOncePerDirectory() {
        val history = DirectoryHistory()
        history.record("a", DirectoryScrollPosition(7, 11))
        history.record("a/01", DirectoryScrollPosition(3, 19))
        assertEquals(DirectoryScrollPosition(3, 19), history.take("a/01"))
        assertEquals(DirectoryScrollPosition(7, 11), history.take("a"))
        assertEquals(DirectoryScrollPosition(0, 0), history.take("a"))
    }

    @Test fun directoryIsOnlyAnOptionForTheLibrary() {
        assertEquals(LibraryLayoutMode.Grid, LibraryLayoutMode.List.nextMode(true))
        assertEquals(LibraryLayoutMode.Directory, LibraryLayoutMode.Grid.nextMode(true))
        assertEquals(LibraryLayoutMode.List, LibraryLayoutMode.Directory.nextMode(true))
        assertEquals(LibraryLayoutMode.List, LibraryLayoutMode.Grid.nextMode(false))
        assertEquals(LibraryLayoutMode.Grid, LibraryLayoutMode.Directory.nextMode(false))
    }
}
