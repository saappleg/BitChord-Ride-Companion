package com.music.bitchord.data.listentogether

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.playback.toPartyTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Browser controllers for an active native Remote Jam. Each invite reserves its own
 * existing Ride Companion relay room, so a legacy one-rider Worker can still serve
 * several guests without exposing their search terms or keys to one another.
 * Neither guest nor relay receives a native party token or streams audio.
 *
 * All mutable invite state is serialized on Main; network callbacks post here.
 * Switching parties/hosts, a disconnect, expiry, or explicit stop revokes access.
 */
internal class RemoteJamGuestController(
    private val scope: CoroutineScope,
    private val nativeState: StateFlow<ListenTogether.State>,
    private val nativeServer: () -> String?,
    private val findSongs: suspend (String) -> List<PartyTrack>?,
    private val appendToNativeQueue: (PartyTrack) -> Unit,
    private val relayOrigin: String = RemoteGuestProtocol.RelayOrigin,
    private val elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val confirmationTimeoutMs: Long = 7_000,
) {
    enum class Status { CONNECTING, READY, CLOSED }
    data class Guest(val id: String, val status: Status, val invite: String? = null, val requests: Int = 0,
        val confirmedIds: Set<String> = emptySet(), val avatar: String = "🐱", val votes: Set<String> = emptySet())
    private data class PartyIdentity(val code: String, val memberId: String, val server: String)
    private class Room(
        val id: String,
        val owner: String,
        val key: ByteArray,
        val identity: PartyIdentity,
        val expires: Long,
    ) {
        var socket: WebSocket? = null
        var status = Status.CONNECTING
        val acks = linkedMapOf<String, JsonObject>()
        val inflight = mutableSetOf<String>()
        var searchJob: Job? = null
        var requestJob: Job? = null
        var expiryJob: Job? = null
        var query = ""
        var loading = false
        var message = ""
        var error = ""
        var lastSearchMs = 0L
        var lastPayload = ""
        var avatar = ""
        val votes = mutableSetOf<String>()
        val picks = linkedMapOf<String, List<PartyTrack>>()
        var requests = 0
        var results = emptyMap<String, PartyTrack>()
        val confirmed = mutableListOf<PartyTrack>()
    }

    // Intentionally separate from the music HTTP client: no account cookies,
    // auth interceptors, or provider credentials cross into the relay.
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val rooms = linkedMapOf<String, Room>()
    private val pendingTrackIds = mutableSetOf<String>()
    // A missing echo is ambiguous, not proof of refusal. Never submit the same
    // track a second time from another browser after an uncertain delivery.
    private val uncertainTrackIds = mutableSetOf<String>()
    private var uncertaintyIdentity: PartyIdentity? = null
    private val _guests = MutableStateFlow<List<Guest>>(emptyList())
    val guests = _guests.asStateFlow()
    private val _notice = MutableStateFlow(false)
    val notice = _notice.asStateFlow()

    init {
        scope.launch {
            nativeState.collect { state ->
                val identity = nativeHost(state)
                if (identity != null && uncertaintyIdentity != identity) {
                    uncertainTrackIds.clear()
                    uncertaintyIdentity = identity
                }
                rooms.values.toList().forEach { room ->
                    if (identity != room.identity) { _notice.value = true; close(room) }
                    else if (room.status == Status.READY) publish(room, state)
                }
            }
        }
    }

    private fun nativeHost(state: ListenTogether.State = nativeState.value): PartyIdentity? {
        if (!state.inParty || state.you?.isHost != true ||
            state.connection != ListenTogether.Connection.LIVE) return null
        return PartyIdentity(state.code ?: return null, state.you.memberId,
            nativeServer() ?: return null)
    }

    fun start() {
        scope.launch {
            val identity = nativeHost() ?: return@launch
            if (uncertaintyIdentity != identity) {
                uncertainTrackIds.clear()
                uncertaintyIdentity = identity
            }
            if (rooms.size >= RemoteGuestProtocol.MaxGuests) return@launch
            _notice.value = false
            val room = Room(
                RemoteGuestProtocol.newToken(),
                RemoteGuestProtocol.newToken(),
                RemoteGuestProtocol.randomBytes(32),
                identity,
                System.currentTimeMillis() / 1000 + RemoteGuestProtocol.LifeSeconds,
            )
            room.avatar = rideAvatars.first { icon -> rooms.values.none { it.avatar == icon } }
            rooms[room.id] = room
            refresh()
            room.expiryJob = scope.launch {
                delay(RemoteGuestProtocol.LifeSeconds * 1000)
                close(room)
            }
            connect(room)
        }
    }

    fun stop(id: String) { scope.launch { rooms[id]?.let(::close) } }
    fun stopAll() { scope.launch { rooms.values.toList().forEach(::close) } }

    private fun refresh() {
        _guests.value = rooms.values.map {
            Guest(it.id, it.status, if (it.status == Status.READY)
                RemoteGuestProtocol.guestLink(it.id, it.key, relayOrigin) else null, it.requests, it.confirmed.map { track -> track.videoId }.toSet(), it.avatar, it.votes.toSet())
        }
    }

    private fun connect(room: Room) {
        val request = Request.Builder()
            // Deliberately omit mode=jam here: the deployed legacy Worker
            // permits one rider per room, which is the isolation boundary.
            .url("$relayOrigin/ws/${room.id}?role=tablet&exp=${room.expires}")
            .header("Authorization", "Bearer ${room.owner}")
            .build()
        room.socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch {
                    if (!live(room, webSocket)) {
                        webSocket.cancel()
                        return@launch
                    }
                    room.status = Status.READY
                    refresh()
                    publish(room)
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > RemoteGuestProtocol.MaxFrame) return
                scope.launch {
                    if (!live(room, webSocket)) return@launch
                    val payload = RemoteGuestProtocol.decrypt(text, room.key) ?: return@launch
                    val command = RemoteGuestProtocol.parseCommand(payload) ?: return@launch
                    handle(room, command)
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                scope.launch { if (live(room, webSocket)) { _notice.value = true; close(room) } }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch { if (live(room, webSocket)) { _notice.value = true; close(room) } }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scope.launch { if (live(room, webSocket)) { _notice.value = true; close(room) } }
            }
        })
    }

    private fun active(room: Room): Boolean =
        rooms[room.id] === room && room.identity == nativeHost()

    private fun live(room: Room, socket: WebSocket) = active(room) && room.socket === socket

    private fun close(room: Room) {
        if (rooms.remove(room.id) !== room) return
        room.status = Status.CLOSED
        room.searchJob?.cancel()
        room.requestJob?.cancel()
        room.expiryJob?.cancel()
        room.key.fill(0)
        room.results = emptyMap()
        room.confirmed.clear()
        room.votes.clear()
        room.picks.clear()
        room.acks.clear()
        room.inflight.clear()
        room.socket?.cancel()
        room.socket = null
        refresh()
        rooms.values.toList().forEach { publish(it) }
        // Closing the socket fails closed even when revocation HTTP is offline.
        val revoke = Request.Builder()
            .url("$relayOrigin/revoke/${room.id}")
            .header("Authorization", "Bearer ${room.owner}")
            .delete().build()
        http.newCall(revoke).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit
            override fun onResponse(call: Call, response: Response) { response.close() }
        })
    }

    private fun send(room: Room, payload: JsonObject) {
        if (!active(room) || room.status != Status.READY) return
        val socket = room.socket ?: return
        runCatching { socket.send(RemoteGuestProtocol.encrypt(payload, room.key)) }
    }

    private fun ack(room: Room, id: String, ok: Boolean, message: String) {
        val result = RemoteGuestProtocol.ack(id, ok, message)
        room.inflight.remove(id)
        room.acks[id] = result
        send(room, result)
    }

    private fun sharedRequests(state: ListenTogether.State): List<PartyTrack> {
        val allowed = rooms.values.flatMap { it.confirmed }.associateBy { it.videoId }
        return upcoming(state).mapNotNull { allowed[it.videoId] }.distinctBy { it.videoId }.take(25)
    }

    private fun suggestions(state: ListenTogether.State): List<PartyTrack> {
        val excluded = state.queue.items.map { it.videoId }.toMutableSet()
        state.playback.track?.let { excluded.add(it.videoId) }
        rooms.values.forEach { guest -> guest.confirmed.forEach { excluded.add(it.videoId) } }
        return ridePicks(rooms.values.map { guest ->
            guest.picks.entries.sortedByDescending { entry ->
                rooms.values.count { entry.key in it.votes }
            }.flatMap { it.value }
        }, excluded)
    }

    private fun broadcast() {
        refresh()
        rooms.values.toList().forEach { publish(it) }
    }

    private fun publish(room: Room, state: ListenTogether.State = nativeState.value, force: Boolean = false) {
        // Only party-shared metadata; never the driver's music library, account,
        // artwork URL, token, raw catalog response, or playback source.
        val payload = buildJsonObject {
            put("mode", "jam")
            put("rideAvatar", room.avatar)
            put("rideQueue", buildJsonArray {
                sharedRequests(state).forEach { song ->
                    add(buildJsonObject {
                        put("id", song.videoId)
                        put("title", song.title.take(100))
                        put("artist", song.artist.take(80))
                        put("avatar", rooms.values.firstOrNull { g -> g.confirmed.any { it.videoId == song.videoId } }?.avatar.orEmpty())
                        put("votes", rooms.values.count { song.videoId in it.votes })
                        put("mine", song.videoId in room.votes)
                    })
                }
            })
            put("ridePicks", buildJsonArray {
                suggestions(state).forEach { song ->
                    add(buildJsonObject {
                        put("id", song.videoId)
                        put("title", song.title.take(100))
                        put("artist", song.artist.take(80))
                    })
                }
            })
            put("sharedSearch", false)
            put("language", "en")
            put("connection", "connected")
            put("canBrowse", false)
            put("categories", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("songs")) })
            put("query", room.query)
            put("category", "songs")
            put("offset", 0)
            put("loading", room.loading)
            put("hasMore", false)
            put("message", room.message)
            put("error", room.error)
            put("nowPlaying", buildJsonObject {
                put("title", state.playback.track?.title.orEmpty().take(180))
                put("artist", state.playback.track?.artist.orEmpty().take(180))
                put("isPlaying", state.playback.isPlaying)
                put("artwork", "")
            })
            put("items", buildJsonArray {
                room.results.values.forEach { track ->
                    add(buildJsonObject {
                        put("id", track.videoId)
                        put("title", track.title)
                        put("subtitle", track.artist)
                        put("type", "Song")
                        put("artwork", "")
                        put("browsable", false)
                        put("playable", true)
                    })
                }
            })
            put("requests", buildJsonArray {
                room.confirmed.forEach { track ->
                    add(buildJsonObject {
                        put("id", track.videoId)
                        put("title", track.title)
                        put("subtitle", track.artist)
                    })
                }
            })
        }
        val serialized = payload.toString()
        if (!force && serialized == room.lastPayload) return
        room.lastPayload = serialized
        send(room, buildJsonObject {
            put("v", 1)
            put("type", "state")
            put("payload", payload)
        })
    }

    private fun handle(room: Room, command: RemoteGuestProtocol.Command) {
        if (!active(room)) return
        room.acks[command.id]?.let { send(room, it); return }
        if (command.id in room.inflight) return
        // Fail closed instead of evicting an old id and accepting a replay.
        if (room.acks.size + room.inflight.size >= RemoteGuestProtocol.MaxCommands) {
            close(room)
            return
        }
        room.inflight += command.id
        if (!RemoteGuestProtocol.permitted(command)) {
            ack(room, command.id, false, "Guests can request and vote. The host controls playback.")
            return
        }
        when (command.action) {
            "state", "category" -> {
                ack(room, command.id, true, "Current Jam shown.")
                publish(room, force = true)
            }
            "search" -> search(room, command)
            "avatar" -> {
                val icon = rideAvatars.getOrNull(command.itemId.toIntOrNull() ?: -1)
                if (icon == null || rooms.values.any { it !== room && it.avatar == icon }) {
                    ack(room, command.id, false, "Choose another avatar.")
                } else {
                    room.avatar = icon
                    ack(room, command.id, true, "Avatar updated.")
                    broadcast()
                }
            }
            "vote", "unvote" -> {
                if (sharedRequests(nativeState.value).none { it.videoId == command.itemId }) {
                    ack(room, command.id, false, "This request is no longer up next.")
                } else {
                    if (command.action == "vote") room.votes.add(command.itemId) else room.votes.remove(command.itemId)
                    ack(room, command.id, true, "Vote updated.")
                    broadcast()
                }
            }
            "queue" -> queue(room, command)
        }
    }

    private fun search(room: Room, command: RemoteGuestProtocol.Command) {
        val now = elapsedRealtime()
        if (command.query.isBlank()) {
            ack(room, command.id, false, "Enter a song or artist.")
            return
        }
        if (room.loading || (room.lastSearchMs != 0L && now - room.lastSearchMs < 1800)) {
            ack(room, command.id, false, "Please wait a moment before searching again.")
            return
        }
        room.lastSearchMs = now
        room.query = command.query
        room.results = emptyMap()
        room.loading = true
        room.error = ""
        room.message = "Searching songs…"
        publish(room)
        ack(room, command.id, true, "Searching songs.")
        room.searchJob = scope.launch {
            // This path is the existing anonymous metadata search. It cannot
            // browse library, likes, downloads or recommendations.
            val result = try {
                withTimeoutOrNull(12_000) {
                    findSongs(command.query)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!active(room)) return@launch
            room.results = result.orEmpty().filter { RemoteGuestProtocol.publicTrackId(it.videoId) }
                .take(24).map {
                    it.copy(title = it.title.take(180), artist = it.artist.take(180),
                        thumbnailUrl = null, fromAutoplay = false)
                }.associateBy { it.videoId }
            room.loading = false
            room.error = if (result == null) "Search is unavailable. Try again." else ""
            room.message = if (result != null && room.results.isEmpty()) "No matching songs." else ""
            publish(room)
        }
    }

    private fun upcoming(state: ListenTogether.State) =
        state.queue.items.drop(jamStartIndex(state.queue, state.playback))

    private fun queue(room: Room, command: RemoteGuestProtocol.Command) {
        val state = nativeState.value
        val track = room.results[command.itemId] ?: suggestions(state).firstOrNull { it.videoId == command.itemId }
        val alternatives = room.results.values.filter {
            track != null && track.artist.isNotBlank() && it.artist.equals(track.artist, true) &&
                it.videoId != track.videoId
        }.take(6)
        if (track == null || !RemoteGuestProtocol.publicTrackId(track.videoId)) {
            ack(room, command.id, false, "Choose a song from your current results.")
            return
        }
        if (room.requests >= RemoteGuestProtocol.MaxRequests || room.requestJob?.isActive == true) {
            ack(room, command.id, false, "Request limit reached or another request is pending.")
            return
        }
        if (track.videoId in uncertainTrackIds || uncertainTrackIds.size >= 100) {
            ack(room, command.id, false, "A previous request was not confirmed. Ask the host before requesting it again.")
            return
        }
        if (upcoming(state).size >= 25 || upcoming(state).any { it.videoId == track.videoId } ||
            state.playback.track?.videoId == track.videoId || !pendingTrackIds.add(track.videoId)) {
            ack(room, command.id, false, "This song is already playing or queued, or the queue is full.")
            return
        }
        room.requestJob = scope.launch {
            var submitted = false
            var echoed = false
            try {
                if (!active(room)) return@launch
                val before = nativeState.value.queue.seq
                submitted = true
                appendToNativeQueue(track)
                val confirmed = withTimeoutOrNull(confirmationTimeoutMs) {
                    nativeState.first { next ->
                        !active(room) || (next.queue.seq > before &&
                            (upcoming(next).any { it.videoId == track.videoId } ||
                                next.playback.track?.videoId == track.videoId))
                    }
                }
                if (!active(room)) return@launch
                if (confirmed != null) {
                    echoed = true
                    room.requests++
                    room.confirmed += track
                    if (alternatives.isNotEmpty()) room.picks[track.videoId] = alternatives
                    ack(room, command.id, true, "Added to the shared queue.")
                    broadcast()
                } else {
                    ack(room, command.id, false, "No queue confirmation yet. Ask the host before retrying.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (active(room)) ack(room, command.id, false, "No queue confirmation yet. Ask the host before retrying.")
            } finally {
                if (submitted && !echoed && uncertaintyIdentity == room.identity) {
                    uncertainTrackIds.add(track.videoId)
                }
                pendingTrackIds.remove(track.videoId)
            }
        }
    }
}

/** App-facing singleton. No relay socket is opened until the host explicitly invites a guest. */
internal object RemoteJamGuests {
    private val controller = RemoteJamGuestController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        nativeState = ListenTogether.state,
        nativeServer = ListenTogether::activePartyServerBase,
        findSongs = { query ->
            YtMusicRepository.searchPage(query, SearchFilter.SONGS, anonymous = true)
                .getOrNull()?.rows?.mapNotNull {
                    when (it) {
                        is SearchResult.Track -> it.song
                        is SearchResult.TopTrack -> it.song
                        is SearchResult.Browse -> null
                    }
                }?.filterNot { com.music.bitchord.playback.ArtistBlocks.matches(it) }?.map { it.toPartyTrack(0L) }
        },
        appendToNativeQueue = { track -> ListenTogether.queueAdd(listOf(track), playNext = false) },
    )
    val guests = controller.guests
    val notice = controller.notice
    fun start() = controller.start()
    fun stop(id: String) = controller.stop(id)
    fun stopAll() = controller.stopAll()
}

/** Position updates can arrive without a new queue snapshot. */
internal fun jamStartIndex(queue: PartyQueue, playback: PartyPlayback): Int {
    val playing = partyQueueIndexOf(queue, playback, playback.track?.videoId)
    val index = when {
        playing >= 0 -> playing
        playback.queueSeq == queue.seq && playback.queueIndex in queue.items.indices -> playback.queueIndex
        else -> queue.index
    }
    return index.coerceIn(-1, queue.items.lastIndex) + 1
}
