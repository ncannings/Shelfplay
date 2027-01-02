import Foundation
import Observation

@MainActor
@Observable
final class AppSettings {
    private let defaults = UserDefaults.standard

    var preferredService: MusicService {
        didSet { defaults.set(preferredService.rawValue, forKey: "preferredService") }
    }
    /// False until the user has picked a service; the picker is shown first.
    var serviceChosen: Bool {
        didSet { defaults.set(serviceChosen, forKey: "serviceChosen") }
    }
    var spotifyDeviceID: String {
        didSet { defaults.set(spotifyDeviceID, forKey: "spotifyDeviceID") }
    }
    var spotifyDeviceName: String {
        didSet { defaults.set(spotifyDeviceName, forKey: "spotifyDeviceName") }
    }
    var saveToSpotifyLibrary: Bool {
        didSet { defaults.set(saveToSpotifyLibrary, forKey: "saveToSpotifyLibrary") }
    }
    var familyCode: String {
        didSet { defaults.set(familyCode, forKey: "familyCode") }
    }
    /// Spotify's development mode only allows a handful of invited accounts, so connecting is hidden
    /// until unlocked with the operator's access code (the worker's ADMIN_CODE).
    var spotifyUnlocked: Bool {
        didSet { defaults.set(spotifyUnlocked, forKey: "spotifyUnlocked") }
    }
    /// Scan automatically (barcodes as seen, covers once held steady) vs only on the shutter.
    var autoCapture: Bool {
        didSet { defaults.set(autoCapture, forKey: "autoCapture") }
    }
    var spotifyClientIDOverride: String {
        didSet { defaults.set(spotifyClientIDOverride, forKey: "spotifyClientIDOverride") }
    }

    init() {
        preferredService = MusicService(rawValue: defaults.string(forKey: "preferredService") ?? "") ?? .appleMusic
        serviceChosen = defaults.bool(forKey: "serviceChosen")
        spotifyDeviceID = defaults.string(forKey: "spotifyDeviceID") ?? ""
        spotifyDeviceName = defaults.string(forKey: "spotifyDeviceName") ?? ""
        saveToSpotifyLibrary = defaults.bool(forKey: "saveToSpotifyLibrary")
        familyCode = defaults.string(forKey: "familyCode") ?? ""
        spotifyClientIDOverride = defaults.string(forKey: "spotifyClientIDOverride") ?? ""
        autoCapture = defaults.object(forKey: "autoCapture") as? Bool ?? true
        spotifyUnlocked = defaults.bool(forKey: "spotifyUnlocked")
    }
}
