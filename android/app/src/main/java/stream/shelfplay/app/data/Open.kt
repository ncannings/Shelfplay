package stream.shelfplay.app.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Hands an album to a streaming app. https links to open.spotify.com, music.apple.com and
 * music.youtube.com are verified app links, so each opens in its app when installed and in
 * the browser otherwise.
 */
object Open {
    fun url(album: AlbumResult, service: MusicService): String = when (service) {
        MusicService.Spotify -> {
            val id = album.playlistURI ?: album.spotifyURI
            val parts = id?.split(':')
            when {
                album.playlistURL != null && album.playlistURI != null -> album.playlistURL
                parts != null && parts.size == 3 -> "https://open.spotify.com/${parts[1]}/${parts[2]}"
                else -> "https://open.spotify.com/search/" + Uri.encode(TextNormalizer.searchQuery(album))
            }
        }
        MusicService.AppleMusic -> album.appleMusicURL
            ?: album.appleMusicID?.let { "https://music.apple.com/${Catalog.storefront}/album/$it" }
            ?: Http.url("https://music.apple.com/${Catalog.storefront}/search", mapOf("term" to "${album.artist} ${album.name}"))
        // YouTube Music has no public catalogue API, so this is a search.
        MusicService.YouTubeMusic -> Http.url("https://music.youtube.com/search", mapOf("q" to TextNormalizer.searchQuery(album)))
    }

    /** Whether [url] is the album itself; otherwise it is a search in that service. */
    fun isExact(album: AlbumResult, service: MusicService) = when (service) {
        MusicService.Spotify -> (album.playlistURI ?: album.spotifyURI) != null
        MusicService.AppleMusic -> album.appleMusicURL != null || album.appleMusicID != null
        MusicService.YouTubeMusic -> false
    }

    fun album(context: Context, album: AlbumResult, service: MusicService): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url(album, service))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { context.startActivity(intent); true } catch (_: ActivityNotFoundException) { false }
    }
}
