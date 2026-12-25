package com.music.bitchord.data.listentogether

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The actual Android host adapter speaks to a local WebSocket relay. Native party
 * replies and public search metadata are synthetic; no production room, account,
 * artwork, audio or provider network access is involved.
 */
class RemoteJamGuestControllerTest {
    @Test
    fun restrictedBrowserCanFindAndQueueOnlyConfirmedSongs() = runBlocking {
        val relay = MockWebServer()
        val peer = CompletableDeferred<WebSocket>()
        val messages = Channel<String>(Channel.UNLIMITED)
        relay.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                peer.complete(webSocket)
            }
            override fun onMessage(webSocket: WebSocket, text: String) { messages.trySend(text) }
        }))
        relay.enqueue(MockResponse().setResponseCode(204))
        relay.start()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        val state = MutableStateFlow(
            ListenTogether.State(code = "ABC123", you = PartyMember("native-host", isHost = true),
                connection = ListenTogether.Connection.LIVE),
        )
        val appends = AtomicInteger()
        val track = PartyTrack("AbCdEfGhI12", title = "Synthetic One", artist = "No real audio",
            thumbnailUrl = "https://private.invalid/account")
        val track2 = PartyTrack("XyZaBcDeF34", title = "Synthetic Two")
        val invalid = PartyTrack("file:///private/device", title = "Private library")
        val controller = RemoteJamGuestController(
            scope, state, { "https://native.invalid" },
            findSongs = { query ->
                assertEquals("test metadata", query)
                listOf(track, track2, invalid)
            },
            appendToNativeQueue = { song ->
                appends.incrementAndGet()
                // The second track is refused/never echoed by the synthetic party.
                if (song.videoId == track.videoId) {
                    state.update { old -> old.copy(queue = old.queue.copy(
                        seq = old.queue.seq + 1, items = old.queue.items + song))}
                }
            },
            relayOrigin = relay.url("/").toString().trimEnd('/'),
            elapsedRealtime = { 60_000L },
            confirmationTimeoutMs = 200,
        )
        try {
            controller.start()
            val invite = withTimeout(5000) {
                controller.guests.first { guests -> guests.singleOrNull()?.invite != null }.single()
            }
            val socket = withTimeout(5000) { peer.await() }
            val handshake = relay.takeRequest(5, TimeUnit.SECONDS)!!
            val owner = handshake.getHeader("Authorization")!!.removePrefix("Bearer ")
            assertEquals(32, RemoteGuestProtocol.decode(owner).size)
            assertFalse(invite.invite!!.contains(owner))
            assertTrue(handshake.path!!.contains("?role=tablet&exp="))
            val key = RemoteGuestProtocol.decode(invite.invite.substringAfter("#key="))
            suspend fun next(predicate: (JsonObject) -> Boolean): JsonObject = withTimeout(5000) {
                var result: JsonObject? = null
                while (result == null) {
                    val value = RemoteGuestProtocol.decrypt(messages.receive(), key)!!
                    if (predicate(value)) result = value
                }
                result
            }
            fun send(id: String, action: String, itemId: String = "", query: String = "") {
                val frame = buildJsonObject {
                    put("v", 1); put("type", "command"); put("id", id); put("action", action)
                    put("itemId", itemId); put("query", query)
                }
                assertTrue(socket.send(RemoteGuestProtocol.encrypt(frame, key)))
            }
            suspend fun ack(id: String, expected: Boolean) {
                val response = next { it["type"] == JsonPrimitive("ack") && it["id"] == JsonPrimitive(id) }
                assertEquals(JsonPrimitive(expected), response["ok"])
            }

            send("play", "play", track.videoId)
            ack("play", false)
            send("unknown", "queue", track.videoId)
            ack("unknown", false)
            send("search", "search", query = "test metadata")
            ack("search", true)
            val results = next { it["type"] == JsonPrimitive("state") &&
                it.toString().contains("Synthetic One") }
            assertFalse(results.toString().contains("private.invalid"))
            assertFalse(results.toString().contains("Private library"))
            send("queue", "queue", track.videoId)
            ack("queue", true)
            assertEquals(1, appends.get())
            assertEquals(track.videoId, state.value.queue.items.single().videoId)
            send("queue", "queue", track.videoId)
            ack("queue", true)
            assertEquals("Repeated command does not append", 1, appends.get())
            send("again", "queue", track.videoId)
            ack("again", false)
            send("refused", "queue", track2.videoId)
            ack("refused", false)
            assertEquals(2, appends.get())
            send("refused-retry", "queue", track2.videoId)
            ack("refused-retry", false)
            assertEquals("No duplicate after an ambiguous server result", 2, appends.get())
            assertEquals(1, controller.guests.value.single().requests)
            state.value = ListenTogether.State() // native party left
            withTimeout(5000) { controller.guests.first { it.isEmpty() } }
            val revoke = relay.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("DELETE", revoke.method)
            assertEquals("/revoke/${invite.id}", revoke.path)
            assertEquals("Bearer $owner", revoke.getHeader("Authorization"))
            assertEquals(2, appends.get())
        } finally {
            controller.stopAll()
            scope.cancel()
            dispatcher.close()
            relay.close()
        }
    }
}
