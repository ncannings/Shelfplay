import Foundation

/// Unauthenticated catalog lookups: MusicBrainz, Cover Art Archive and the iTunes Search API
/// (whose album IDs are Apple Music catalog IDs).
enum Catalog {
    private static func fetch(_ url: URL, timeout: TimeInterval) async -> (status: Int, data: Data?) {
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.setValue(AppConfig.userAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard status == 200 else {
                MatchTrace.write("HTTP \(status) from \(url.host() ?? "")\(url.path())")
                return (status, nil)
            }
            return (status, data)
        } catch {
            MatchTrace.write("Request failed \(url.host() ?? ""): \(error.localizedDescription)")
            return (0, nil)
        }
    }

    private static func get(_ url: URL, timeout: TimeInterval = 8) async -> Data? {
        await fetch(url, timeout: timeout).data
    }

    /// MusicBrainz allows about one request a second, and when busy asks clients to try again a second later.
    private actor Turnstile {
        private var next = Date.distantPast
        func wait() async {
            let at = max(Date.now, next)
            next = at.addingTimeInterval(1.1)
            try? await Task.sleep(for: .seconds(at.timeIntervalSinceNow))
        }
    }
    private static let musicBrainzTurnstile = Turnstile()

    private static func musicBrainz(_ path: String, _ q: [String: String], timeout: TimeInterval = 8) async -> Data? {
        for _ in 0..<8 {
            await musicBrainzTurnstile.wait()
            if Task.isCancelled { return nil }
            let (status, data) = await fetch(url("https://musicbrainz.org/ws/2/\(path)", q), timeout: timeout)
            if let data { return data }
            if status != 503 { return nil }
        }
        return nil
    }

    private static func url(_ base: String, _ q: [String: String]) -> URL {
        var c = URLComponents(string: base)!
        c.queryItems = q.map { URLQueryItem(name: $0.key, value: $0.value) }
        return c.url!
    }

    // MARK: MusicBrainz
    private struct MBSearch: Decodable {
        struct Credit: Decodable { let name: String }
        struct LabelInfo: Decodable { struct L: Decodable { let name: String? }; let label: L? }
        struct Media: Decodable { let format: String?; let trackCount: Int?
            enum CodingKeys: String, CodingKey { case format; case trackCount = "track-count" } }
        struct Release: Decodable {
            let id: String; let title: String; let date: String?; let country: String?
            let artistCredit: [Credit]?; let labelInfo: [LabelInfo]?; let trackCount: Int?; let media: [Media]?
            enum CodingKeys: String, CodingKey {
                case id, title, date, country, media
                case artistCredit = "artist-credit", labelInfo = "label-info", trackCount = "track-count"
            }
        }
        let releases: [Release]?
    }

    /// Unique (by title+artist) releases for a barcode; nil if MusicBrainz couldn't be reached.
    static func musicBrainzReleases(barcode: String) async -> [MBRelease]? {
        guard let data = await musicBrainz("release/", ["query": "barcode:\(barcode)", "fmt": "json", "limit": "10"]),
              let s = try? JSONDecoder().decode(MBSearch.self, from: data) else { return nil }
        var seen = Set<String>()
        return (s.releases ?? []).compactMap { r in
            let rel = MBRelease(mbid: r.id, title: r.title, artist: r.artistCredit?.first?.name ?? "",
                                year: String((r.date ?? "").prefix(4)), country: r.country ?? "",
                                label: r.labelInfo?.first?.label?.name ?? "",
                                trackCount: r.trackCount ?? (r.media ?? []).reduce(0) { $0 + ($1.trackCount ?? 0) },
                                format: r.media?.first?.format ?? "")
            return seen.insert((rel.title + "|" + rel.artist).lowercased()).inserted ? rel : nil
        }
    }

    // Album search for people who don't use Apple Music. Covers come from the Cover Art Archive.

    /// Every word has to appear in the album title or the artist.
    static func musicBrainzAlbums(term: String, limit: Int = 10) async -> [AlbumResult] {
        let words = Array(TextNormalizer.tokens(term).prefix(8))
        return await musicBrainzAlbums(words.map { "(releasegroup:\($0) OR artist:\($0))" }.joined(separator: " AND "), words: words, limit: limit)
    }

    /// For text read from a cover: allows small spelling mistakes in both.
    static func musicBrainzAlbums(artist: String, title: String, limit: Int = 5) async -> [AlbumResult] {
        let a = Array(TextNormalizer.tokens(artist).prefix(5)), t = Array(TextNormalizer.tokens(title).prefix(6))
        guard !a.isEmpty, !t.isEmpty else { return [] }
        let all = { (field: String, words: [String]) in words.map { "\(field):\($0)\($0.count >= 3 ? "~" : "")" } }
        return await musicBrainzAlbums((all("artist", a) + all("releasegroup", t)).joined(separator: " AND "), words: a + t, limit: limit)
    }

    /// At least one title word and one artist word are among `words` (for noisy cover text).
    static func musicBrainzAlbums(anyOf words: [String], limit: Int = 10) async -> [AlbumResult] {
        let words = Array(words.prefix(12))
        guard !words.isEmpty else { return [] }
        let any = { (field: String) in "(" + words.map { "\(field):\($0)" }.joined(separator: " OR ") + ")" }
        return await musicBrainzAlbums(any("releasegroup") + " AND " + any("artist"), words: words, limit: limit)
    }

    private static func musicBrainzAlbums(_ query: String, words: [String], limit: Int) async -> [AlbumResult] {
        struct R: Decodable {
            struct Credit: Decodable { let name: String; let joinphrase: String? }
            struct Release: Decodable { let id: String }
            struct Group: Decodable {
                let id: String; let title: String; let date: String?
                let credit: [Credit]?; let releases: [Release]?; let secondary: [String]?
                enum CodingKeys: String, CodingKey {
                    case id, title, releases
                    case date = "first-release-date", credit = "artist-credit", secondary = "secondary-types"
                }
            }
            let groups: [Group]?
            enum CodingKeys: String, CodingKey { case groups = "release-groups" }
        }
        guard !query.isEmpty,
              let data = await musicBrainz("release-group", ["query": query, "fmt": "json", "limit": "25"]),
              let r = try? JSONDecoder().decode(R.self, from: data) else { return [] }
        // MusicBrainz ranks tributes and compilations first. The album people mean has the fewest extra
        // words and has been released the most often.
        let wanted = Set(words)
        let ranked = (r.groups ?? []).map { g -> (album: AlbumResult, score: Double) in
            let artist = (g.credit ?? []).map { $0.name + ($0.joinphrase ?? "") }.joined()
            var album = AlbumResult(name: g.title, artist: artist, year: String((g.date ?? "").prefix(4)))
            album.image = URL(string: "https://coverartarchive.org/release-group/\(g.id)/front-250")
            album.imageLarge = URL(string: "https://coverartarchive.org/release-group/\(g.id)/front-500")
            album.artworkSource = "other"
            let own = Set(TextNormalizer.tokens("\(g.title) \(artist)"))
            let fit = own.isEmpty ? 0 : Double(own.filter { w in wanted.contains(w) || (w.count >= 4 && wanted.contains { TextNormalizer.levenshtein($0, w) <= 1 }) }.count) / Double(own.count)
            let score = 2 * fit + log10(Double(1 + (g.releases?.count ?? 0))) / 2 - ((g.secondary ?? []).isEmpty ? 0 : 0.5)
            return (album, score)
        }
        return ranked.sorted { $0.score > $1.score }.prefix(limit).map(\.album)
    }

    static func musicBrainzTracks(mbid: String) async -> [MatchedTrack] {
        struct R: Decodable {
            struct Credit: Decodable { let name: String }
            struct Recording: Decodable { let title: String?; let artistCredit: [Credit]?
                enum CodingKeys: String, CodingKey { case title; case artistCredit = "artist-credit" } }
            struct Track: Decodable { let title: String?; let position: Int?; let recording: Recording? }
            struct Media: Decodable { let position: Int?; let tracks: [Track]? }
            let media: [Media]?
            let artistCredit: [Credit]?
            enum CodingKeys: String, CodingKey { case media; case artistCredit = "artist-credit" }
        }
        guard let data = await musicBrainz("release/\(mbid)", ["inc": "recordings artist-credits", "fmt": "json"], timeout: 10),
              let r = try? JSONDecoder().decode(R.self, from: data) else { return [] }
        return (r.media ?? []).flatMap { m in
            (m.tracks ?? []).map { t in
                MatchedTrack(title: t.title ?? t.recording?.title ?? "",
                             artist: t.recording?.artistCredit?.first?.name ?? r.artistCredit?.first?.name ?? "",
                             disc: m.position, position: t.position, found: false)
            }
        }
    }

    static func coverArt(mbid: String) async -> (small: URL, large: URL)? {
        struct R: Decodable {
            struct Img: Decodable { let front: Bool; let thumbnails: [String: String]? }
            let images: [Img]
        }
        guard let data = await get(URL(string: "https://coverartarchive.org/release/\(mbid)/")!, timeout: 5),
              let r = try? JSONDecoder().decode(R.self, from: data),
              let t = r.images.first(where: \.front)?.thumbnails else { return nil }
        let fix = { (s: String?) in URL(string: (s ?? "").replacingOccurrences(of: "http://", with: "https://")) }
        guard let small = fix(t["250"] ?? t["small"]), let large = fix(t["500"] ?? t["large"]) else { return nil }
        return (small, large)
    }

    // MARK: iTunes / Apple Music catalog
    private struct ITunesResponse: Decodable {
        struct Item: Decodable {
            let wrapperType: String?
            let collectionId: Int?
            let collectionName: String?
            let artistName: String?
            let artworkUrl100: String?
            let releaseDate: String?
            let trackCount: Int?
            let collectionViewUrl: String?
            let trackId: Int?
            let trackName: String?
            let trackNumber: Int?
            let discNumber: Int?
            let trackTimeMillis: Int?
        }
        let results: [Item]
    }

    private static func albumResult(_ i: ITunesResponse.Item) -> AlbumResult? {
        guard let id = i.collectionId, let name = i.collectionName else { return nil }
        var r = AlbumResult(name: name.replacingOccurrences(of: " - Single", with: "").replacingOccurrences(of: " - EP", with: ""),
                            artist: i.artistName ?? "", year: String((i.releaseDate ?? "").prefix(4)))
        r.appleMusicID = String(id)
        r.appleMusicURL = i.collectionViewUrl
        if let art = i.artworkUrl100 {
            r.image = URL(string: art.replacingOccurrences(of: "100x100bb", with: "300x300bb"))
            r.imageLarge = URL(string: art.replacingOccurrences(of: "100x100bb", with: "600x600bb"))
        }
        r.totalTracks = i.trackCount
        return r
    }

    static func appleMusicAlbums(term: String, limit: Int = 5) async -> [AlbumResult] {
        guard !term.trimmingCharacters(in: .whitespaces).isEmpty,
              let data = await get(url("https://itunes.apple.com/search", ["term": term, "entity": "album", "limit": "\(limit)", "country": AppConfig.storefront]), timeout: 6),
              let r = try? JSONDecoder().decode(ITunesResponse.self, from: data) else { return [] }
        return r.results.compactMap(albumResult)
    }

    /// Albums found through their songs. The iTunes album search misses many soundtracks and
    /// compilations (e.g. the 1978 Grease soundtrack) that a song search surfaces immediately.
    static func appleMusicAlbumsViaSongs(term: String, maxAlbums: Int = 6) async -> [AlbumResult] {
        guard !term.trimmingCharacters(in: .whitespaces).isEmpty,
              let data = await get(url("https://itunes.apple.com/search", ["term": term, "entity": "song", "limit": "20", "country": AppConfig.storefront]), timeout: 6),
              let r = try? JSONDecoder().decode(ITunesResponse.self, from: data) else { return [] }
        var ids: [Int] = []
        for item in r.results { if let id = item.collectionId, !ids.contains(id) { ids.append(id) } }
        return await appleMusicAlbums(ids: Array(ids.prefix(maxAlbums)))
    }

    static func appleMusicAlbums(ids: [Int]) async -> [AlbumResult] {
        guard !ids.isEmpty,
              let data = await get(url("https://itunes.apple.com/lookup", ["id": ids.map(String.init).joined(separator: ","), "country": AppConfig.storefront]), timeout: 6),
              let r = try? JSONDecoder().decode(ITunesResponse.self, from: data) else { return [] }
        let albums = r.results.filter { $0.wrapperType == "collection" }.compactMap(albumResult)
        return ids.compactMap { id in albums.first { $0.appleMusicID == String(id) } }
    }

    static func appleMusicAlbum(artist: String, title: String) async -> AlbumResult? {
        let results = await appleMusicAlbums(term: "\(artist) \(title)", limit: 5)
        let wantArtist = TextNormalizer.normalize(artist)
        let wantTitle = TextNormalizer.normalize(title)
        return results.first { TextNormalizer.normalize($0.artist) == wantArtist && TextNormalizer.normalize($0.name) == wantTitle }
            ?? results.first { TextNormalizer.normalize($0.artist).contains(wantArtist) || wantArtist.contains(TextNormalizer.normalize($0.artist)) }
            ?? results.first
    }

    static func appleMusicAlbum(upc: String) async -> AlbumResult? {
        guard let data = await get(url("https://itunes.apple.com/lookup", ["upc": upc, "entity": "album", "country": AppConfig.storefront]), timeout: 6),
              let r = try? JSONDecoder().decode(ITunesResponse.self, from: data) else { return nil }
        return r.results.first(where: { $0.wrapperType == "collection" }).flatMap(albumResult)
    }

    static func appleMusicTracks(albumID: String) async -> [TrackRow] {
        guard let data = await get(url("https://itunes.apple.com/lookup", ["id": albumID, "entity": "song", "country": AppConfig.storefront]), timeout: 6),
              let r = try? JSONDecoder().decode(ITunesResponse.self, from: data) else { return [] }
        return r.results.filter { $0.wrapperType == "track" }
            .sorted { (($0.discNumber ?? 1), ($0.trackNumber ?? 0)) < (($1.discNumber ?? 1), ($1.trackNumber ?? 0)) }
            .map { TrackRow(id: String($0.trackId ?? 0), number: $0.trackNumber ?? 0, title: $0.trackName ?? "", durationMs: $0.trackTimeMillis) }
    }
}
