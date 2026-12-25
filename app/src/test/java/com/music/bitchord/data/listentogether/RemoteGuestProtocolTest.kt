package com.music.bitchord.data.listentogether

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class RemoteGuestProtocolTest {
    private fun command(action: String, id: String = "test_123") = buildJsonObject {
        put("v", 1); put("type", "command"); put("id", id); put("action", action)
        put("query", "Fictional artist")
        put("itemId", "AbCdEfGhI12")
    }

    @Test fun interoperableEnvelopeAndFreshNonce() {
        val key = RemoteGuestProtocol.randomBytes(32)
        val body = command("queue")
        val a = RemoteGuestProtocol.encrypt(body, key)
        val b = RemoteGuestProtocol.encrypt(body, key)
        assertNotEquals(a, b)
        assertEquals(body, RemoteGuestProtocol.decrypt(a, key))
        assertNull(RemoteGuestProtocol.decrypt(a, RemoteGuestProtocol.randomBytes(32)))
        assertNull(RemoteGuestProtocol.decrypt(a.replace("\"v\":1", "\"v\":2"), key))
        assertFalse(a.contains("Fictional artist"))
    }

    @Test fun browserCannotDriveTransportOrBrowsePrivateLibrary() {
        listOf("state", "search", "queue", "category").forEach {
            assertTrue(RemoteGuestProtocol.permitted(RemoteGuestProtocol.parseCommand(command(it))!!))
        }
        listOf("play", "toggle", "previous", "next", "pause", "seek", "volume", "setTrack",
            "queueClear", "queueRemove", "queueMove", "kick", "browse", "browseback", "more").forEach {
            assertFalse(RemoteGuestProtocol.permitted(RemoteGuestProtocol.parseCommand(command(it))!!))
        }
        assertNull(RemoteGuestProtocol.parseCommand(command("queue", "../fake")))
        assertFalse(RemoteGuestProtocol.publicTrackId("content://local/private"))
        assertFalse(RemoteGuestProtocol.publicTrackId("file:///local/private"))
        assertTrue(RemoteGuestProtocol.publicTrackId("AbCdEfGhI12"))
    }

    @Test fun linkCarriesOnlyRoomIdAndFragmentKey() {
        val room = RemoteGuestProtocol.newToken()
        val owner = RemoteGuestProtocol.newToken()
        val key = RemoteGuestProtocol.randomBytes(32)
        val link = RemoteGuestProtocol.guestLink(room, key)
        assertEquals("${RemoteGuestProtocol.RelayOrigin}/r/$room?mode=jam#key=${RemoteGuestProtocol.encode(key)}", link)
        assertFalse(link.contains(owner))
        assertFalse(link.substringBefore("#").contains(RemoteGuestProtocol.encode(key)))
        assertEquals(32, RemoteGuestProtocol.decode(room).size)
    }
}
