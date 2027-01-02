package stream.shelfplay.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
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
import stream.shelfplay.app.cover.CoverImage
import stream.shelfplay.app.cover.CoverMatcher
import stream.shelfplay.app.cover.FrameHint
import stream.shelfplay.app.scan.Shutter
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
    val shelf = Shelf(app) { settings.preferredService }
    private val usesAppleMusic get() = settings.preferredService == MusicService.AppleMusic

    var mode by mutableStateOf(ScanMode.Barcode)
    var busyMessage by mutableStateOf<String?>(null)
    var toast by mutableStateOf<String?>(null)
    var status by mutableStateOf("Point at a barcode")
    val stack = mutableStateListOf<Screen>()

    /** Fired on a successful identification (for haptics). */
    var onSuccess: (() -> Unit)? = null

    /** Still capture from the live camera, for cover mode. */
    val shutter = Shutter()
    /** Where the viewfinder sits over the preview, so a capture can be cropped to it. */
    var frameHint: FrameHint? = null

    private var lastBarcode: Pair<String, Long>? = null
    private var toastJob: Job? = null

    val isBusy get() = busyMessage != null
    val scannerPaused get() = isBusy || stack.isNotEmpty()

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    fun show(message: String) {
        toast = message
        toastJob?.cancel()
        toastJob = viewModelScope.launch { delay(if (message.length > 60) 5500 else 3000); toast = null }
    }

    // Music service ----------------------------------------------------------------------------

    /** One service at a time. Switching removes the other service's links and artwork; albums stay. */
    fun chooseService(service: MusicService) {
        if (settings.serviceChosen && service == settings.preferredService) return
        settings.preferredService = service
        settings.serviceChosen = true
        shelf.keepOnly(service)
        syncInBackground()
        refillArtwork()
    }

    private var refillJob: Job? = null

    /** Looks up covers for records without one, after a switch or a family sync. */
    private fun refillArtwork() {
        if (refillJob?.isActive == true) return
        refillJob = viewModelScope.launch {
            val tried = HashSet<String>()
            while (tried.size < 100) {
                val album = shelf.albums.value.firstOrNull { it.image == null && it.catalogueSource == "other" && it.libraryKey !in tried } ?: break
                tried += album.libraryKey
                addArtwork(album)
            }
        }
    }

    /** Finds a cover for an album on the shelf and saves it. Null if there's nothing to add. */
    suspend fun addArtwork(album: AlbumResult): AlbumResult? {
        if (album.image != null || album.catalogueSource != "other") return null
        val service = settings.preferredService
        val found = artwork(album) ?: return null
        val current = shelf.albums.value.firstOrNull { it.libraryKey == album.libraryKey && it.image == null } ?: return null
        if (settings.preferredService != service) return null
        return shelf.save(current.copy(
            image = found.image, imageLarge = found.imageLarge, artworkSource = "other",
            appleMusicID = current.appleMusicID ?: found.appleMusicID, appleMusicURL = current.appleMusicURL ?: found.appleMusicURL,
        ))
    }

    private suspend fun artwork(album: AlbumResult): AlbumResult? {
        fun same(f: AlbumResult) = TextNormalizer.normalize(f.name) == TextNormalizer.normalize(album.name) &&
            TextNormalizer.similarity(f.artist, album.artist) > 0.5
        if (usesAppleMusic) Catalog.appleMusicAlbum(album.artist, album.name)?.takeIf(::same)?.let { return it }
        album.mbid?.let { Catalog.coverArt(it) }?.let { (s, l) -> return album.copy(image = s, imageLarge = l) }
        return Catalog.musicBrainzAlbums("${album.artist} ${album.name}", 5).firstOrNull(::same)
    }

    // Barcode ----------------------------------------------------------------------------------

    fun handleBarcode(raw: String) {
        // EAN-13 with a leading zero is a UPC-A; MusicBrainz indexes the 12-digit form.
        val code = if (raw.length == 13 && raw.startsWith("0")) raw.drop(1) else raw
        val now = System.currentTimeMillis()
        lastBarcode?.let { (c, at) -> if (c == code && now - at < 10_000) return }
        lastBarcode = code to now

        shelf.albums.value.firstOrNull { it.barcode == code && it.matchedTracks != null && !it.ambiguousSpotifyMetadata }?.let { present(it); return }

        viewModelScope.launch {
            busyMessage = "Looking up $code…"
            try {
                val mb = async { Catalog.musicBrainzReleases(code) }
                val am = async { if (usesAppleMusic) Catalog.appleMusicAlbum(code) else null }
                val answer = mb.await()
                val releases = answer.orEmpty()
                val appleMusic = am.await()

                if (appleMusic != null) {
                    var album = appleMusic.copy(barcode = code)
                    releases.firstOrNull()?.let { rel ->
                        album = album.copy(mbid = rel.mbid, mbTrackCount = rel.trackCount, mbTitle = rel.title)
                        if (TextNormalizer.normalize(rel.title) != TextNormalizer.normalize(album.name)) {
                            Catalog.coverArt(rel.mbid)?.let { (s, l) -> album = album.copy(image = s, imageLarge = l, artworkSource = "other") }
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
                    answer == null -> { lastBarcode = null; status = "MusicBrainz is busy"; show("MusicBrainz is busy. Scan again in a moment.") }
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
        val found = viewModelScope.async { if (usesAppleMusic) Catalog.appleMusicAlbum(rel.artist, rel.title) else null }
        val art = viewModelScope.async { Catalog.coverArt(rel.mbid) }
        var album = found.await() ?: AlbumResult(name = rel.title, artist = rel.artist, year = rel.year, catalogueSource = "other", artworkSource = "other")
        art.await()?.let { (s, l) -> album = album.copy(image = s, imageLarge = l, artworkSource = "other") }
        album = album.copy(
            barcode = barcode, mbid = rel.mbid, mbTitle = rel.title, mbTrackCount = rel.trackCount,
            year = album.year.ifEmpty { rel.year },
        )
        present(album)
    }

    // Cover ----------------------------------------------------------------------------------

    fun captureCover() {
        if (isBusy) return
        viewModelScope.launch {
            busyMessage = "Taking the photo…"
            val photo = shutter.take()
            if (photo == null) { busyMessage = null; show("Couldn’t take a photo — try a photo from your library"); return@launch }
            identifyCover(photo, frameHint)
        }
    }

    fun identifyPhoto(uri: Uri) {
        if (isBusy) return
        viewModelScope.launch {
            busyMessage = "Opening the photo…"
            val photo = CoverImage.load(getApplication(), uri)
            if (photo == null) { busyMessage = null; show("Couldn’t open that photo"); return@launch }
            identifyCover(photo, null)
        }
    }

    private suspend fun identifyCover(photo: Bitmap, frame: FrameHint?) {
        val s = settings
        try {
            val outcome = CoverMatcher(s.cloudCovers, s.geminiKey, s.adminCode, s.preferredService).identify(photo, frame) { busyMessage = it }
            busyMessage = null
            present(outcome.best, outcome.alternatives, outcome.note)
        } catch (e: Exception) {
            busyMessage = null
            show(e.message ?: "Couldn’t identify this cover")
        }
    }

    /** The user says the match was wrong and picks another candidate. */
    fun pickAlternative(wrong: AlbumResult, pick: AlbumResult, others: List<AlbumResult>) {
        shelf.delete(wrong)
        present(pick, others.filter { it.libraryKey != pick.libraryKey } + wrong.copy(source = ScanSource.cover), note = null)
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
        for (a in if (usesAppleMusic) Catalog.appleMusicAlbums(t, 10) else Catalog.musicBrainzAlbums(t)) {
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
        push(Screen.Result(ResultPresentation(saved, alternatives.map { it.keeping(settings.preferredService) }, note)))
        status = "Album found"
        onSuccess?.invoke()
        syncInBackground()
    }

    fun delete(album: AlbumResult) { shelf.delete(album); syncInBackground() }

    // Playback ---------------------------------------------------------------------------------

    fun open(album: AlbumResult) {
        val service = settings.preferredService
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
                    shelf.save(existing.merge(album))
                } else {
                    shelf.save(album)
                    added++
                }
            }
            val total = FamilySync.save(code, shelf.albums.value)
            refillArtwork()
            "Synced — $added new, $total on the family shelf"
        } catch (e: Exception) {
            e.message ?: "Sync failed"
        }
    }
}
