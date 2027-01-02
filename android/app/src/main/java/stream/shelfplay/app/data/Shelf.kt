package stream.shelfplay.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * The user's shelf, stored as one JSON array in the web/iOS library format.
 * Small enough (hundreds of records) that a whole-file rewrite per change is fine.
 */
class Shelf(context: Context, private val service: () -> MusicService) {
    private val file = File(context.filesDir, "shelf.json")
    private val _albums = MutableStateFlow(load())
    val albums: StateFlow<List<AlbumResult>> = _albums.asStateFlow()

    private fun load(): List<AlbumResult> =
        runCatching { decodeAlbums(file.readText()) }.getOrDefault(emptyList())

    @Synchronized
    private fun persist(list: List<AlbumResult>) {
        val sorted = list.sortedByDescending { it.scannedAtMillis }
        val tmp = File(file.parentFile, "shelf.json.tmp")
        tmp.writeText(json.encodeToString(sorted))
        tmp.renameTo(file)
        _albums.value = sorted
    }

    /** Upsert, merging with any existing entry for the same record. Returns the stored album. */
    @Synchronized
    fun save(result: AlbumResult): AlbumResult {
        // A lookup may finish after the user switched service.
        val album = result.keeping(service())
        val all = _albums.value
        val existing = all.firstOrNull { it.isSameRecord(album) }
        val merged = if (existing != null) {
            album.merge(existing).copy(
                playlistID = album.playlistID ?: existing.playlistID,
                playlistURI = album.playlistURI ?: existing.playlistURI,
                playlistURL = album.playlistURL ?: existing.playlistURL,
            )
        } else album
        persist(all.filter { it !== existing && it.libraryKey != merged.libraryKey } + merged)
        return merged
    }

    /** Drops every other service's links and artwork. Albums stay; two links to one album become one. */
    @Synchronized
    fun keepOnly(service: MusicService) = persist(
        _albums.value.map { it.keeping(service) }.groupBy { it.libraryKey }.values.map { same -> same.reduce { a, b -> a.merge(b) } },
    )

    @Synchronized
    fun delete(album: AlbumResult) = persist(_albums.value.filter { it.libraryKey != album.libraryKey })
}
