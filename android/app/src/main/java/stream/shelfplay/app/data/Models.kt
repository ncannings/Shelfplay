package stream.shelfplay.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.time.Instant

@Serializable
enum class ScanSource { barcode, cover, search }

/** Each person uses one service. ShelfPlay shows that service's links and content only. */
enum class MusicService(val displayName: String) {
    AppleMusic("Apple Music"), Spotify("Spotify"), YouTubeMusic("YouTube Music")
}

/** One track from the physical release (MusicBrainz), matched against streaming catalogues. */
@Serializable
data class MatchedTrack(
    val title: String = "",
    val artist: String = "",
    val disc: Int? = null,
    val position: Int? = null,
    @SerialName("spotifyUri") val spotifyURI: String? = null,
    val spotifyName: String? = null,
    @SerialName("appleMusicId") val appleMusicID: String? = null,
    val found: Boolean = false,
)

/**
 * An identified album. JSON field names match the web app's and iOS app's library format,
 * so a family shelf is shared across the PWA, iPhone and Android.
 */
@Serializable
data class AlbumResult(
    val name: String = "",
    val artist: String = "",
    val year: String = "",
    @SerialName("uri") val spotifyURI: String? = null,
    @SerialName("appleMusicId") val appleMusicID: String? = null,
    @SerialName("appleMusicUrl") val appleMusicURL: String? = null,
    val image: String? = null,
    val imageLarge: String? = null,
    val catalogueSource: String? = null,
    val artworkSource: String? = null,
    val totalTracks: Int? = null,
    val barcode: String? = null,
    val mbid: String? = null,
    val mbTitle: String? = null,
    val mbTrackCount: Int? = null,
    val matchedTracks: List<MatchedTrack>? = null,
    @SerialName("trackUris") val trackURIs: List<String>? = null,
    @SerialName("playlistId") val playlistID: String? = null,
    @SerialName("playlistUri") val playlistURI: String? = null,
    @SerialName("playlistUrl") val playlistURL: String? = null,
    val source: ScanSource = ScanSource.barcode,
    val scannedAt: String = Instant.now().toString(),
) {
    val ambiguousSpotifyMetadata: Boolean
        get() = (catalogueSource != "other" && catalogueSource != "spotify" && spotifyURI != null) ||
            (catalogueSource == "spotify" && spotifyContentURL(spotifyURI) == null)
    val displayName: String get() = if (ambiguousSpotifyMetadata) "Saved release (rescan to confirm catalogue)" else name
    val displayArtist: String get() = if (ambiguousSpotifyMetadata) "" else artist
    val displayYear: String get() = if (ambiguousSpotifyMetadata) "" else year
    val spotifyAttributionURL: String?
        get() = if (catalogueSource == "spotify" || ambiguousSpotifyMetadata) spotifyContentURL(spotifyURI) else null
    fun displayArt(url: String?): String? {
        if (ambiguousSpotifyMetadata || url == null) return null
        if (catalogueSource == "spotify") return url.takeIf { artworkSource == "spotify" }
        val host = runCatching { java.net.URI(url).host?.lowercase() ?: "" }.getOrDefault("")
        return url.takeUnless { artworkSource == "spotify" || host == "scdn.co" || host.endsWith(".scdn.co") ||
            host == "spotifycdn.com" || host.endsWith(".spotifycdn.com") }
    }

    val libraryKey: String
        get() = spotifyURI
            ?: appleMusicID?.let { "applemusic:album:$it" }
            ?: "local:$artist:$name".lowercase()

    val scannedAtMillis: Long
        get() = runCatching { Instant.parse(scannedAt).toEpochMilli() }.getOrDefault(0L)

    /** Physical release differs from the streaming match (compilations, regional editions). */
    val mismatchDescription: String?
        get() {
            if (ambiguousSpotifyMetadata) return null
            val parts = mutableListOf<String>()
            if (mbTitle != null && TextNormalizer.normalize(mbTitle) != TextNormalizer.normalize(name)) {
                parts += "Your disc: “$mbTitle” — streaming match: “$name”"
            }
            val mb = mbTrackCount; val total = totalTracks
            if (mb != null && total != null && mb > 0 && total > 0 && kotlin.math.abs(mb - total) > 1) {
                parts += "Track count: $mb on your disc vs $total streaming"
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(". ")
        }

    fun isSameRecord(r: AlbumResult): Boolean {
        if (libraryKey == r.libraryKey) return true
        if (barcode != null && barcode == r.barcode) return true
        if (appleMusicID != null && appleMusicID == r.appleMusicID) return true
        return TextNormalizer.albumKey(artist, name) == TextNormalizer.albumKey(r.artist, r.name)
    }

    /** A copy without any other service's links, IDs, names or artwork. Null keeps facts about the release only. */
    fun keeping(service: MusicService?): AlbumResult {
        fun from(url: String?, vararg hosts: String): Boolean {
            val host = url?.let { runCatching { java.net.URI(it).host?.lowercase() }.getOrNull() } ?: return false
            return hosts.any { host == it || host.endsWith(".$it") }
        }
        var a = this
        fun dropArt() { a = a.copy(image = null, imageLarge = null, artworkSource = null) }
        if (service != MusicService.Spotify) {
            if (catalogueSource == "spotify" || ambiguousSpotifyMetadata) {
                a = a.copy(name = mbTitle ?: name, totalTracks = null)
                dropArt()
            }
            if (artworkSource == "spotify" || listOf(image, imageLarge).any { from(it, "scdn.co", "spotifycdn.com") }) dropArt()
            a = a.copy(
                catalogueSource = "other", spotifyURI = null, trackURIs = null, playlistID = null, playlistURI = null, playlistURL = null,
                matchedTracks = a.matchedTracks?.takeIf { t -> t.none { it.spotifyURI != null } },
            )
        }
        if (service != MusicService.AppleMusic) {
            if (appleMusicID != null && catalogueSource != "spotify") a = a.copy(totalTracks = null)
            if (listOf(image, imageLarge).any { from(it, "mzstatic.com") }) dropArt()
            a = a.copy(
                appleMusicID = null, appleMusicURL = null,
                matchedTracks = a.matchedTracks?.takeIf { t -> t.none { it.appleMusicID != null } },
            )
        }
        return a
    }

    /** Fill gaps in this result from another describing the same album. */
    fun merge(o: AlbumResult): AlbumResult =
        // A confirmed copy (rescan or family member) replaces withheld legacy details as a set.
        if (ambiguousSpotifyMetadata && o.catalogueSource != null && !o.ambiguousSpotifyMetadata) {
            copy(
                name = o.name, artist = o.artist, year = o.year, image = o.image, imageLarge = o.imageLarge,
                totalTracks = o.totalTracks, catalogueSource = o.catalogueSource, artworkSource = o.artworkSource,
                spotifyURI = o.spotifyURI ?: spotifyURI,
            ).fillGaps(o)
        } else fillGaps(o)

    private fun fillGaps(o: AlbumResult) = copy(
        spotifyURI = spotifyURI ?: o.spotifyURI,
        appleMusicID = appleMusicID ?: o.appleMusicID,
        appleMusicURL = appleMusicURL ?: o.appleMusicURL,
        image = if (image == null && imageLarge == null && catalogueSource == o.catalogueSource) o.image else image,
        imageLarge = if (image == null && imageLarge == null && catalogueSource == o.catalogueSource) o.imageLarge else imageLarge,
        artworkSource = if (image == null && imageLarge == null && catalogueSource == o.catalogueSource) o.artworkSource else artworkSource,
        totalTracks = totalTracks ?: o.totalTracks.takeIf { catalogueSource == o.catalogueSource },
        year = year.ifEmpty { if (catalogueSource == o.catalogueSource) o.year else "" },
        barcode = barcode ?: o.barcode,
        mbid = mbid ?: o.mbid,
        mbTitle = mbTitle ?: o.mbTitle,
        mbTrackCount = mbTrackCount ?: o.mbTrackCount,
        matchedTracks = matchedTracks ?: o.matchedTracks,
        trackURIs = trackURIs ?: o.trackURIs,
    )
}

fun spotifyContentURL(uri: String?): String? {
    val match = Regex("^spotify:(album|track|playlist):([A-Za-z0-9]{22})$").matchEntire(uri ?: "") ?: return null
    return "https://open.spotify.com/${match.groupValues[1]}/${match.groupValues[2]}"
}

/** A MusicBrainz release, used when a barcode maps to several editions. */
data class MBRelease(
    val mbid: String,
    val title: String,
    val artist: String,
    val year: String,
    val country: String,
    val label: String,
    val trackCount: Int,
    val format: String,
)

data class TrackRow(val number: Int, val title: String, val durationMs: Int?) {
    val duration: String
        get() = durationMs?.let { val s = it / 1000; "%d:%02d".format(s / 60, s % 60) } ?: ""
}

object TextNormalizer {
    private val stop = setOf("the", "a", "an", "of", "and")

    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase()

    /** Lowercased, accent-free, punctuation-free, with edition noise removed. */
    fun normalize(s: String): String {
        var t = fold(s)
        t = t.replace(Regex("[(\\[][^)\\]]*[)\\]]"), " ")
        t = t.replace(Regex("\\s-\\s.*(remaster|edition|deluxe|version|single|ep).*$"), " ")
        t = t.replace("&", " and ")
        t = t.replace(Regex("[^a-z0-9 ]"), " ")
        return t.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun tokens(s: String): List<String> =
        normalize(s).split(' ').filter { (it.length >= 2 || it.all(Char::isDigit)) && it.isNotEmpty() && it !in stop }

    /** Every word including bracketed qualifiers, e.g. "Rumours (Live)" → [rumours, live]. */
    fun allWords(s: String): Set<String> =
        fold(s).replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.length >= 2 }.toSet()

    fun albumKey(artist: String, title: String) = normalize(artist) + "|" + normalize(title)

    /** Token-overlap similarity in 0..1. */
    fun similarity(a: String, b: String): Double {
        val ta = tokens(a).toSet(); val tb = tokens(b).toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        return ta.intersect(tb).size.toDouble() / maxOf(ta.size, tb.size)
    }

    /** Credited names split into individual artists: "A & B, C feat. D" → [A, B, C, D]. */
    fun artistSegments(s: String): List<String> =
        s.replace(Regex("(?i)\\s*(,|&|\\band\\b|\\bfeat\\.?|\\bwith\\b|\\bx\\b)\\s*"), "|")
            .split('|').map { it.trim() }.filter { it.isNotEmpty() }

    fun isVariousArtists(s: String) = normalize(s).contains("various artists")

    /** Words marking a compilation, live album, cover version etc.: penalised unless printed on the sleeve. */
    val variantWords = setOf(
        "greatest", "hits", "best", "collection", "essential", "essentials", "anthology", "gold", "ultimate",
        "live", "broadway", "cast", "studio", "karaoke", "tribute", "instrumental", "lullaby", "lullabies", "piano",
        "quartet", "remix", "remixes", "covers", "performs", "reimagined", "acoustic", "sings", "musical",
    )

    fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /**
     * Search text for services that can only be searched (not looked up by ID): the artist is added
     * only when it's a single credited name, because long soundtrack credits drown the title.
     */
    fun searchQuery(album: AlbumResult): String {
        val title = album.name.replace(Regex("[()\\[\\]]"), " ")
        val single = artistSegments(album.artist).size == 1 && !isVariousArtists(album.artist)
        return (if (single) "${album.artist} $title" else title).split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }
}
