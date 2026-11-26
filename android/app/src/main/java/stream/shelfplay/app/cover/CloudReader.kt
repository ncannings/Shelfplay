package stream.shelfplay.app.cover

import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import stream.shelfplay.app.data.FamilySync
import stream.shelfplay.app.data.Http
import stream.shelfplay.app.data.json

/** An artist/title hypothesis for a photographed cover. */
data class AlbumGuess(val artist: String, val title: String)

class CloudException(message: String) : Exception(message)

/**
 * Opt-in cloud reading of a cover photo with Gemini: either the user's own API key (called directly,
 * the photo never touches the ShelfPlay worker) or, with the admin code, the worker's /api/vision.
 * Same prompt and models as the web app.
 */
object CloudReader {
    private const val PROMPT = "This is a vinyl record or CD album cover. Return ONLY a JSON object like {\"title\":\"...\",\"artist\":\"...\"}. No markdown, no code fences, no explanation."
    private val models = listOf("gemini-3-flash-preview", "gemini-2.5-flash")

    @Serializable private data class Reading(val title: String = "", val artist: String = "")

    fun isConfigured(geminiKey: String, adminCode: String) =
        geminiKey.isNotBlank() || (adminCode.isNotBlank() && FamilySync.isAvailable)

    suspend fun read(jpegBase64: String, geminiKey: String, adminCode: String): AlbumGuess {
        val text = if (geminiKey.isNotBlank()) gemini(jpegBase64, geminiKey.trim()) else worker(jpegBase64, adminCode.trim())
        val r = runCatching { json.decodeFromString<Reading>(text.trim().removePrefix("```json").removeSuffix("```")) }.getOrNull()
            ?: throw CloudException("Gemini gave an unreadable answer")
        if (r.title.isBlank() && r.artist.isBlank()) throw CloudException("Gemini couldn’t read this cover")
        return AlbumGuess(r.artist.trim(), r.title.trim())
    }

    private fun body(b64: String): String = buildJsonObject {
        putJsonArray("contents") {
            add(buildJsonObject {
                putJsonArray("parts") {
                    add(buildJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", b64) } })
                    add(buildJsonObject { put("text", PROMPT) })
                }
            })
        }
        putJsonObject("generationConfig") {
            put("maxOutputTokens", 256)
            put("responseMimeType", "application/json")
            putJsonObject("responseSchema") {
                put("type", "OBJECT")
                putJsonObject("properties") {
                    putJsonObject("title") { put("type", "STRING") }
                    putJsonObject("artist") { put("type", "STRING") }
                }
                putJsonArray("required") { add(kotlinx.serialization.json.JsonPrimitive("title")); add(kotlinx.serialization.json.JsonPrimitive("artist")) }
            }
            putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
        }
    }.toString()

    private suspend fun gemini(b64: String, key: String): String {
        val payload = body(b64)
        var lastError = "Gemini unavailable — try again shortly"
        for (attempt in 0 until 3) {
            if (attempt > 0) delay(2000L * attempt)
            val model = models[minOf(attempt, models.lastIndex)]
            val (code, text) = Http.postJson(
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", payload, 30000,
                headers = mapOf("x-goog-api-key" to key),
            )
            when {
                code == 503 -> { lastError = "Gemini is overloaded — try again in a moment"; continue }
                code == 429 -> {
                    if (text.contains("PerDay")) throw CloudException("Your Gemini key’s free daily quota is used up. Try again tomorrow.")
                    lastError = "Gemini rate limit — try again in a moment"; continue
                }
                code == 400 && text.contains("API_KEY") -> throw CloudException("Invalid Gemini API key. Check it in Settings.")
                code == 403 -> throw CloudException("Gemini API key not authorised. Check it in Settings.")
                code == 0 -> throw CloudException("No connection")
                code !in 200..299 -> throw CloudException("Gemini error $code")
            }
            val reply = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            partText(reply)?.let { return it }
        }
        throw CloudException(lastError)
    }

    private fun partText(reply: JsonObject?): String? = runCatching {
        reply!!["candidates"]!!.jsonArray[0].jsonObject["content"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.contentOrNull
    }.getOrNull()

    private suspend fun worker(b64: String, adminCode: String): String {
        val base = FamilySync.apiBase ?: throw CloudException("Cloud reading isn’t set up in this build")
        val payload = buildJsonObject { put("image_base64", b64) }.toString()
        val (code, text) = Http.postJson("$base/api/vision", payload, 35000, headers = mapOf("X-Admin-Code" to adminCode))
        val reply = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (code !in 200..299) throw CloudException(reply?.get("error")?.jsonPrimitive?.contentOrNull ?: "Cloud reading failed ($code)")
        return reply?.get("content")?.jsonPrimitive?.contentOrNull ?: throw CloudException("Cloud reading failed")
    }
}
