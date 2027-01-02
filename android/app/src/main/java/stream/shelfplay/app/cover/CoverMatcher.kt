package stream.shelfplay.app.cover

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import stream.shelfplay.app.data.AlbumResult
import stream.shelfplay.app.data.Catalog
import stream.shelfplay.app.data.MusicService
import stream.shelfplay.app.data.ScanSource
import stream.shelfplay.app.data.TextNormalizer
import kotlin.math.abs

data class CoverMatchOutcome(
    val best: AlbumResult,
    val confidence: Double,
    val alternatives: List<AlbumResult>,
    val note: String,
)

class CoverMatchException(message: String) : Exception(message)

/**
 * Cover recognition, following the iPhone app's pipeline:
 * 1. ML Kit reads the text on the sleeve (on-device).
 * 2. The most prominent lines become artist/title hypotheses.
 * 3. Hypotheses are searched in the catalogue for the user's service: Apple Music (albums, and albums via
 *    matching songs) if they chose it, otherwise MusicBrainz.
 * 4. Candidates are ranked by how well they agree with the text printed on the sleeve.
 * 5. Opt-in: if that isn't confident, Gemini reads the photo and its reading joins the hypotheses.
 */
class CoverMatcher(
    private val cloudEnabled: Boolean,
    private val geminiKey: String,
    private val adminCode: String,
    private val service: MusicService,
) {
    private fun log(s: String) = Log.d("ShelfPlayCover", s)

    private data class Candidate(val album: AlbumResult, val score: Double)

    suspend fun identify(photo: Bitmap, frame: FrameHint?, progress: (String) -> Unit): CoverMatchOutcome {
        progress("Reading the cover…")
        val cover = CoverImage.cropToFrame(photo, frame)
        var lines = CoverImage.recognizeText(cover)
        if (lines.isEmpty()) lines = CoverImage.recognizeText(photo)
        log("OCR: ${lines.joinToString(" | ") { it.text }}")
        val ocr = lines.flatMap { TextNormalizer.tokens(it.text) }.toSet()

        var guesses = heuristicGuesses(lines)
        var ranked = emptyList<Candidate>()
        if (lines.isNotEmpty()) {
            progress("Searching the catalogue…")
            ranked = rank(search(guesses, lines, onDevice = true), guesses, ocr)
        }
        var usedCloud = false
        var cloudError: String? = null
        val confident = ranked.isNotEmpty() && ranked[0].score >= 0.6
        if (!confident && cloudEnabled && CloudReader.isConfigured(geminiKey, adminCode)) {
            progress("Asking Gemini…")
            try {
                val g = CloudReader.read(CoverImage.jpegBase64(cover), geminiKey, adminCode)
                log("Gemini: ${g.artist} / ${g.title}")
                guesses = (listOf(g) + guesses).distinctBy { TextNormalizer.albumKey(it.artist, it.title) }
                val extra = search(listOf(g), lines, onDevice = false)
                // Gemini saw the picture, so its reading also counts as printed text.
                val ocrPlus = ocr + TextNormalizer.tokens("${g.artist} ${g.title}")
                ranked = rank(merge(ranked.map { it.album } + extra), guesses, ocrPlus)
                usedCloud = true
            } catch (e: Exception) {
                cloudError = e.message
                log("Gemini failed: ${e.message}")
            }
        }
        if (ranked.isEmpty()) {
            val why = when {
                cloudError != null -> cloudError
                lines.isEmpty() -> "No readable text on this cover. Try the barcode, or search by name."
                else -> "Couldn’t match “${lines.take(2).joinToString(" / ") { it.text }}”. Try the barcode, or search by name."
            }
            throw CoverMatchException(why)
        }
        ranked.take(6).forEach { log("Candidate ${it.album.artist} — ${it.album.name}: ${"%.3f".format(it.score)}") }

        val best = ranked[0].album.copy(source = ScanSource.cover)
        val alternatives = ranked.drop(1).take(5).map { it.album.copy(source = ScanSource.cover) }
        val note = when {
            usedCloud -> "Identified with Gemini"
            ranked[0].score < 0.45 -> "Best guess from the cover text — check below if it’s wrong"
            else -> "Identified from the cover text"
        }
        return CoverMatchOutcome(best, ranked[0].score, alternatives, note)
    }

    // Hypotheses ------------------------------------------------------------------------------

    /** The two most prominent lines, in both orders. */
    private fun heuristicGuesses(lines: List<OCRLine>): List<AlbumGuess> {
        val prominent = lines.take(4).map { it.text }
        val first = prominent.firstOrNull() ?: return emptyList()
        if (prominent.size < 2) return listOf(AlbumGuess(first, first))
        return listOf(AlbumGuess(first, prominent[1]), AlbumGuess(prominent[1], first))
    }

    private fun term(g: AlbumGuess) = if (g.artist == g.title) g.artist else "${g.artist} ${g.title}"

    private suspend fun search(guesses: List<AlbumGuess>, lines: List<OCRLine>, onDevice: Boolean): List<AlbumResult> = coroutineScope {
        val albumTerms = guesses.take(3).map(::term).toMutableList()
        guesses.firstOrNull()?.title?.takeIf { it.isNotBlank() && it !in albumTerms }?.let { albumTerms += it }
        if (onDevice) albumTerms += lines.take(3).joinToString(" ") { it.text }
        val primary = guesses.firstOrNull { TextNormalizer.normalize(it.artist) != TextNormalizer.normalize(it.title) } ?: guesses.firstOrNull()
        val found = if (service == MusicService.AppleMusic) {
            (albumTerms.distinct().map { t -> async { Catalog.appleMusicAlbums(t, 5) } } +
                listOfNotNull(primary?.let { p -> async { Catalog.appleMusicAlbumsViaSongs(term(p)) } })).awaitAll().flatten()
        } else {
            // One request a second: the best few readings, then whatever words are on the sleeve.
            guesses.take(2).filter { TextNormalizer.normalize(it.artist) != TextNormalizer.normalize(it.title) }
                .flatMap { Catalog.musicBrainzAlbumsLike(it.artist, it.title) }
                .ifEmpty { albumTerms.distinct().take(2).flatMap { Catalog.musicBrainzAlbums(it, 5) } }.ifEmpty {
                Catalog.musicBrainzAlbumsAnyOf(lines.take(6).flatMap { TextNormalizer.tokens(it.text) }.distinct())
            }
        }
        log("Catalogue candidates: ${found.size} from $albumTerms")
        merge(found)
    }

    private fun merge(albums: List<AlbumResult>): List<AlbumResult> {
        val byKey = LinkedHashMap<String, AlbumResult>()
        for (a in albums) {
            val key = a.appleMusicID?.let { "am:$it" } ?: TextNormalizer.albumKey(a.artist, a.name)
            byKey[key] = byKey[key]?.merge(a) ?: a
        }
        return byKey.values.toList()
    }

    private fun rank(albums: List<AlbumResult>, guesses: List<AlbumGuess>, ocr: Set<String>) =
        albums.map { Candidate(it, textScore(it, guesses, ocr)) }.sortedByDescending { it.score }

    // Text scoring (same weights as iOS) ------------------------------------------------------

    private val editionWords = setOf(
        "original", "soundtrack", "motion", "picture", "from", "music", "edition", "deluxe", "remastered",
        "remaster", "version", "expanded", "anniversary", "recording", "cast", "ost", "score", "film", "feat",
    )

    private fun coreTokens(s: String) = TextNormalizer.tokens(s).filter { it !in editionWords }

    /** Fraction of [needle] tokens found in [haystack] (fuzzy for long words). */
    private fun containment(needle: List<String>, haystack: Set<String>): Double {
        if (needle.isEmpty()) return 0.0
        val hits = needle.count { t ->
            t in haystack || (t.length >= 4 && haystack.any { abs(it.length - t.length) <= 1 && TextNormalizer.levenshtein(it, t) <= 1 })
        }
        return hits.toDouble() / needle.size
    }

    fun textScore(a: AlbumResult, guesses: List<AlbumGuess>, ocr: Set<String>): Double {
        // "Miles Davis • Kind of Blue" is no better a match than "Kind of Blue" for repeating the artist.
        val titleTokens = coreTokens(a.name).let { all -> (all - coreTokens(a.artist).toSet()).ifEmpty { all } }
        val isVarious = TextNormalizer.isVariousArtists(a.artist)
        val segments = TextNormalizer.artistSegments(a.artist)

        val titleOnCover = containment(titleTokens, ocr)
        val artistOnCover = if (isVarious) 0.5 else segments.maxOfOrNull { containment(coreTokens(it), ocr) } ?: 0.0

        val titleSet = titleTokens.toSet()
        val agreement = guesses.take(3).mapIndexed { i, g ->
            val gTitle = coreTokens(g.title)
            val t = if (gTitle.isEmpty()) 0.0 else maxOf(containment(gTitle, titleSet), containment(titleTokens, gTitle.toSet()))
            val gArtist = coreTokens(g.artist)
            val selfTitledGuess = guesses.size > 1 && TextNormalizer.normalize(g.artist) == TextNormalizer.normalize(g.title)
            val ar = if (isVarious || selfTitledGuess) 0.5 else segments.maxOfOrNull { seg ->
                val segTokens = coreTokens(seg)
                maxOf(containment(gArtist, segTokens.toSet()), containment(segTokens, gArtist.toSet()))
            } ?: 0.0
            (0.7 * t + 0.3 * ar) * (if (i == 0) 1.0 else 0.85)
        }.maxOrNull() ?: 0.0

        var score = 0.35 * titleOnCover + 0.15 * artistOnCover + 0.5 * agreement
        val words = TextNormalizer.allWords("${a.name} ${a.artist}")
        val variantHits = words.intersect(TextNormalizer.variantWords)
        if (variantHits.isNotEmpty() && variantHits.intersect(ocr).isEmpty()) score -= 0.3
        // Prefer the plain album over deluxe/remaster editions the sleeve doesn't mention.
        val qualifiers = (TextNormalizer.allWords(a.name) - TextNormalizer.tokens(a.name).toSet() - ocr).size
        score -= minOf(0.06, 0.02 * qualifiers)
        val top = guesses.firstOrNull()
        if (segments.isNotEmpty() && TextNormalizer.normalize(a.name) == TextNormalizer.normalize(a.artist) &&
            top != null && TextNormalizer.normalize(top.title) != TextNormalizer.normalize(top.artist)) score -= 0.2
        return score.coerceIn(0.0, 1.0)
    }
}
