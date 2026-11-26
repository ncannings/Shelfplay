package stream.shelfplay.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import stream.shelfplay.app.data.AlbumResult
import stream.shelfplay.app.data.Catalog
import stream.shelfplay.app.data.FamilySync
import stream.shelfplay.app.data.MBRelease
import stream.shelfplay.app.data.MusicService
import stream.shelfplay.app.data.Open
import stream.shelfplay.app.data.ScanSource
import stream.shelfplay.app.data.Settings
import stream.shelfplay.app.data.Shelf
import stream.shelfplay.app.data.TextNormalizer
import java.time.Instant

data class ResultPresentation(
    val album: AlbumResult,
    val alternatives: List<AlbumResult> = emptyList(),
    val note: String? = null,
)

/** Screens stacked over the scanner. */
sealed interface Screen {
    data class Result(val presentation: ResultPresentation) : Screen
    data class Editions(val barcode: String, val releases: List<MBRelease>) : Screen
    data object Search : Screen
    data object Library : Screen
    data class LibraryAlbum(val key: String) : Screen
    data object Settings : Screen
}

enum class ScanMode(val label: String) { Barcode("Barcode"), Cover("Cover") }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val shelf = Shelf(app)

    var mode by mutableStateOf(ScanMode.Barcode)
    var busyMessage by mutableStateOf<String?>(null)
    var toast by mutableStateOf<String?>(null)
    var status by mutableStateOf("Point at a barcode")
    val stack = mutableStateListOf<Screen>()

    /** Fired on a successful identification (for haptics). */
    var onSuccess: (() -> Unit)? = null

    private var lastBarcode: Pair<String, Long>? = null
    private var toastJob: Job? = null

    val isBusy get() = busyMessage != null
    val scannerPaused get() = isBusy || stack.isNotEmpty()

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    fun show(message: String) {
        toast = message
        toastJob?.cancel()
        toastJob = viewModelScope.launch { delay(3000); toast = null }
    }

    // Barcode ----------------------------------------------------------------------------------

    fun handleBarcode(raw: String) {
        // EAN-13 with a leading zero is a UPC-A; MusicBrainz indexes the 12-digit form.
        val code = if (raw.length == 13 && raw.startsWith("0")) raw.drop(1) else raw
        val now = System.currentTimeMillis()
        lastBarcode?.let { (c, at) -> if (c == code && now - at < 10_000) return }
        lastBarcode = code to now

        shelf.albums.value.firstOrNull { it.barcode == code && it.matchedTracks != null }?.let { present(it); return }

        viewModelScope.launch {
            busyMessage = "Looking up $code…"
            try {
                val mb = async { Catalog.musicBrainzReleases(code) }
                val am = async { Catalog.appleMusicAlbum(code) }
                val releases = mb.await()
                val appleMusic = am.await()

                if (appleMusic != null) {
                    var album = appleMusic.copy(barcode = code)
                    releases.firstOrNull()?.let { rel ->
                        album = album.copy(mbid = rel.mbid, mbTrackCount = rel.trackCount, mbTitle = rel.title)
                        if (TextNormalizer.normalize(rel.title) != TextNormalizer.normalize(album.name)) {
                            Catalog.coverArt(rel.mbid)?.let { (s, l) -> album = album.copy(image = s, imageLarge = l) }
                        }
                    }
                    present(album)
                    return@launch
                }
                when {
                    releases.size > 1 -> { push(Screen.Editions(code, releases)); status = "Pick the correct edition" }
                    releases.size == 1 -> {
                        val rel = releases.first()
                        busyMessage = "${rel.artist} — ${rel.title}"
                        presentRelease(rel, code)
                    }
                    else -> { status = "No match for $code — try Search"; show("$code wasn’t found in any catalogue") }
                }
            } finally {
                busyMessage = null
            }
        }
    }

    fun pickRelease(rel: MBRelease, barcode: String) {
        pop()
        viewModelScope.launch {
            busyMessage = "Searching ${rel.artist} — ${rel.title}…"
            try { presentRelease(rel, barcode) } finally { busyMessage = null }
        }
    }

    private suspend fun presentRelease(rel: MBRelease, barcode: String) {
        val found = viewModelScope.async { Catalog.appleMusicAlbum(rel.artist, rel.title) }
        val art = viewModelScope.async { Catalog.coverArt(rel.mbid) }
        var album = found.await() ?: AlbumResult(name = rel.title, artist = rel.artist, year = rel.year)
        art.await()?.let { (s, l) -> album = album.copy(image = s, imageLarge = l) }
        album = album.copy(
            barcode = barcode, mbid = rel.mbid, mbTitle = rel.title, mbTrackCount = rel.trackCount,
            year = album.year.ifEmpty { rel.year },
        )
        present(album)
    }

    // Search -----------------------------------------------------------------------------------

    /** Album search. A number that looks like a barcode is treated as one. */
    suspend fun searchCandidates(text: String): List<AlbumResult> {
        val t = text.trim()
        if (t.all(Char::isDigit) && t.length in 8..14) {
            pop()
            handleBarcode(t)
            return emptyList()
        }
        val merged = LinkedHashMap<String, AlbumResult>()
        for (a in Catalog.appleMusicAlbums(t, 10)) {
            val key = TextNormalizer.albumKey(a.artist, a.name)
            merged[key] = merged[key]?.merge(a) ?: a
        }
        return merged.values.toList()
    }

    fun choose(album: AlbumResult) {
        stack.removeAll { it is Screen.Search }
        present(album.copy(source = ScanSource.search))
    }

    // Results & shelf --------------------------------------------------------------------------

    private fun present(album: AlbumResult, alternatives: List<AlbumResult> = emptyList(), note: String? = null) {
        val saved = shelf.save(album.copy(scannedAt = Instant.now().toString()))
        stack.removeAll { it is Screen.Result || it is Screen.Editions }
        push(Screen.Result(ResultPresentation(saved, alternatives, note)))
        status = "${saved.artist} — ${saved.name}"
        onSuccess?.invoke()
        syncInBackground()
    }

    fun delete(album: AlbumResult) { shelf.delete(album); syncInBackground() }

    // Playback ---------------------------------------------------------------------------------

    fun open(album: AlbumResult, service: MusicService = settings.preferredService) {
        if (!Open.album(getApplication(), album, service)) show("Couldn’t open ${service.displayName}")
    }

    // Track-level match for compilations and regional editions --------------------------------

    /** Fetches the physical disc's tracklist from MusicBrainz and stores it on the album. */
    suspend fun loadDiscTracklist(album: AlbumResult): AlbumResult? {
        val mbid = album.mbid ?: run { show("No MusicBrainz data for this album"); return null }
        val tracks = Catalog.musicBrainzTracks(mbid)
        if (tracks.isEmpty()) { show("Couldn’t fetch the track listing"); return null }
        return shelf.save(album.copy(matchedTracks = tracks))
    }

    // Family sync ------------------------------------------------------------------------------

    private fun syncInBackground() {
        val code = settings.familyCode
        if (code.isEmpty() || !FamilySync.isAvailable) return
        val lib = shelf.albums.value
        viewModelScope.launch { runCatching { FamilySync.save(code, lib) } }
    }

    /** Pull the family shelf, merge, then push the union. */
    suspend fun syncNow(): String {
        val code = settings.familyCode
        if (code.isEmpty()) return "Join or create a family first"
        return try {
            val remote = FamilySync.load(code)
            var added = 0
            for (album in remote) {
                val existing = shelf.albums.value.firstOrNull { it.isSameRecord(album) }
                if (existing != null) {
                    // Playlists belong to each member's own Spotify account.
                    shelf.save(existing.merge(album).copy(playlistURI = existing.playlistURI))
                } else {
                    shelf.save(album.copy(playlistID = null, playlistURI = null, playlistURL = null))
                    added++
                }
            }
            val total = FamilySync.save(code, shelf.albums.value)
            "Synced — $added new, $total on the family shelf"
        } catch (e: Exception) {
            e.message ?: "Sync failed"
        }
    }
}
