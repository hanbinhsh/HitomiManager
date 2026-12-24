package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.*
import com.ice.hitomimanager.data.remote.RemoteLibraryClient
import org.junit.Assert.*
import org.junit.Test

class NetworkSourceTest {
    private val client = RemoteLibraryClient()
    private val draft = WebDavSourceForm(
        name = "Library", baseUrl = "files.test:6008/dav/", username = "reader", rootPath = "  /书库//A+B/  "
    )
    private val previous = client.sourceFrom(draft, null).copy(lastCompletedScanAt = 17L, hasStoredPassword = true)

    @Test
    fun renameRetainsScanAndCredentialButMovingRootInvalidatesScanOnly() {
        val edit = previous.toNetworkForm()
        assertEquals("", edit.password)
        assertEquals("/书库/A+B", edit.rootPath)
        val renamed = client.sourceFrom(edit.copy(name = "New"), previous)
        assertEquals(previous.id, renamed.id)
        assertEquals(17L, renamed.lastCompletedScanAt)
        assertEquals("saved", client.passwordFor(renamed, previous, "") { "saved" })
        val moved = client.sourceFrom(edit.copy(rootPath = "\\书库\\A"), previous)
        assertEquals(AWAITING_RESCAN, moved.lastCompletedScanAt)
        assertEquals("saved", client.passwordFor(moved, previous, "") { "saved" })
    }

    @Test
    fun changedServerAccountAndTrustPolicyCannotReuseSavedPassword() {
        val edit = previous.toNetworkForm()
        for (changed in listOf(
            edit.copy(baseUrl = "second.test"),
            edit.copy(baseUrl = "files.test:6009/dav"),
            edit.copy(username = "other"),
            edit.copy(allowInsecureTls = true)
        )) {
            val next = client.sourceFrom(changed, previous)
            assertFalse(next.canReuseCredentialsFrom(previous))
            assertThrows(IllegalStateException::class.java) {
                client.passwordFor(next, previous, "") { error("old password was accessed") }
            }.also { assertTrue(it.message.orEmpty().contains("重新输入")) }
            assertEquals("new", client.passwordFor(next, previous, "new") { error("unexpected access") })
        }
        assertFalse(previous.canReuseCredentialsFrom(previous.copy(id = "another")))
        assertFalse(previous.canReuseCredentialsFrom(previous.copy(type = LibrarySourceType.Smb)))
    }

    @Test
    fun validationDoesNotSendAnUnpairedPasswordOrTryTheWrongProtocol() {
        val anon = client.sourceFrom(draft.copy(username = ""), null)
        assertNull(client.passwordFor(anon, null, "") { error("unexpected access") })
        assertThrows(IllegalArgumentException::class.java) { client.passwordFor(anon, null, "wrong") { null } }
        assertThrows(IllegalArgumentException::class.java) {
            client.sourceFrom(previous.toNetworkForm().copy(type = LibrarySourceType.Smb), previous)
        }
        assertThrows(IllegalStateException::class.java) { client.sourceFrom(draft.copy(connectTimeoutSecondsText = "0"), null) }
        assertThrows(IllegalArgumentException::class.java) { client.sourceFrom(draft.copy(rootPath = "../B"), null) }
    }

    @Test
    fun smbShareAndFolderAreKeptSeparate() {
        val source = client.sourceFrom(
            draft.copy(type = LibrarySourceType.Smb, baseUrl = "\\\\nas\\media", rootPath = "Movies/2025"), null
        )
        assertEquals("smb://nas/media", source.webDavBaseUrl)
        assertEquals("smb://nas/media/Movies/2025", client.buildUrl(source, ""))
        assertNull(client.passwordFor(source, null, "") { error("unexpected access") })
    }
}
