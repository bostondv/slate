import Foundation
import Observation
import SlateCore

/// The Drive connection in the Keychain. The core calls this from background threads.
final class KeychainDriveStore: NSObject, AppleDriveStore {
    private enum Key {
        static let refreshToken = "driveRefreshToken"
        static let email = "driveEmail"
        static let needsReconnect = "driveNeedsReconnect"
    }

    private let keychain: KeychainStore

    init(keychain: KeychainStore) {
        self.keychain = keychain
    }

    func load() -> DriveCredentials? {
        guard let token = keychain.string(forKey: Key.refreshToken), !token.isEmpty else { return nil }
        return DriveCredentials(refreshToken: token, email: keychain.string(forKey: Key.email) ?? "")
    }

    func save(credentials: DriveCredentials?) {
        keychain.setString(credentials?.refreshToken, forKey: Key.refreshToken)
        keychain.setString(credentials?.email, forKey: Key.email)
    }

    func needsReconnect() -> Bool {
        keychain.string(forKey: Key.needsReconnect) == "1"
    }

    func setNeedsReconnect(value: Bool) {
        keychain.setString(value ? "1" : nil, forKey: Key.needsReconnect)
    }
}

extension DriveConfig {
    /// The OAuth client from the app's Info.plist (set in LocalSigning.xcconfig). Blank hides every Drive surface.
    static func fromApp() -> DriveConfig {
        func value(_ plistKey: String, _ environmentKey: String) -> String {
            #if DEBUG
            if let override = ProcessInfo.processInfo.environment[environmentKey] { return override }
            #endif
            return (Bundle.main.object(forInfoDictionaryKey: plistKey) as? String) ?? ""
        }
        var oauth = DriveConfig.companion.DEFAULT_OAUTH_BASE_URL
        var api = DriveConfig.companion.DEFAULT_API_BASE_URL
        #if DEBUG
        // Points a test run at a local stand-in for Google
        if let base = ProcessInfo.processInfo.environment["SLATE_DRIVE_BASE_URL"] {
            oauth = base
            api = base
        }
        #endif
        return DriveConfig(
            clientId: value("SlateGoogleClientId", "SLATE_GOOGLE_CLIENT_ID"),
            clientSecret: value("SlateGoogleClientSecret", "SLATE_GOOGLE_CLIENT_SECRET"),
            oauthBaseUrl: oauth,
            apiBaseUrl: api
        )
    }
}

public struct SwiftDriveRecording: Identifiable, Hashable, Sendable {
    public let id: String
    public let title: String
    public let summary: String
    public let sizeBytes: Int64
    public let channelName: String
    public let startMs: Int64
    public let endMs: Int64

    public var durationMs: Int64 { max(0, endMs - startMs) }

    /// "BBC One · Jan 3, 8:00 PM · 1.2 GB"
    public var caption: String {
        var parts: [String] = []
        if !channelName.isEmpty { parts.append(channelName) }
        if startMs > 0 {
            let date = Date(timeIntervalSince1970: TimeInterval(startMs) / 1000)
            parts.append(date.formatted(date: .abbreviated, time: .shortened))
        }
        if sizeBytes > 0 { parts.append(SlateTimeFormatter.formatBytes(sizeBytes)) }
        return parts.joined(separator: " · ")
    }

    public var playbackRequest: SwiftPlaybackRequest {
        SwiftPlaybackRequest(
            itemKey: "drive:\(id)",
            title: title,
            subtitle: channelName,
            mediaType: .movie,
            streamUrl: "drive:\(id)",
            durationMs: durationMs,
            driveFileId: id
        )
    }
}

/// Google Drive on this iPhone or iPad: the connection and the recordings the active profile sees.
@MainActor
@Observable
public final class DriveManager {
    public enum Connection: Equatable {
        case notConfigured
        case disconnected
        case connected(email: String)
        case needsReconnect(email: String)
    }

    public enum ConnectStep: Equatable {
        case starting
        case waiting(code: String, url: String)
        case expired
        case denied
        case failed(String)
        case connected(email: String)
    }

    public enum ListState: Equatable {
        case idle, loading, loaded, offline, disconnected, needsReconnect, error
    }

    public private(set) var connection: Connection = .notConfigured
    /// Non-nil while the connect screen is up.
    public private(set) var connectStep: ConnectStep?
    public private(set) var recordings: [SwiftDriveRecording] = []
    public private(set) var listState: ListState = .idle
    public private(set) var deleteError: String?

    public var isAvailable: Bool { connection != .notConfigured }

    private let core: SlateAppleCore
    private let drive: AppleDrive
    private var listGeneration = 0
    private var connectGeneration = 0

    /// Called after the viewer connects or disconnects, so the change syncs.
    var onChanged: (@MainActor () async -> Void)?

    init(core: SlateAppleCore, keychain: KeychainStore) {
        self.core = core
        self.drive = core.configureDrive(config: .fromApp(), store: KeychainDriveStore(keychain: keychain))
        refreshConnection()
    }

    public func refreshConnection() {
        let current = drive.connection()
        switch current.status {
        case "connected": connection = .connected(email: current.email)
        case "reconnect": connection = .needsReconnect(email: current.email)
        case "disconnected": connection = .disconnected
        default: connection = .notConfigured
        }
    }

    public func startConnect() {
        connectGeneration += 1
        let generation = connectGeneration
        connectStep = .starting
        drive.startConnect { [weak self] state in
            let phase = state.phase
            let step: ConnectStep
            switch phase {
            case "waiting": step = .waiting(code: state.userCode, url: state.verificationUrl)
            case "expired": step = .expired
            case "denied": step = .denied
            case "failed": step = .failed(state.message)
            case "connected": step = .connected(email: state.email)
            default: step = .starting
            }
            Task { @MainActor [weak self] in
                guard let self, self.connectGeneration == generation else { return }
                self.connectStep = step
                if phase == "connected" {
                    self.refreshConnection()
                    await self.onChanged?()
                }
            }
        }
    }

    public func closeConnect() {
        connectGeneration += 1
        drive.cancelConnect()
        connectStep = nil
    }

    public func disconnect() async {
        try? await drive.disconnect()
        forgetListing()
        refreshConnection()
        await onChanged?()
    }

    /// SLATE sign-out: forgets Drive here without removing it from the account.
    func clearLocal() async {
        closeConnect()
        try? await drive.clearLocal()
        forgetListing()
        refreshConnection()
    }

    private func forgetListing() {
        listGeneration += 1
        recordings = []
        listState = .idle
        deleteError = nil
    }

    public func refreshRecordings(profileId: Int64) async {
        refreshConnection()
        guard isAvailable else { return }
        listGeneration += 1
        let generation = listGeneration
        listState = .loading
        let listing = try? await core.listDriveRecordings(profileId: profileId)
        // A newer refresh (another profile) wins
        guard generation == listGeneration else { return }
        refreshConnection()
        switch listing?.status {
        case "loaded":
            recordings = (listing?.recordings ?? []).map {
                SwiftDriveRecording(
                    id: $0.fileId,
                    title: $0.title,
                    summary: $0.description_,
                    sizeBytes: $0.sizeBytes,
                    channelName: $0.channelName,
                    startMs: $0.startMs,
                    endMs: $0.endMs
                )
            }
            listState = .loaded
        case "offline":
            listState = .offline
        case "reconnect":
            recordings = []
            listState = .needsReconnect
        case "disconnected":
            recordings = []
            listState = .disconnected
        default:
            listState = .error
        }
    }

    /// On a profile switch: nothing from the previous profile may stay on screen.
    func profileChanged() {
        forgetListing()
    }

    public func delete(_ recording: SwiftDriveRecording) async {
        do {
            if let problem = try await drive.delete(fileId: recording.id) {
                deleteError = problem
                refreshConnection()
            } else {
                deleteError = nil
                recordings.removeAll { $0.id == recording.id }
            }
        } catch {
            deleteError = "Couldn't delete it from Google Drive. Check the connection and try again."
        }
    }

    func mediaURL(fileId: String) -> URL? {
        URL(string: drive.mediaUrl(fileId: fileId))
    }

    func accessToken(forceRefresh: Bool) async -> String? {
        let token = try? await drive.accessToken(forceRefresh: forceRefresh)
        refreshConnection()
        return token
    }
}
