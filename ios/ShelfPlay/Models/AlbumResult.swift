import Foundation

enum ScanSource: String, Codable, Hashable {
    case barcode, cover, search
}

/// Each person uses one service. ShelfPlay shows that service's links and content only.
enum MusicService: String, Codable, CaseIterable, Identifiable {
    case appleMusic, spotify, youtubeMusic
    var id: String { rawValue }
    var displayName: String {
        switch self {
        case .appleMusic: "Apple Music"
        case .spotify: "Spotify"
        case .youtubeMusic: "YouTube Music"
        }
    }
}

/// One track from the physical release (MusicBrainz), matched against streaming catalogs.
struct MatchedTrack: Codable, Hashable {
    var title: String
    var artist: String
    var disc: Int?
    var position: Int?
    var spotifyURI: String?
    var spotifyName: String?
    var appleMusicID: String?
    var found: Bool

    enum CodingKeys: String, CodingKey {
        case title, artist, disc, position, found, spotifyName
        case spotifyURI = "spotifyUri"
        case appleMusicID = "appleMusicId"
    }
}

/// An identified album. Field names in the JSON encoding match the web app's library
/// format so family libraries can be shared between the PWA and the iOS app.
struct AlbumResult: Codable, Hashable, Identifiable {
    var name: String
    var artist: String
    var year: String = ""
    var spotifyURI: String?
    /// Explicit provenance of display metadata and artwork; nil is untrusted legacy data.
    var catalogueSource: String? = "other"
    var artworkSource: String?
    var appleMusicID: String?
    var appleMusicURL: String?
    var image: URL?
    var imageLarge: URL?
    var totalTracks: Int?
    var barcode: String?
    var mbid: String?
    var mbTitle: String?
    var mbTrackCount: Int?
    var matchedTracks: [MatchedTrack]?
    var trackURIs: [String]?
    var playlistID: String?
    var playlistURI: String?
    var playlistURL: String?
    var source: ScanSource = .barcode
    var scannedAt: Date = .now
    /// Archived Vision feature print of the photographed cover, for instant re-recognition.
    var coverPrint: Data?
    /// True once the match behind `coverPrint` is confirmed (strong artwork match, the user picked it,
    /// or played it). Only confirmed prints are used for instant shelf recognition.
    var coverPrintConfirmed = false

    var id: String { libraryKey }

    var libraryKey: String {
        if let spotifyURI { return spotifyURI }
        if let appleMusicID { return "applemusic:album:\(appleMusicID)" }
        return "local:\(artist):\(name)".lowercased()
    }

    static func spotifyContentURL(_ uri: String?) -> URL? {
        guard let uri else { return nil }
        let p = uri.split(separator: ":", omittingEmptySubsequences: false)
        guard p.count == 3, p[0] == "spotify", ["album", "track", "playlist"].contains(String(p[1])),
              p[2].count == 22, String(p[2]).range(of: "^[A-Za-z0-9]{22}$", options: .regularExpression) != nil else { return nil }
        return URL(string: "https://open.spotify.com/\(p[1])/\(p[2])")
    }

    private static func link(_ string: String?, hosts: Set<String>) -> String? {
        guard let string, let u = URL(string: string), u.scheme?.lowercased() == "https",
              u.user == nil, let host = u.host?.lowercased(), hosts.contains(host) else { return nil }
        return string
    }

    var hasAmbiguousSpotifyMetadata: Bool {
        (catalogueSource != "other" && catalogueSource != "spotify" && spotifyURI != nil) ||
        (catalogueSource == "spotify" && Self.spotifyContentURL(spotifyURI) == nil)
    }
    var displayName: String { hasAmbiguousSpotifyMetadata ? "Saved release (rescan to confirm catalogue)" : name }
    var displayArtist: String { hasAmbiguousSpotifyMetadata ? "" : artist }
    var displayYear: String { hasAmbiguousSpotifyMetadata ? "" : year }
    var spotifyAttributionURL: URL? {
        guard catalogueSource == "spotify" || hasAmbiguousSpotifyMetadata else { return nil }
        return Self.spotifyContentURL(spotifyURI)
    }
    func displayArt(_ url: URL?) -> URL? {
        guard !hasAmbiguousSpotifyMetadata, let url else { return nil }
        if catalogueSource == "spotify" { return artworkSource == "spotify" ? url : nil }
        let host = url.host?.lowercased() ?? ""
        return artworkSource == "spotify" || host == "scdn.co" || host.hasSuffix(".scdn.co") ||
            host == "spotifycdn.com" || host.hasSuffix(".spotifycdn.com") ? nil : url
    }
    var hasSpotify: Bool { spotifyURI != nil || !(trackURIs ?? []).isEmpty || playlistURI != nil }
    var hasAppleMusic: Bool { appleMusicID != nil }

    /// Physical release differs from the streaming match (compilations, regional editions).
    var mismatchDescription: String? {
        guard !hasAmbiguousSpotifyMetadata else { return nil }
        var parts: [String] = []
        if let mbTitle, TextNormalizer.normalize(mbTitle) != TextNormalizer.normalize(name) {
            parts.append("Your disc: “\(mbTitle)” — streaming match: “\(name)”")
        }
        if let mb = mbTrackCount, let total = totalTracks, mb > 0, total > 0, abs(mb - total) > 1 {
            parts.append("Track count: \(mb) on your disc vs \(total) streaming")
        }
        return parts.isEmpty ? nil : parts.joined(separator: ". ")
    }

    func isSameRecord(as r: AlbumResult) -> Bool {
        if libraryKey == r.libraryKey { return true }
        if let b = barcode, b == r.barcode { return true }
        if let id = appleMusicID, id == r.appleMusicID { return true }
        return TextNormalizer.albumKey(artist: artist, title: name) == TextNormalizer.albumKey(artist: r.artist, title: r.name)
    }

    /// A copy without any other service's links, IDs, names or artwork. `nil` keeps facts about the release only.
    func keeping(_ service: MusicService?) -> AlbumResult {
        func from(_ url: URL?, _ hosts: [String]) -> Bool {
            guard let host = url?.host?.lowercased() else { return false }
            return hosts.contains { host == $0 || host.hasSuffix("." + $0) }
        }
        var a = self
        func dropArt() { a.image = nil; a.imageLarge = nil; a.artworkSource = nil }
        if service != .spotify {
            if catalogueSource == "spotify" || hasAmbiguousSpotifyMetadata {
                a.name = mbTitle ?? name
                a.totalTracks = nil
                dropArt()
            }
            let hosts = ["scdn.co", "spotifycdn.com"]
            if artworkSource == "spotify" || from(image, hosts) || from(imageLarge, hosts) { dropArt() }
            a.catalogueSource = "other"
            a.spotifyURI = nil; a.trackURIs = nil
            a.playlistID = nil; a.playlistURI = nil; a.playlistURL = nil
            if (matchedTracks ?? []).contains(where: { $0.spotifyURI != nil }) { a.matchedTracks = nil }
        }
        if service != .appleMusic {
            if appleMusicID != nil, catalogueSource != "spotify" { a.totalTracks = nil }
            if from(image, ["mzstatic.com"]) || from(imageLarge, ["mzstatic.com"]) { dropArt() }
            a.appleMusicID = nil; a.appleMusicURL = nil
            if (matchedTracks ?? []).contains(where: { $0.appleMusicID != nil }) { a.matchedTracks = nil }
        }
        return a
    }

    /// Fill gaps in self from another result describing the same album.
    mutating func merge(_ other: AlbumResult) {
        // A confirmed copy (rescan or family member) replaces withheld legacy details as a set.
        if hasAmbiguousSpotifyMetadata, other.catalogueSource != nil, !other.hasAmbiguousSpotifyMetadata {
            name = other.name
            artist = other.artist
            year = other.year
            image = other.image
            imageLarge = other.imageLarge
            totalTracks = other.totalTracks
            catalogueSource = other.catalogueSource
            artworkSource = other.artworkSource
            spotifyURI = other.spotifyURI ?? spotifyURI
        }
        spotifyURI = spotifyURI ?? other.spotifyURI
        appleMusicID = appleMusicID ?? other.appleMusicID
        appleMusicURL = appleMusicURL ?? other.appleMusicURL
        // Keep artwork provenance paired with the URLs; never fill a Spotify album from another source.
        if image == nil && imageLarge == nil && catalogueSource == other.catalogueSource {
            image = other.image
            imageLarge = other.imageLarge
            artworkSource = other.artworkSource
        }
        if catalogueSource == other.catalogueSource {
            totalTracks = totalTracks ?? other.totalTracks
            if year.isEmpty { year = other.year }
        }
        barcode = barcode ?? other.barcode
        mbid = mbid ?? other.mbid
        mbTitle = mbTitle ?? other.mbTitle
        mbTrackCount = mbTrackCount ?? other.mbTrackCount
        matchedTracks = matchedTracks ?? other.matchedTracks
        trackURIs = trackURIs ?? other.trackURIs
        if coverPrint == nil {
            coverPrint = other.coverPrint
            coverPrintConfirmed = other.coverPrintConfirmed
        }
    }

    enum CodingKeys: String, CodingKey {
        case name, artist, year, image, imageLarge, totalTracks, barcode, mbid, mbTitle, catalogueSource, artworkSource,
             mbTrackCount, matchedTracks, source, scannedAt, coverPrint, coverPrintConfirmed
        case spotifyURI = "uri"
        case appleMusicID = "appleMusicId"
        case appleMusicURL = "appleMusicUrl"
        case trackURIs = "trackUris"
        case playlistID = "playlistId"
        case playlistURI = "playlistUri"
        case playlistURL = "playlistUrl"
    }

    init(name: String, artist: String, year: String = "", source: ScanSource = .barcode) {
        self.name = name
        self.artist = artist
        self.year = year
        self.source = source
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        artist = (try? c.decode(String.self, forKey: .artist)) ?? ""
        year = (try? c.decode(String.self, forKey: .year)) ?? ""
        spotifyURI = try? c.decodeIfPresent(String.self, forKey: .spotifyURI)
        // Family records come from other devices, and this URI gets opened: keep only real Spotify links.
        if Self.spotifyContentURL(spotifyURI) == nil { spotifyURI = nil }
        catalogueSource = try? c.decodeIfPresent(String.self, forKey: .catalogueSource)
        artworkSource = try? c.decodeIfPresent(String.self, forKey: .artworkSource)
        // Version 1.0 records without a Spotify URI can't hold Spotify metadata. Record that now, so
        // linking one to Spotify later doesn't make its own title and cover look ambiguous.
        if catalogueSource == nil, spotifyURI == nil { catalogueSource = "other" }
        appleMusicID = try? c.decodeIfPresent(String.self, forKey: .appleMusicID)
        appleMusicURL = Self.link(try? c.decodeIfPresent(String.self, forKey: .appleMusicURL),
                                  hosts: ["music.apple.com", "geo.music.apple.com", "itunes.apple.com"])
        image = (try? c.decodeIfPresent(String.self, forKey: .image)).flatMap { $0.flatMap(URL.init(string:)) }
        imageLarge = (try? c.decodeIfPresent(String.self, forKey: .imageLarge)).flatMap { $0.flatMap(URL.init(string:)) }
        totalTracks = try? c.decodeIfPresent(Int.self, forKey: .totalTracks)
        barcode = try? c.decodeIfPresent(String.self, forKey: .barcode)
        mbid = try? c.decodeIfPresent(String.self, forKey: .mbid)
        mbTitle = try? c.decodeIfPresent(String.self, forKey: .mbTitle)
        mbTrackCount = try? c.decodeIfPresent(Int.self, forKey: .mbTrackCount)
        matchedTracks = try? c.decodeIfPresent([MatchedTrack].self, forKey: .matchedTracks)
        trackURIs = try? c.decodeIfPresent([String].self, forKey: .trackURIs)
        playlistID = try? c.decodeIfPresent(String.self, forKey: .playlistID)
        playlistURI = try? c.decodeIfPresent(String.self, forKey: .playlistURI)
        if Self.spotifyContentURL(playlistURI) == nil { playlistURI = nil }
        playlistURL = Self.link(try? c.decodeIfPresent(String.self, forKey: .playlistURL), hosts: ["open.spotify.com"])
        source = (try? c.decodeIfPresent(ScanSource.self, forKey: .source)) ?? .barcode
        if let s = try? c.decodeIfPresent(String.self, forKey: .scannedAt),
           let d = ISO8601DateFormatter.withFractional.date(from: s) ?? ISO8601DateFormatter().date(from: s) {
            scannedAt = d
        } else {
            scannedAt = .now
        }
        coverPrint = try? c.decodeIfPresent(Data.self, forKey: .coverPrint)
        coverPrintConfirmed = ((try? c.decodeIfPresent(Bool.self, forKey: .coverPrintConfirmed)) ?? nil) ?? false
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(name, forKey: .name)
        try c.encode(artist, forKey: .artist)
        try c.encode(year, forKey: .year)
        try c.encodeIfPresent(spotifyURI, forKey: .spotifyURI)
        try c.encodeIfPresent(catalogueSource, forKey: .catalogueSource)
        try c.encodeIfPresent(artworkSource, forKey: .artworkSource)
        try c.encodeIfPresent(appleMusicID, forKey: .appleMusicID)
        try c.encodeIfPresent(appleMusicURL, forKey: .appleMusicURL)
        try c.encodeIfPresent(image?.absoluteString, forKey: .image)
        try c.encodeIfPresent(imageLarge?.absoluteString, forKey: .imageLarge)
        try c.encodeIfPresent(totalTracks, forKey: .totalTracks)
        try c.encodeIfPresent(barcode, forKey: .barcode)
        try c.encodeIfPresent(mbid, forKey: .mbid)
        try c.encodeIfPresent(mbTitle, forKey: .mbTitle)
        try c.encodeIfPresent(mbTrackCount, forKey: .mbTrackCount)
        try c.encodeIfPresent(matchedTracks, forKey: .matchedTracks)
        try c.encodeIfPresent(trackURIs, forKey: .trackURIs)
        try c.encodeIfPresent(playlistID, forKey: .playlistID)
        try c.encodeIfPresent(playlistURI, forKey: .playlistURI)
        try c.encodeIfPresent(playlistURL, forKey: .playlistURL)
        try c.encode(source, forKey: .source)
        try c.encode(ISO8601DateFormatter.withFractional.string(from: scannedAt), forKey: .scannedAt)
        try c.encodeIfPresent(coverPrint, forKey: .coverPrint)
        if coverPrint != nil { try c.encode(coverPrintConfirmed, forKey: .coverPrintConfirmed) }
    }
}

extension ISO8601DateFormatter {
    static let withFractional: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()
}

/// A MusicBrainz release, used when a barcode maps to several editions.
struct MBRelease: Identifiable, Hashable {
    var id: String { mbid }
    let mbid: String
    let title: String
    let artist: String
    let year: String
    let country: String
    let label: String
    let trackCount: Int
    let format: String
}

enum TextNormalizer {
    /// Lowercased, diacritic-free, punctuation-free, with edition noise removed.
    static func normalize(_ s: String) -> String {
        var t = s.folding(options: [.diacriticInsensitive, .caseInsensitive, .widthInsensitive], locale: .current)
        // Strip bracketed edition notes: (Remastered 2011), [Deluxe Edition] ...
        t = t.replacingOccurrences(of: #"[\(\[][^\)\]]*[\)\]]"#, with: " ", options: .regularExpression)
        t = t.replacingOccurrences(of: #"\s-\s.*(remaster|edition|deluxe|version|single|ep).*$"#, with: " ", options: .regularExpression)
        t = t.replacingOccurrences(of: "&", with: " and ")
        t = t.replacingOccurrences(of: #"[^a-z0-9 ]"#, with: " ", options: .regularExpression)
        return t.split(separator: " ").joined(separator: " ")
    }

    static func tokens(_ s: String) -> [String] {
        let stop: Set<String> = ["the", "a", "an", "of", "and"]
        return normalize(s).split(separator: " ").map(String.init).filter { ($0.count >= 2 || $0.allSatisfy(\.isNumber)) && !stop.contains($0) }
    }

    static func albumKey(artist: String, title: String) -> String {
        normalize(artist) + "|" + normalize(title)
    }

    /// Token-overlap similarity in 0...1.
    static func similarity(_ a: String, _ b: String) -> Double {
        let ta = Set(tokens(a)), tb = Set(tokens(b))
        guard !ta.isEmpty, !tb.isEmpty else { return 0 }
        return Double(ta.intersection(tb).count) / Double(max(ta.count, tb.count))
    }

    /// Title without edition notes: "Grease (The Original Soundtrack…)" → "Grease".
    static func coreTitle(_ s: String) -> String {
        var t = s.replacingOccurrences(of: #"\s*[\(\[][^\)\]]*[\)\]]"#, with: "", options: .regularExpression)
        t = t.replacingOccurrences(of: #"(?i)\s+-\s+.*(remaster|edition|version|soundtrack|from|single|ep\b|deluxe|live).*$"#, with: "", options: .regularExpression)
        let trimmed = t.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty ? s : trimmed
    }

    /// Lowercased word tokens keeping bracketed text (unlike `tokens`), for comparing full titles.
    static func rawTokens(_ s: String) -> Set<String> {
        let folded = s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
            .replacingOccurrences(of: #"[^a-z0-9 ]"#, with: " ", options: .regularExpression)
        let stop: Set<String> = ["the", "a", "an", "of", "and", "from"]
        return Set(folded.split(separator: " ").map(String.init).filter { ($0.count >= 2 || $0.allSatisfy(\.isNumber)) && !stop.contains($0) })
    }

    /// Credited names split into individual artists: "A & B, C feat. D" → [A, B, C, D].
    static func artistSegments(_ s: String) -> [String] {
        s.replacingOccurrences(of: #"(?i)\s*(,|&|\band\b|\bfeat\.?|\bwith\b|\bx\b)\s*"#, with: "|", options: .regularExpression)
            .split(separator: "|").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }

    static func isVariousArtists(_ s: String) -> Bool { normalize(s).contains("various artists") }

    /// Words that mark a *different* release of the same name: compilations, live albums, cast
    /// recordings, tributes.
    static let variantWords: Set<String> = [
        "greatest", "hits", "best", "collection", "essential", "essentials", "anthology", "gold", "ultimate",
        "live", "broadway", "cast", "studio", "karaoke", "tribute", "instrumental", "lullaby", "lullabies", "piano",
        "quartet", "remix", "remixes", "covers", "performs", "reimagined", "acoustic", "sings", "musical",
    ]

    static func levenshtein(_ a: String, _ b: String) -> Int {
        let a = Array(a), b = Array(b)
        if a.isEmpty { return b.count }
        if b.isEmpty { return a.count }
        var prev = Array(0...b.count)
        for i in 1...a.count {
            var cur = [i] + Array(repeating: 0, count: b.count)
            for j in 1...b.count {
                cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] == b[j - 1] ? 0 : 1))
            }
            prev = cur
        }
        return prev[b.count]
    }
}
