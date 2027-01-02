package stream.shelfplay.app.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.log10

/**
 * Unauthenticated catalogue lookups: MusicBrainz, Cover Art Archive and the iTunes Search API
 * (whose album IDs are Apple Music catalogue IDs, so no MusicKit developer token is needed).
 */
object Catalog {
    val storefront: String get() = (Locale.getDefault().country.ifEmpty { "US" }).lowercase()

    // MusicBrainz -------------------------------------------------------------------------------

    private val turnstile = Mutex()
    private var nextRequest = 0L

    /** MusicBrainz allows about one request a second, and when busy asks clients to try again a second later. */
    private suspend fun musicBrainz(path: String, query: Map<String, String>, timeoutMs: Int = 8000): String? {
        repeat(8) {
            turnstile.withLock {
                delay(nextRequest - System.currentTimeMillis())
                nextRequest = System.currentTimeMillis() + 1100
            }
            val (status, body) = Http.fetch(Http.url("https://musicbrainz.org/ws/2/$path", query + ("fmt" to "json")), timeoutMs)
            if (body != null) return body
            if (status != 503) return null
        }
        return null
    }

    @Serializable private data class MBCredit(val name: String = "")
    @Serializable private data class MBLabel(val name: String? = null)
    @Serializable private data class MBLabelInfo(val label: MBLabel? = null)
    @Serializable private data class MBMedia(val format: String? = null, @SerialName("track-count") val trackCount: Int? = null)
    @Serializable private data class MBRel(
        val id: String, val title: String = "", val date: String? = null, val country: String? = null,
        @SerialName("artist-credit") val artistCredit: List<MBCredit>? = null,
        @SerialName("label-info") val labelInfo: List<MBLabelInfo>? = null,
        @SerialName("track-count") val trackCount: Int? = null,
        val media: List<MBMedia>? = null,
    )
    @Serializable private data class MBSearch(val releases: List<MBRel>? = null)

    /** Unique (by title+artist) releases for a barcode; null if MusicBrainz couldn't be reached. */
    suspend fun musicBrainzReleases(barcode: String): List<MBRelease>? {
        val body = musicBrainz("release/", mapOf("query" to "barcode:$barcode", "limit" to "10"))
            ?: return null
        val s = runCatching { json.decodeFromString<MBSearch>(body) }.getOrNull() ?: return null
        val seen = HashSet<String>()
        return (s.releases ?: emptyList()).mapNotNull { r ->
            val rel = MBRelease(
                mbid = r.id, title = r.title, artist = r.artistCredit?.firstOrNull()?.name ?: "",
                year = (r.date ?: "").take(4), country = r.country ?: "",
                label = r.labelInfo?.firstOrNull()?.label?.name ?: "",
                trackCount = r.trackCount ?: (r.media ?: emptyList()).sumOf { it.trackCount ?: 0 },
                format = r.media?.firstOrNull()?.format ?: "",
            )
            if (seen.add((rel.title + "|" + rel.artist).lowercase())) rel else null
        }
    }

    @Serializable private data class MBRecording(val title: String? = null, @SerialName("artist-credit") val artistCredit: List<MBCredit>? = null)
    @Serializable private data class MBTrack(val title: String? = null, val position: Int? = null, val recording: MBRecording? = null)
    @Serializable private data class MBTrackMedia(val position: Int? = null, val tracks: List<MBTrack>? = null)
    @Serializable private data class MBReleaseDetail(val media: List<MBTrackMedia>? = null, @SerialName("artist-credit") val artistCredit: List<MBCredit>? = null)

    suspend fun musicBrainzTracks(mbid: String): List<MatchedTrack> {
        val body = musicBrainz("release/$mbid", mapOf("inc" to "recordings artist-credits"), 10000)
            ?: return emptyList()
        val r = runCatching { json.decodeFromString<MBReleaseDetail>(body) }.getOrNull() ?: return emptyList()
        return (r.media ?: emptyList()).flatMap { m ->
            (m.tracks ?: emptyList()).map { t ->
                MatchedTrack(
                    title = t.title ?: t.recording?.title ?: "",
                    artist = t.recording?.artistCredit?.firstOrNull()?.name ?: r.artistCredit?.firstOrNull()?.name ?: "",
                    disc = m.position, position = t.position,
                )
            }
        }
    }

    @Serializable private data class RGCredit(val name: String = "", val joinphrase: String = "")
    @Serializable private data class RGRelease(val id: String = "")
    @Serializable private data class RG(
        val id: String, val title: String = "", @SerialName("first-release-date") val date: String = "",
        @SerialName("artist-credit") val credit: List<RGCredit> = emptyList(), val releases: List<RGRelease> = emptyList(),
        @SerialName("secondary-types") val secondary: List<String> = emptyList(),
    )
    @Serializable private data class RGSearch(@SerialName("release-groups") val groups: List<RG> = emptyList())

    // Album search for people who don't use Apple Music. Covers come from the Cover Art Archive.

    /** Every word has to appear in the album title or the artist. */
    suspend fun musicBrainzAlbums(term: String, limit: Int = 10): List<AlbumResult> {
        val words = TextNormalizer.tokens(term).take(8)
        return musicBrainzAlbums(words.joinToString(" AND ") { "(releasegroup:$it OR artist:$it)" }, words, limit)
    }

    /** At least one title word and one artist word are among [words] (for noisy cover text). */
    suspend fun musicBrainzAlbumsAnyOf(words: List<String>, limit: Int = 10): List<AlbumResult> {
        val some = words.take(12)
        if (some.isEmpty()) return emptyList()
        fun any(field: String) = some.joinToString(" OR ", "(", ")") { "$field:$it" }
        return musicBrainzAlbums(any("releasegroup") + " AND " + any("artist"), some, limit)
    }

    /** For text read from a cover: allows small spelling mistakes in both. */
    suspend fun musicBrainzAlbumsLike(artist: String, title: String, limit: Int = 5): List<AlbumResult> {
        val a = TextNormalizer.tokens(artist).take(5)
        val t = TextNormalizer.tokens(title).take(6)
        if (a.isEmpty() || t.isEmpty()) return emptyList()
        fun all(field: String, words: List<String>) = words.map { "$field:$it${if (it.length >= 3) "~" else ""}" }
        return musicBrainzAlbums((all("artist", a) + all("releasegroup", t)).joinToString(" AND "), a + t, limit)
    }

    private suspend fun musicBrainzAlbums(query: String, words: List<String>, limit: Int): List<AlbumResult> {
        if (query.isEmpty()) return emptyList()
        val body = musicBrainz("release-group", mapOf("query" to query, "limit" to "25")) ?: return emptyList()
        return rankReleaseGroups(body, words, limit)
    }

    /**
     * MusicBrainz ranks tributes and compilations first. The album people mean has the fewest extra
     * words and has been released the most often.
     */
    internal fun rankReleaseGroups(body: String, words: List<String>, limit: Int): List<AlbumResult> {
        val groups = runCatching { json.decodeFromString<RGSearch>(body) }.getOrNull()?.groups ?: return emptyList()
        val wanted = words.toSet()
        return groups.map { g ->
            val artist = g.credit.joinToString("") { it.name + it.joinphrase }
            val own = TextNormalizer.tokens("${g.title} $artist").toSet()
            val fit = if (own.isEmpty()) 0.0 else own.count { w ->
                w in wanted || (w.length >= 4 && wanted.any { TextNormalizer.levenshtein(it, w) <= 1 })
            }.toDouble() / own.size
            val score = 2 * fit + log10(1.0 + g.releases.size) / 2 - if (g.secondary.isEmpty()) 0.0 else 0.5
            score to AlbumResult(
                name = g.title, artist = artist, year = g.date.take(4), catalogueSource = "other", artworkSource = "other",
                image = "https://coverartarchive.org/release-group/${g.id}/front-250",
                imageLarge = "https://coverartarchive.org/release-group/${g.id}/front-500",
            )
        }.sortedByDescending { it.first }.take(limit).map { it.second }
    }

    @Serializable private data class CAAImage(val front: Boolean = false, val thumbnails: Map<String, String>? = null)
    @Serializable private data class CAA(val images: List<CAAImage> = emptyList())

    /** (small, large) front-cover URLs from the Cover Art Archive. */
    suspend fun coverArt(mbid: String): Pair<String, String>? {
        val body = Http.get("https://coverartarchive.org/release/$mbid/", 5000) ?: return null
        val t = runCatching { json.decodeFromString<CAA>(body) }.getOrNull()?.images?.firstOrNull { it.front }?.thumbnails ?: return null
        val small = (t["250"] ?: t["small"])?.replace("http://", "https://") ?: return null
        val large = (t["500"] ?: t["large"])?.replace("http://", "https://") ?: return null
        return small to large
    }

    // iTunes / Apple Music catalogue --------------------------------------------------------------

    @Serializable private data class ITItem(
        val wrapperType: String? = null, val collectionId: Long? = null, val collectionName: String? = null,
        val artistName: String? = null, val artworkUrl100: String? = null, val releaseDate: String? = null,
        val trackCount: Int? = null, val collectionViewUrl: String? = null, val trackId: Long? = null,
        val trackName: String? = null, val trackNumber: Int? = null, val discNumber: Int? = null,
        val trackTimeMillis: Int? = null,
    )
    @Serializable private data class ITResponse(val results: List<ITItem> = emptyList())

    private fun albumResult(i: ITItem): AlbumResult? {
        val id = i.collectionId ?: return null
        val name = i.collectionName ?: return null
        return AlbumResult(
            catalogueSource = "other", artworkSource = "other",
            name = name.replace(" - Single", "").replace(" - EP", ""),
            artist = i.artistName ?: "",
            year = (i.releaseDate ?: "").take(4),
            appleMusicID = id.toString(),
            appleMusicURL = i.collectionViewUrl,
            image = i.artworkUrl100?.replace("100x100bb", "300x300bb"),
            imageLarge = i.artworkUrl100?.replace("100x100bb", "600x600bb"),
            totalTracks = i.trackCount,
        )
    }

    private suspend fun itunes(base: String, q: Map<String, String>): ITResponse? =
        Http.get(Http.url(base, q + ("country" to storefront)), 6000)?.let { runCatching { json.decodeFromString<ITResponse>(it) }.getOrNull() }

    suspend fun appleMusicAlbums(term: String, limit: Int = 5): List<AlbumResult> {
        if (term.isBlank()) return emptyList()
        return itunes("https://itunes.apple.com/search", mapOf("term" to term, "entity" to "album", "limit" to "$limit"))
            ?.results?.mapNotNull(::albumResult) ?: emptyList()
    }

    /** Albums containing songs that match [term]: finds an album when its title alone searches poorly. */
    suspend fun appleMusicAlbumsViaSongs(term: String, maxAlbums: Int = 6): List<AlbumResult> {
        if (term.isBlank()) return emptyList()
        val ids = itunes("https://itunes.apple.com/search", mapOf("term" to term, "entity" to "song", "limit" to "20"))
            ?.results?.mapNotNull { it.collectionId }?.distinct()?.take(maxAlbums) ?: return emptyList()
        return appleMusicAlbums(ids)
    }

    suspend fun appleMusicAlbums(ids: List<Long>): List<AlbumResult> {
        if (ids.isEmpty()) return emptyList()
        val albums = itunes("https://itunes.apple.com/lookup", mapOf("id" to ids.joinToString(",")))
            ?.results?.filter { it.wrapperType == "collection" }?.mapNotNull(::albumResult) ?: return emptyList()
        return ids.mapNotNull { id -> albums.firstOrNull { it.appleMusicID == id.toString() } }
    }

    suspend fun appleMusicAlbum(artist: String, title: String): AlbumResult? {
        val results = appleMusicAlbums("$artist $title", 5)
        val wantArtist = TextNormalizer.normalize(artist)
        val wantTitle = TextNormalizer.normalize(title)
        return results.firstOrNull { TextNormalizer.normalize(it.artist) == wantArtist && TextNormalizer.normalize(it.name) == wantTitle }
            ?: results.firstOrNull { val a = TextNormalizer.normalize(it.artist); a.contains(wantArtist) || wantArtist.contains(a) }
            ?: results.firstOrNull()
    }

    suspend fun appleMusicAlbum(upc: String): AlbumResult? =
        itunes("https://itunes.apple.com/lookup", mapOf("upc" to upc, "entity" to "album"))
            ?.results?.firstOrNull { it.wrapperType == "collection" }?.let(::albumResult)

    suspend fun appleMusicTracks(albumID: String): List<TrackRow> =
        itunes("https://itunes.apple.com/lookup", mapOf("id" to albumID, "entity" to "song"))
            ?.results?.filter { it.wrapperType == "track" }
            ?.sortedWith(compareBy({ it.discNumber ?: 1 }, { it.trackNumber ?: 0 }))
            ?.map { TrackRow(it.trackNumber ?: 0, it.trackName ?: "", it.trackTimeMillis) }
            ?: emptyList()
}
