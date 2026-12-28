package stream.shelfplay.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyProvenanceTest {
    private val uri = "spotify:album:ABCDEFGHIJKLMNOPQRSTUV"
    private val art = "https://i.scdn.co/image/synthetic"
    private val link = "https://open.spotify.com/album/ABCDEFGHIJKLMNOPQRSTUV"
    private val fresh = AlbumResult(
        name = "Synthetic Album", artist = "A, B", year = "2026", spotifyURI = uri,
        image = art, catalogueSource = "spotify", artworkSource = "spotify",
    )

    private fun roundTrip(a: AlbumResult) = decodeAlbums(json.encodeToString(listOf(a))).single()

    @Test fun spotifyRecordKeepsArtworkAndLinkThroughStorage() {
        val a = roundTrip(fresh)
        assertEquals(art, a.displayArt(a.image))
        assertEquals(link, a.spotifyAttributionURL)
        assertEquals("Synthetic Album", a.displayName)
    }

    @Test fun onlyExactContentLinksAreAccepted() {
        assertEquals("https://open.spotify.com/track/ABCDEFGHIJKLMNOPQRSTUV", spotifyContentURL("spotify:track:ABCDEFGHIJKLMNOPQRSTUV"))
        for (bad in listOf(null, "", "spotify:album:bad", "spotify:artist:ABCDEFGHIJKLMNOPQRSTUV", "$uri/x", "$uri\n")) assertNull(spotifyContentURL(bad))
    }

    @Test fun legacySpotifyRecordIsWithheldThenHealedByConfirmedCopy() {
        val legacy = decodeAlbums("""[{"name":"Old mixed title","artist":"Old","uri":"$uri","image":"https://example.test/x.jpg","barcode":"123"}]""").single()
        assertTrue(legacy.ambiguousSpotifyMetadata)
        assertNull(legacy.displayArt(legacy.image))
        val healed = legacy.merge(fresh)
        assertFalse(healed.ambiguousSpotifyMetadata)
        assertEquals("Synthetic Album", healed.displayName)
        assertEquals(art, healed.displayArt(healed.image))
        assertEquals("123", healed.barcode)
        assertEquals("Synthetic Album", fresh.merge(legacy).displayName)
    }

    @Test fun malformedSharedLinkIsDropped() {
        val bad = decodeAlbums("""[{"name":"X","artist":"Y","uri":"https://evil.test/","catalogueSource":"other",
            "appleMusicUrl":"https://music.apple.com@evil.test/","playlistUri":"https://evil.test/","playlistUrl":"https://evil.test/open.spotify.com"}]""").single()
        assertEquals(listOf(null, null, null, null), listOf(bad.spotifyURI, bad.appleMusicURL, bad.playlistURI, bad.playlistURL))
        val apple = "https://music.apple.com/gb/album/x/1?uo=4"
        assertEquals(apple, decodeAlbums("""[{"name":"X","artist":"Y","appleMusicUrl":"$apple"}]""").single().appleMusicURL)
    }

    @Test fun version1AppleMusicRecordStaysVisibleOnceLinkedToSpotify() {
        val cover = "https://is1-ssl.mzstatic.com/x.jpg"
        val old = decodeAlbums("""[{"name":"Independent","artist":"Artist","appleMusicId":"1","image":"$cover"}]""").single()
        val linked = old.merge(fresh)
        assertEquals(uri, linked.spotifyURI)
        assertEquals("Independent", linked.displayName)
        assertEquals(cover, linked.displayArt(linked.image))
        assertNull(linked.spotifyAttributionURL)
    }
}
