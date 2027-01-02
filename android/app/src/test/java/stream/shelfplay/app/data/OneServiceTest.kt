package stream.shelfplay.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import stream.shelfplay.app.cover.AlbumGuess
import stream.shelfplay.app.cover.CoverMatcher

class OneServiceTest {
    private val uri = "spotify:album:ABCDEFGHIJKLMNOPQRSTUV"
    private val links = Regex("spotify|scdn|apple|mzstatic|youtube|playlist|trackUris|matchedTracks", RegexOption.IGNORE_CASE)
    private val spotify = AlbumResult(
        name = "Title One", artist = "A", year = "1999", spotifyURI = uri, catalogueSource = "spotify", artworkSource = "spotify",
        image = "https://i.scdn.co/image/x", barcode = "123456789012", mbTitle = "Disc Title", totalTracks = 9,
        trackURIs = listOf("spotify:track:x"), playlistID = "p", playlistURI = "spotify:playlist:x", playlistURL = "https://open.spotify.com/playlist/x",
        matchedTracks = listOf(MatchedTrack(title = "T", spotifyURI = "spotify:track:x")),
    )
    private val apple = AlbumResult(
        name = "Title Two", artist = "A", year = "1999", appleMusicID = "1", appleMusicURL = "https://music.apple.com/x",
        image = "https://is1-ssl.mzstatic.com/x.jpg", catalogueSource = "other", artworkSource = "other", barcode = "123456789012",
        matchedTracks = listOf(MatchedTrack(title = "T", appleMusicID = "5")),
    )

    @Test fun ownServiceIsKeptUntouched() {
        assertEquals(spotify, spotify.keeping(MusicService.Spotify))
        assertEquals(apple, apple.keeping(MusicService.AppleMusic))
    }

    @Test fun otherServiceIsRemovedAndTheAlbumStays() {
        val toApple = spotify.keeping(MusicService.AppleMusic)
        assertEquals(listOf("Disc Title", "A", "1999", "123456789012"), listOf(toApple.name, toApple.artist, toApple.year, toApple.barcode))
        for (a in listOf(toApple, apple.keeping(MusicService.Spotify), spotify.keeping(MusicService.YouTubeMusic), apple.keeping(MusicService.YouTubeMusic))) {
            val text = json.encodeToString(a)
            assertFalse(text, links.containsMatchIn(text))
            assertFalse(a.ambiguousSpotifyMetadata)
        }
    }

    @Test fun neutralCoverSurvivesASwitch() {
        val cover = "https://coverartarchive.org/release-group/x/front-250"
        val a = apple.copy(image = cover, imageLarge = cover)
        for (s in MusicService.entries) assertEquals(cover, a.keeping(s).image)
    }

    @Test fun familyShelfSharesOnlyFacts() {
        val body = FamilySync.saveBody("CODE", listOf(spotify, apple)).toString()
        assertFalse(body, links.containsMatchIn(body))
        assertTrue(body.contains("Disc Title") && body.contains("123456789012"))
    }

    @Test fun theAlbumPeopleMeanRanksAboveTributes() {
        fun group(id: String, title: String, artist: String, releases: Int, secondary: String = "") =
            """{"id":"$id","title":"$title","first-release-date":"1977-02-04","artist-credit":[{"name":"$artist"}],"releases":[${List(releases) { """{"id":"$it"}""" }.joinToString(",")}],"secondary-types":[$secondary]}"""
        val body = """{"release-groups":[${group("t", "A Tribute to Fleetwood Mac Rumours", "Various Artists", 2, "\"Compilation\"")},${group("l", "Rumours Live", "Fleetwood Mac", 3, "\"Live\"")},${group("r", "Rumours", "Fleetwood Mac", 83)}]}"""
        val top = Catalog.rankReleaseGroups(body, listOf("fleetwood", "mac", "rumours"), 10).first()
        assertEquals(listOf("Rumours", "Fleetwood Mac", "1977"), listOf(top.name, top.artist, top.year))
        assertEquals("https://coverartarchive.org/release-group/r/front-250", top.image)
        assertNull(top.appleMusicID)
        assertEquals(emptyList<AlbumResult>(), Catalog.rankReleaseGroups("not json", emptyList(), 10))
    }

    @Test fun aMisreadSleeveStillPicksTheMainAlbum() {
        val matcher = CoverMatcher(false, "", "", MusicService.Spotify)
        val guesses = listOf(AlbumGuess("Viles Davis", "Kind of Blu"), AlbumGuess("Kind of Blu", "Viles Davis"))
        val ocr = TextNormalizer.tokens("VILES DAVIS Kind of Blu John Coltrane").toSet()
        fun score(name: String) = matcher.textScore(AlbumResult(name = name, artist = "Miles Davis"), guesses, ocr)
        assertTrue(score("Kind of Blue") >= score("Miles Davis • Kind Of Blue"))
        assertTrue(score("Kind of Blue") > score("Sketches of Spain"))
    }
}
