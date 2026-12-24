package com.ice.hitomimanager

import com.ice.hitomimanager.data.remote.SmbAddress
import com.ice.hitomimanager.data.remote.SmbClient
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import org.junit.Assert.*
import org.junit.Test

class SmbAddressTest {
    @Test fun acceptsBareAndUncAddresses() {
        val expected = SmbAddress.parse("smb://nas/share/folder")
        assertEquals(expected, SmbAddress.parse("nas/share/folder"))
        assertEquals(expected, SmbAddress.parse("\\\\nas\\share\\folder"))
        assertEquals(445, expected.port)
        assertEquals("folder", expected.filePath)
    }

    @Test fun preservesUnicodeSpacesAndReservedFileNameCharacters() {
        val name = "\u4e2d\u6587 a+b%20#1.cbz"
        val address = SmbAddress.parse("smb://nas/share").child(name)
        assertEquals(address, SmbAddress.parse(address.url))
        assertEquals(name, SmbAddress.parse(address.url).filePath)
        assertTrue(address.url.contains("%23"))
        assertTrue(address.url.contains("%2520"))
    }

    @Test fun supportsCustomPortAndSubdirectory() {
        val source = LibrarySource("test", "test", LibrarySourceType.Smb, "test",
            webDavBaseUrl = "smb://nas:1445/share/base", webDavRootPath = "/comics/")
        val root = SmbClient().root(source)
        assertEquals("smb://nas:1445/share/base/comics", root.url)
        assertEquals("base\\comics", root.filePath)
        root.child("book.zip").requireWithin(root)
    }

    @Test fun refusesTraversalOrCredentials() {
        listOf("smb://user:password@nas/share", "smb://nas", "smb://nas/share/../other",
            "smb://nas/share/%2e%2e/other", "smb://nas/share/%00", "smb://nas:65536/share",
            "https://nas/share", "smb://nas/share?password=x").forEach { input ->
            assertThrows(input, IllegalArgumentException::class.java) { SmbAddress.parse(input) }
        }
    }

    @Test fun restrictsReadsToSelectedSourcePath() {
        val root = SmbAddress.parse("smb://nas/share/books")
        listOf("smb://other/share/books/a.zip", "smb://nas/other/books/a.zip",
            "smb://nas/share/books-old/a.zip", "smb://nas:1445/share/books/a.zip").forEach { input ->
            assertThrows(IllegalArgumentException::class.java) { SmbAddress.parse(input).requireWithin(root) }
        }
        assertThrows(IllegalArgumentException::class.java) { root.resolve("../other") }
        assertThrows(IllegalArgumentException::class.java) { root.child("a/b.zip") }
    }
}
