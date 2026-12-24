package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.remote.WebDavEntry
import com.ice.hitomimanager.domain.scanner.readRemoteTree
import com.ice.hitomimanager.domain.scanner.scanEach
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RemoteTreeTest {
    private val sources = listOf("A", "B").map { LibrarySource(it, "source $it", LibrarySourceType.Smb, it) }
    private fun entry(name: String, url: String, dir: Boolean = false) =
        WebDavEntry(name, url, dir, 20L, 1L, null)

    @Test
    fun inventoryRetainsSameNamedFilesWithoutFollowingLoops() = runBlocking {
        val visited = mutableListOf<String>()
        val tree = readRemoteTree("/", "test", { it.endsWith(".item") }, {}) { url ->
            visited += url
            if (url == "/") listOf(
                entry("A10", "/A10", true), entry("A2", "/A2", true),
                entry("A2", "/A2/", true), entry("ignore", "/other")
            ) else listOf(
                entry("loop", "/", true), entry("同名 + #.item", "$url/file"),
                entry("同名 + #.item", "$url/file")
            )
        }
        assertNull(tree.firstFailure)
        assertEquals(listOf("/", "/A2", "/A10"), visited)
        assertEquals(listOf("A2", "A10"), tree.files.map { it.parent })
        assertEquals(listOf("A2/同名 + #.item", "A10/同名 + #.item"), tree.files.map { it.path })
    }

    @Test
    fun partialInventoryIsNotACompleteScan() = runBlocking {
        val tree = readRemoteTree("root", "test", { true }, {}) { url ->
            when (url) {
                "root" -> listOf(entry("A", "a", true), entry("B", "b", true))
                "a" -> error("denied")
                else -> listOf(entry("file", "b/file"))
            }
        }
        assertTrue(tree.firstFailure.orEmpty().contains("denied"))
        assertEquals("B/file", tree.files.single().path)
        val failure = runCatching { readRemoteTree("root", "test", { true }, {}) { error("offline") } }
        assertEquals("offline", failure.exceptionOrNull()?.message)
    }

    @Test
    fun otherSourcesContinueAfterOneFailsAndScopeIsRespected() = runBlocking {
        val visited = mutableListOf<String>()
        val error = runCatching {
            scanEach(sources, emptyList()) {
                visited += it
                if (it == "A") error("offline")
            }
        }.exceptionOrNull()
        assertEquals("source A：offline", error?.message)
        assertEquals(listOf("A", "B"), visited)
        visited.clear()
        scanEach(sources, listOf("B", "B")) { visited += it }
        assertEquals(listOf("B"), visited)
    }

    @Test
    fun cancellationStopsBeforeAccessingAnythingElse() = runBlocking {
        val visited = mutableListOf<String>()
        val error = runCatching {
            scanEach(sources, emptyList()) {
                visited += it
                readRemoteTree("root", "test", { true }, {}) { url ->
                    if (url == "root") listOf(entry("A", "a", true)) else throw CancellationException()
                }
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(listOf("A"), visited)
    }
}
