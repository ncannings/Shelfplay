package stream.shelfplay.app.data

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import stream.shelfplay.app.BuildConfig
import java.net.HttpURLConnection
import java.net.URL

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}

private fun isLinkTo(url: String, vararg hosts: String): Boolean =
    runCatching { java.net.URI(url) }.getOrNull()?.let {
        it.scheme.equals("https", ignoreCase = true) && it.userInfo == null && it.host?.lowercase() in hosts
    } ?: false

/** Decodes a JSON array of albums, skipping malformed entries rather than losing the whole list. */
fun decodeAlbums(text: String): List<AlbumResult> =
    runCatching { json.parseToJsonElement(text) as kotlinx.serialization.json.JsonArray }.getOrNull()
        ?.mapNotNull { runCatching { json.decodeFromJsonElement(AlbumResult.serializer(), it) }.getOrNull() }
        // Family records come from other devices, and these links get opened: keep only the real services.
        ?.map {
            it.copy(
                spotifyURI = it.spotifyURI?.takeIf { u -> spotifyContentURL(u) != null },
                playlistURI = it.playlistURI?.takeIf { u -> spotifyContentURL(u) != null },
                playlistURL = it.playlistURL?.takeIf { u -> isLinkTo(u, "open.spotify.com") },
                appleMusicURL = it.appleMusicURL?.takeIf { u -> isLinkTo(u, "music.apple.com", "geo.music.apple.com", "itunes.apple.com") },
            )
        }
        // Records without a Spotify URI can't hold Spotify metadata. Record that now, so linking one
        // to Spotify later doesn't make its own title and cover look ambiguous.
        ?.map { if (it.catalogueSource == null && it.spotifyURI == null) it.copy(catalogueSource = "other") else it }
        ?: emptyList()

object Http {
    val userAgent = "ShelfPlay-Android/${BuildConfig.VERSION_NAME} (https://github.com/ncannings/Shelfplay)"

    fun url(base: String, query: Map<String, String> = emptyMap()): String {
        val b = Uri.parse(base).buildUpon()
        query.forEach { (k, v) -> b.appendQueryParameter(k, v) }
        return b.build().toString()
    }

    /** GET returning the body on HTTP 200, else null. Never throws. */
    suspend fun get(url: String, timeoutMs: Int = 8000, headers: Map<String, String> = emptyMap()): String? =
        fetch(url, timeoutMs, headers).second

    /** GET returning (status, body); the body only on HTTP 200, status 0 on network failure. */
    suspend fun fetch(url: String, timeoutMs: Int = 8000, headers: Map<String, String> = emptyMap()): Pair<Int, String?> =
        withContext(Dispatchers.IO) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                val code = c.responseCode
                if (code != 200) { Log.w("ShelfPlay", "HTTP $code from ${c.url.host}${c.url.path}"); c.disconnect(); return@withContext code to null }
                code to c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
            } catch (e: Exception) {
                Log.w("ShelfPlay", "Request failed ${runCatching { URL(url).host }.getOrNull()}: ${e.message}")
                0 to null
            }
        }

    /** POST a JSON body. Returns (status, body); status 0 on network failure. */
    suspend fun postJson(url: String, body: String, timeoutMs: Int = 10000, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Content-Type", "application/json")
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                c.disconnect()
                code to text
            } catch (e: Exception) {
                0 to (e.message ?: "Network error")
            }
        }
}
