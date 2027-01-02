package stream.shelfplay.app.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import stream.shelfplay.app.BuildConfig
import java.security.SecureRandom

/**
 * Family shelf sync against the ShelfPlay worker (/api/library/save and /api/library/load).
 * Same JSON as the web and iOS apps, so a household can mix devices.
 */
object FamilySync {
    val apiBase: String?
        get() = BuildConfig.API_HOST.takeIf { it.isNotBlank() }
            ?.let { if (it.startsWith("http")) it.trimEnd('/') else "https://${it.trimEnd('/')}" }

    val isAvailable get() = apiBase != null

    fun generateCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = SecureRandom()
        return (1..8).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    class SyncException(message: String) : Exception(message)

    /** Members may use different music services, so only facts about the release are shared. */
    fun saveBody(code: String, library: List<AlbumResult>): JsonObject = buildJsonObject {
        put("family_code", code)
        putJsonArray("library_data") {
            library.forEach { album ->
                val a = album.keeping(null).copy(matchedTracks = null, totalTracks = null)
                add(JsonObject(json.encodeToJsonElement(AlbumResult.serializer(), a).jsonObject + ("id" to JsonPrimitive(a.libraryKey))))
            }
        }
    }

    suspend fun save(code: String, library: List<AlbumResult>): Int {
        val base = apiBase ?: throw SyncException("Family sync isn’t configured in this build.")
        val body = saveBody(code, library)
        val (status, text) = Http.postJson("$base/api/library/save", body.toString())
        if (status != 200) throw SyncException(text.ifBlank { "Sync failed" })
        return runCatching { json.parseToJsonElement(text).jsonObject["total"]?.jsonPrimitive?.int }.getOrNull() ?: library.size
    }

    suspend fun load(code: String): List<AlbumResult> {
        val base = apiBase ?: throw SyncException("Family sync isn’t configured in this build.")
        val text = Http.get(Http.url("$base/api/library/load", mapOf("family_code" to code)), 10000)
            ?: throw SyncException("Couldn’t load the family shelf")
        return decodeAlbums(text).map { it.keeping(null) }
    }
}
