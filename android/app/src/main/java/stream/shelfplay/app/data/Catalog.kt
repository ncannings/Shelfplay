package stream.shelfplay.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Unauthenticated catalogue lookups: MusicBrainz, Cover Art Archive and the iTunes Search API
 * (whose album IDs are Apple Music catalogue IDs, so no MusicKit developer token is needed).
 */
object Catalog {
    val storefront: String get() = (Locale.getDefault().country.ifEmpty { "US" }).lowercase()

    // MusicBrainz -------------------------------------------------------------------------------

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

    /** Unique (by title+artist) releases for a barcode. */
    suspend fun musicBrainzReleases(barcode: String): List<MBRelease> {
        val body = Http.get(Http.url("https://musicbrainz.org/ws/2/release/", mapOf("query" to "barcode:$barcode", "fmt" to "json", "limit" to "10")))
            ?: return emptyList()
        val s = runCatching { json.decodeFromString<MBSearch>(body) }.getOrNull() ?: return emptyList()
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
        val body = Http.get(Http.url("https://musicbrainz.org/ws/2/release/$mbid", mapOf("inc" to "recordings artist-credits", "fmt" to "json")), 10000)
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
