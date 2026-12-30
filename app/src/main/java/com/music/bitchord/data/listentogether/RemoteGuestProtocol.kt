package com.music.bitchord.data.listentogether

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A controller invite is a bearer capability, never a Listen Together membership token. */
internal object RemoteGuestProtocol {
    const val RelayOrigin = "https://ride-companion-music-relay.sapplegater.workers.dev"
    const val MaxFrame = 128 * 1024
    const val MaxCommands = 2048
    const val MaxRequests = 20
    const val MaxGuests = 5
    const val LifeSeconds = 6 * 60 * 60L
    private val random = SecureRandom()
    private val tokenPattern = Regex("[A-Za-z0-9_-]+")
    private val idPattern = Regex("[A-Za-z0-9_-]{1,80}")
    private val trackIdPattern = Regex("[A-Za-z0-9_-]{11}")

    fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)
    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun decode(value: String): ByteArray {
        require(value.matches(tokenPattern))
        return Base64.getUrlDecoder().decode(value).also { require(encode(it) == value) }
    }

    fun newToken() = encode(randomBytes(32))
    fun guestLink(roomId: String, key: ByteArray, origin: String = RelayOrigin): String {
        require(decode(roomId).size == 32 && key.size == 32)
        return "$origin/r/$roomId?mode=jam#key=${encode(key)}"
    }

    fun encrypt(message: JsonObject, key: ByteArray): String {
        require(key.size == 32)
        val nonce = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val ciphertext = cipher.doFinal(message.toString().toByteArray(Charsets.UTF_8))
        return buildJsonObject {
            put("v", 1)
            put("n", encode(nonce))
            put("c", encode(ciphertext))
        }.toString().also { require(it.length <= MaxFrame) }
    }

    private fun string(value: JsonObject, name: String): String? =
        (value[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun decrypt(envelope: String, key: ByteArray): JsonObject? = runCatching {
        require(key.size == 32 && envelope.length <= MaxFrame)
        val objectValue = Json.parseToJsonElement(envelope) as JsonObject
        require(objectValue.keys == setOf("v", "n", "c") && objectValue["v"] == JsonPrimitive(1))
        val nonce = decode(requireNotNull(string(objectValue, "n")))
        val ciphertext = decode(requireNotNull(string(objectValue, "c")))
        require(nonce.size == 12 && ciphertext.size in 16..MaxFrame)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        Json.parseToJsonElement(cipher.doFinal(ciphertext).toString(Charsets.UTF_8)) as JsonObject
    }.getOrNull()

    data class Command(val id: String, val action: String, val query: String = "", val itemId: String = "")

    /** Every action not on this list is denied, not delegated to the host's controller. */
    fun parseCommand(value: JsonObject): Command? {
        if (value["v"] != JsonPrimitive(1) || string(value, "type") != "command") return null
        val id = string(value, "id")?.takeIf { it.matches(idPattern) } ?: return null
        val action = string(value, "action")?.takeIf { it.length in 1..32 } ?: return null
        return Command(
            id,
            action,
            string(value, "query").orEmpty().take(120).trim(),
            string(value, "itemId").orEmpty().take(128),
        )
    }

    fun permitted(command: Command) = command.action in setOf("state", "search", "queue", "category", "avatar", "vote", "unvote")
    fun publicTrackId(id: String) = id.matches(trackIdPattern)

    fun ack(id: String, ok: Boolean, message: String) = buildJsonObject {
        put("v", 1)
        put("type", "ack")
        put("id", id)
        put("ok", ok)
        put("message", message)
    }
}
