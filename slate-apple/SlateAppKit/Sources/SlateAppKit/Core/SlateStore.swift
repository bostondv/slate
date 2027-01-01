import Foundation
import Observation
import SlateCore

/// Central app store backed by `SlateCore.SlateAppleCore` (Room SQLite + FTS5 + sync + cloud).
/// Strictly scoped to iPhone & iPad (no DVR / recording state).
@MainActor
@Observable
public final class SlateStore {
    // MARK: - Constants

    public static let defaultCloudHost = "https://api.getslate.fyi"
    private static let maxRecentSearches = 12

    private enum DefaultsKey {
        static let activeProfileId = "slate.ios.activeProfileId"
        static let recentSearches = "slate.ios.recentSearches"
        static let preferredEngine = "slate.ios.preferredEngine"
        static let autoPiP = "slate.ios.autoPiP"
        static let defaultSubtitleLang = "slate.ios.defaultSubtitleLang"
        static let subtitleSize = "slate.ios.subtitleSize"
        static let defaultAspectMode = "slate.ios.defaultAspectMode"
        static let sleepTimerMinutes = "slate.ios.sleepTimerMinutes"
    }

    // MARK: - Dependencies

    private let core: SlateAppleCore
    private let keychain: KeychainStore
    private let defaults: UserDefaults
    private var toastTask: Task<Void, Never>?
    public let drive: DriveManager

    // MARK: - Bootstrap & Core Data State

    public var isBootstrapping: Bool = true
    public var hasCompletedInitialLoad: Bool = false

    public var profiles: [SwiftProfile] = []
    public var activeProfile: SwiftProfile?
    public var playlists: [SwiftPlaylist] = []
    public var homeFeed: SwiftHomeFeed = SwiftHomeFeed()
    public var liveCategories: [SwiftLiveCategory] = []
    public var liveChannels: [SwiftLiveChannel] = []
    public var epgByChannel: [String: [SwiftEpgProgram]] = [:]
    public var customGroups: [SwiftCustomGroup] = []
    public var continueWatching: [SwiftWatchHistoryItem] = []
    public var savedItems: [SwiftMediaItem] = []
    public var watchHistory: [SwiftWatchHistoryItem] = []
    public var downloads: [SwiftDownloadItem] = []

    // MARK: - Sync & Feedback State

    public var isSyncing: Bool = false
    public var syncStatusText: String = ""
    public var syncProgress: Double = 0
    public var accountSyncStatus: String = "off" // "off", "idle", "syncing", "paused", "error"
    public var lastAccountSyncMs: Int64 = 0
    public var toastMessage: String?
    public var toastIsError: Bool = false
    private var accountSyncDebounceTask: Task<Void, Never>?

    // MARK: - Navigation & Overlay State

    public var selectedTab: SlateDestination = .home
    public var originTab: SlateDestination = .home
    public var navigationPath: [DetailRoute] = []
    public var activeOverlay: OverlayRoute?
    public var activePlayback: SwiftPlaybackRequest?

    // MARK: - Cloud & Entitlement State

    public var entitlement: SwiftEntitlement?
    public var isPremium: Bool = false
    public var cloudConfig: SwiftCloudConfig?
    public var linkedDevices: [SwiftCloudDevice] = []
    public var deviceId: String = ""
    public var emailHint: String = ""
    public var isLinked: Bool = false

    // MARK: - Search & Preferences

    public var recentSearches: [String] = []

    public var preferredEngine: String {
        didSet { defaults.set(preferredEngine, forKey: DefaultsKey.preferredEngine) }
    }
    public var autoPiP: Bool {
        didSet { defaults.set(autoPiP, forKey: DefaultsKey.autoPiP) }
    }
    public var defaultSubtitleLang: String {
        didSet {
            defaults.set(defaultSubtitleLang, forKey: DefaultsKey.defaultSubtitleLang)
            if oldValue != defaultSubtitleLang { noteLocalChange() }
        }
    }
    public var subtitleSize: String {
        didSet {
            defaults.set(subtitleSize, forKey: DefaultsKey.subtitleSize)
            if oldValue != subtitleSize { noteLocalChange() }
        }
    }
    public var defaultAspectMode: String {
        didSet { defaults.set(defaultAspectMode, forKey: DefaultsKey.defaultAspectMode) }
    }
    public var sleepTimerMinutes: Int {
        didSet { defaults.set(sleepTimerMinutes, forKey: DefaultsKey.sleepTimerMinutes) }
    }

    public var activeProfileId: Int64 {
        activeProfile?.id ?? 1
    }

    // MARK: - Init

    public init(
        dbPath: String? = nil,
        keychain: KeychainStore = .shared,
        defaults: UserDefaults = .standard
    ) {
        self.keychain = keychain
        self.defaults = defaults

        let resolvedPath = dbPath ?? Self.defaultDatabasePath()
        Self.ensureParentDirectory(for: resolvedPath)
        self.core = SlateAppleCore.companion.open(dbPath: resolvedPath)
        // Before any sync: the sync has to see the Drive connection this device holds
        self.drive = DriveManager(core: core, keychain: keychain)

        // Restore preferences
        self.recentSearches = defaults.stringArray(forKey: DefaultsKey.recentSearches) ?? []
        self.preferredEngine = defaults.string(forKey: DefaultsKey.preferredEngine) ?? "auto"
        self.autoPiP = defaults.object(forKey: DefaultsKey.autoPiP) as? Bool ?? true
        self.defaultSubtitleLang = defaults.string(forKey: DefaultsKey.defaultSubtitleLang) ?? "en"
        self.subtitleSize = defaults.string(forKey: DefaultsKey.subtitleSize) ?? "medium"
        self.defaultAspectMode = defaults.string(forKey: DefaultsKey.defaultAspectMode) ?? "fit"
        self.sleepTimerMinutes = defaults.integer(forKey: DefaultsKey.sleepTimerMinutes)

        // Restore Keychain account metadata
        self.deviceId = keychain.string(forKey: KeychainStore.Key.deviceId) ?? ""
        self.emailHint = keychain.string(forKey: KeychainStore.Key.emailHint) ?? ""
        let token = keychain.string(forKey: KeychainStore.Key.deviceToken) ?? ""
        self.isLinked = !token.isEmpty

        if let jws = keychain.string(forKey: KeychainStore.Key.entitlementJws),
           !jws.isEmpty,
           !self.deviceId.isEmpty {
            #if DEBUG
            let allowStaging = true
            #else
            let allowStaging = false
            #endif
            if let verified = core.verifyEntitlement(token: jws, deviceId: self.deviceId, allowStaging: allowStaging) {
                let ent = SwiftEntitlement(verified)
                self.entitlement = ent
                self.isPremium = ent.premium
            }
        }

        drive.onChanged = { [weak self] in
            await self?.syncAccountNow()
        }
    }

    deinit {
        core.close()
    }

    public static func defaultDatabasePath() -> String {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base
            .appendingPathComponent("slate", isDirectory: true)
            .appendingPathComponent("slate.db")
            .path
    }

    private static func ensureParentDirectory(for dbPath: String) {
        let dir = URL(fileURLWithPath: dbPath).deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    }

    // MARK: - Bootstrap & Refresh

    public func bootstrap() async {
        isBootstrapping = true
        defer {
            isBootstrapping = false
            hasCompletedInitialLoad = true
        }

        await refreshProfiles()
        await refreshPlaylists()
        await refreshActiveProfileContent()
        await refreshDownloads()

        if isLinked {
            await configureAccountSyncFromKeychain()
            await syncAccountNow()
        }

        if playlists.isEmpty {
            activeOverlay = .setup(isAddingSource: false)
        }
    }

    public func onForeground() async {
        guard isLinked else { return }
        await configureAccountSyncFromKeychain()
        await refreshLinkedDevices()
        await syncAccountNow()
    }

    public func refreshActiveProfileContent() async {
        let profileId = activeProfileId
        async let home: () = loadHomeFeed(profileId: profileId)
        async let liveCats: () = loadLiveCategories(profileId: profileId)
        async let liveChs: () = loadLiveChannels(categoryId: nil, favoritesOnly: false)
        async let groups: () = loadCustomGroups(profileId: profileId)
        async let cont: () = loadContinueWatching(profileId: profileId)
        async let saved: () = loadSavedItems(profileId: profileId)
        async let hist: () = loadWatchHistory(profileId: profileId)
        _ = await (home, liveCats, liveChs, groups, cont, saved, hist)
    }

    // MARK: - Navigation & Overlays

    public func selectTab(_ destination: SlateDestination) {
        if destination != .search && destination != .settings {
            originTab = destination
        }
        selectedTab = destination
        navigationPath = []
    }

    public func pushDetail(_ route: DetailRoute) {
        navigationPath.append(route)
    }

    public func popDetail() {
        if !navigationPath.isEmpty {
            navigationPath.removeLast()
        }
    }

    public func openSearch() {
        if selectedTab != .search && selectedTab != .settings {
            originTab = selectedTab
        }
        selectedTab = .search
    }

    public func openSettings() {
        if selectedTab != .search && selectedTab != .settings {
            originTab = selectedTab
        }
        selectedTab = .settings
    }

    public func returnFromTransientTab() {
        selectedTab = originTab
    }

    public func dismissOverlay() {
        activeOverlay = nil
    }

    public func startPlayback(_ request: SwiftPlaybackRequest) {
        activePlayback = request
    }

    public func stopPlayback() {
        activePlayback = nil
    }

    /// Connecting needs Premium, as recording does. Reconnecting an existing connection doesn't ask again.
    public func connectDrive() {
        if case .needsReconnect = drive.connection {
            drive.startConnect()
        } else if isPremium {
            drive.startConnect()
        } else {
            activeOverlay = .premium
        }
    }

    public func showToast(_ message: String, isError: Bool = false) {
        toastTask?.cancel()
        toastMessage = message
        toastIsError = isError
        toastTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3.5))
            guard !Task.isCancelled else { return }
            self?.toastMessage = nil
        }
    }

    public func dismissToast() {
        toastTask?.cancel()
        toastMessage = nil
    }

    // MARK: - Playlists & Sync

    public func refreshPlaylists() async {
        do {
            playlists = try await core.listPlaylists().map(SwiftPlaylist.init)
        } catch {
            showToast("Could not load playlists", isError: true)
        }
    }

    @discardableResult
    public func addXtreamPlaylist(
        name: String,
        serverUrl: String,
        username: String,
        password: String,
        epgUrl: String = ""
    ) async throws -> Int64 {
        let id = try await core.addXtreamPlaylist(
            name: name,
            serverUrl: serverUrl,
            username: username,
            password: password,
            epgUrl: epgUrl
        ).int64Value
        await refreshPlaylists()
        noteLocalChange()
        return id
    }

    @discardableResult
    public func addM3uPlaylist(
        name: String,
        m3uUrl: String,
        epgUrl: String = ""
    ) async throws -> Int64 {
        let id = try await core.addM3uPlaylist(
            name: name,
            m3uUrl: m3uUrl,
            epgUrl: epgUrl
        ).int64Value
        await refreshPlaylists()
        noteLocalChange()
        return id
    }

    @discardableResult
    public func addStalkerPlaylist(
        name: String,
        portalUrl: String,
        macAddress: String
    ) async throws -> Int64 {
        let id = try await core.addStalkerPlaylist(
            name: name,
            portalUrl: portalUrl,
            macAddress: macAddress
        ).int64Value
        await refreshPlaylists()
        noteLocalChange()
        return id
    }

    @discardableResult
    public func addPersonalServerPlaylist(
        name: String,
        protocol protocolName: String,
        serverUrl: String,
        token: String,
        userId: String = ""
    ) async throws -> Int64 {
        let id = try await core.addPersonalServerPlaylist(
            name: name,
            protocol: protocolName,
            serverUrl: serverUrl,
            token: token,
            userId: userId
        ).int64Value
        await refreshPlaylists()
        noteLocalChange()
        return id
    }

    public func deletePlaylist(id: Int64) async {
        do {
            try await core.deletePlaylist(playlistId: id)
            await refreshPlaylists()
            await refreshActiveProfileContent()
            noteLocalChange()
            showToast("Playlist removed")
        } catch {
            showToast("Failed to remove playlist", isError: true)
        }
    }

    @discardableResult
    public func syncPlaylist(id: Int64) async throws -> SwiftSyncResult {
        isSyncing = true
        syncProgress = 0.05
        syncStatusText = "Starting sync…"
        defer {
            isSyncing = false
        }

        let result = try await core.syncPlaylist(playlistId: id) { [weak self] message, progress in
            let progressValue = Double(progress.floatValue)
            Task { @MainActor [weak self] in
                self?.syncStatusText = message
                self?.syncProgress = progressValue
            }
        }
        syncProgress = 1.0
        syncStatusText = "Sync complete"

        await refreshPlaylists()
        await refreshActiveProfileContent()
        return SwiftSyncResult(result)
    }

    public func syncAllPlaylists() async {
        guard !playlists.isEmpty, !isSyncing else { return }
        for playlist in playlists {
            do {
                _ = try await syncPlaylist(id: playlist.id)
            } catch {
                showToast("Sync failed for \(playlist.name)", isError: true)
            }
        }
        showToast("Sync complete")
    }

    // MARK: - Profiles & PIN

    public func refreshProfiles() async {
        do {
            let loaded = try await core.listProfiles().map(SwiftProfile.init)
            profiles = loaded
            let savedId = Int64(defaults.integer(forKey: DefaultsKey.activeProfileId))
            if let matched = loaded.first(where: { $0.id == savedId }) {
                activeProfile = matched
            } else if let current = activeProfile, let refreshed = loaded.first(where: { $0.id == current.id }) {
                activeProfile = refreshed
            } else if let first = loaded.first {
                activeProfile = first
                defaults.set(Int(first.id), forKey: DefaultsKey.activeProfileId)
            }
        } catch {
            showToast("Could not load profiles", isError: true)
        }
    }

    public func selectProfile(_ profile: SwiftProfile) async {
        activeProfile = profile
        defaults.set(Int(profile.id), forKey: DefaultsKey.activeProfileId)
        drive.profileChanged()
        navigationPath = []
        await refreshActiveProfileContent()
    }

    @discardableResult
    public func upsertProfile(
        id: Int64 = 0,
        name: String,
        isKids: Bool,
        avatarKey: String,
        accentHex: UInt64,
        pin: String? = nil,
        existingPinHash: String = ""
    ) async throws -> Int64 {
        let pinHash: String
        if let pin {
            pinHash = pin.isEmpty ? "" : core.hashPin(pin: pin)
        } else {
            pinHash = existingPinHash
        }
        let savedId = try await core.upsertProfile(
            id: id,
            name: name,
            isKids: isKids,
            avatarKey: avatarKey,
            accentHex: Int64(bitPattern: accentHex),
            pinHash: pinHash
        ).int64Value
        await refreshProfiles()
        noteLocalChange()
        return savedId
    }

    public func deleteProfile(id: Int64) async {
        do {
            try await core.deleteProfile(id: id)
            await refreshProfiles()
            await refreshActiveProfileContent()
            noteLocalChange()
            showToast("Profile deleted")
        } catch {
            showToast("Could not delete profile", isError: true)
        }
    }

    public func verifyPin(_ pin: String, for profile: SwiftProfile) -> Bool {
        core.verifyPin(pin: pin, hash: profile.pinHash)
    }

    public func hashPin(_ pin: String) -> String {
        core.hashPin(pin: pin)
    }

    // MARK: - Home, Live TV, VOD, Detail, Episodes, Person

    public func loadHomeFeed(profileId: Int64? = nil) async {
        let pid = profileId ?? activeProfileId
        do {
            let dto = try await core.getHomeFeed(profileId: pid)
            homeFeed = SwiftHomeFeed(dto)
        } catch {
            // Keep existing home feed on transient error
        }
    }

    public func getDiscoverFeed(mediaType: SlateMediaType) async -> SwiftHomeFeed {
        do {
            let dto = try await core.getDiscoverFeed(mediaType: mediaType.rawValue, profileId: activeProfileId)
            return SwiftHomeFeed(dto)
        } catch {
            return SwiftHomeFeed()
        }
    }

    public func getMoreLikeThis(itemKey: String, shownKeys: [String] = []) async -> [SwiftMediaItem] {
        (try? await core.getMoreLikeThis(
            itemKey: itemKey,
            profileId: activeProfileId,
            shownKeys: shownKeys
        ).map(SwiftMediaItem.init)) ?? []
    }

    public func getSearchPicks() async -> [SwiftHomeShelf] {
        (try? await core.getSearchPicks(profileId: activeProfileId).map(SwiftHomeShelf.init)) ?? []
    }

    public func sortRecommended(mediaType: SlateMediaType, items: [SwiftMediaItem]) async -> [SwiftMediaItem] {
        guard items.count > 1 else { return items }
        let orderedKeys = (try? await core.sortRecommended(
            mediaType: mediaType.rawValue,
            profileId: activeProfileId,
            itemKeys: items.map(\.itemKey)
        )) ?? items.map(\.itemKey)
        let byKey = Dictionary(uniqueKeysWithValues: items.map { ($0.itemKey, $0) })
        return orderedKeys.compactMap { byKey[$0] }
    }

    public func getStreamingServiceFeed(mediaType: SlateMediaType, providerId: String) async -> [SwiftHomeShelf] {
        (try? await core.getStreamingServiceFeed(
            mediaType: mediaType.rawValue,
            providerId: providerId,
            profileId: activeProfileId
        ).map(SwiftHomeShelf.init)) ?? []
    }

    public func resetRecommendations() async {
        try? await core.resetRecommendations(profileId: activeProfileId)
        await loadHomeFeed()
        noteLocalChange()
        showToast("Recommendations reset")
    }

    public func loadLiveCategories(profileId: Int64? = nil) async {
        let pid = profileId ?? activeProfileId
        do {
            liveCategories = try await core.getLiveCategories(profileId: pid).map(SwiftLiveCategory.init)
        } catch {
            // Ignore transient error
        }
    }

    public func loadLiveChannels(categoryId: String?, favoritesOnly: Bool) async {
        do {
            liveChannels = try await core.getLiveChannels(
                profileId: activeProfileId,
                categoryId: categoryId,
                favoritesOnly: favoritesOnly
            ).map(SwiftLiveChannel.init)
        } catch {
            // Ignore transient error
        }
    }

    public func loadEpg(for channelIds: [String], startMs: Int64, endMs: Int64) async {
        guard !channelIds.isEmpty else { return }
        do {
            let programmes = try await core.getEpgForChannels(
                channelIds: channelIds,
                startMs: startMs,
                endMs: endMs
            ).map(SwiftEpgProgram.init)
            var grouped = epgByChannel
            for programme in programmes {
                grouped[programme.epgChannelId, default: []].append(programme)
            }
            for id in channelIds {
                grouped[id]?.sort { $0.startEpochMs < $1.startEpochMs }
            }
            epgByChannel = grouped
        } catch {
            // Ignore transient EPG load failure
        }
    }

    public func getVodCategories(mediaType: SlateMediaType) async -> [SwiftVodCategory] {
        (try? await core.getVodCategories(mediaType: mediaType.rawValue).map(SwiftVodCategory.init)) ?? []
    }

    public func getVodItems(
        mediaType: SlateMediaType,
        categoryId: String? = nil,
        sort: String = "quality",
        limit: Int = 60,
        offset: Int = 0
    ) async -> [SwiftMediaItem] {
        (try? await core.getVodItems(
            mediaType: mediaType.rawValue,
            categoryId: categoryId,
            sort: sort,
            limit: Int32(limit),
            offset: Int32(offset)
        ).map(SwiftMediaItem.init)) ?? []
    }

    public func getItemDetail(itemKey: String) async -> SwiftItemDetail? {
        guard let dto = try? await core.getItemDetail(itemKey: itemKey, profileId: activeProfileId) else {
            return nil
        }
        return SwiftItemDetail(dto)
    }

    public func getEpisodesForSeries(itemKey: String) async -> [SwiftSeason] {
        (try? await core.getEpisodesForSeries(itemKey: itemKey, profileId: activeProfileId).map(SwiftSeason.init)) ?? []
    }

    public func getStreamsForItem(itemKey: String) async -> [SwiftStreamOption] {
        (try? await core.getStreamsForItem(itemKey: itemKey).map(SwiftStreamOption.init)) ?? []
    }

    public func getPersonCredits(personName: String) async -> [SwiftMediaItem] {
        (try? await core.getPersonCredits(personName: personName).map(SwiftMediaItem.init)) ?? []
    }

    // MARK: - Search

    public func search(query: String, limit: Int = 40) async -> SwiftSearchResults {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return SwiftSearchResults() }
        do {
            let dto = try await core.search(query: trimmed, profileId: activeProfileId, limit: Int32(limit))
            return SwiftSearchResults(dto)
        } catch {
            return SwiftSearchResults(query: trimmed)
        }
    }

    public func recordRecentSearch(_ query: String) {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        var updated = recentSearches.filter { $0.caseInsensitiveCompare(trimmed) != .orderedSame }
        updated.insert(trimmed, at: 0)
        if updated.count > Self.maxRecentSearches {
            updated = Array(updated.prefix(Self.maxRecentSearches))
        }
        recentSearches = updated
        defaults.set(updated, forKey: DefaultsKey.recentSearches)
    }

    public func clearRecentSearches() {
        recentSearches = []
        defaults.removeObject(forKey: DefaultsKey.recentSearches)
    }

    // MARK: - Personalization & Watch Progress

    @discardableResult
    public func toggleFavoriteChannel(channelKey: String) async -> Bool {
        guard let next = try? await core.toggleFavoriteChannel(profileId: activeProfileId, channelKey: channelKey).boolValue else {
            return false
        }
        await loadLiveChannels(categoryId: nil, favoritesOnly: false)
        await loadHomeFeed()
        noteLocalChange()
        return next
    }

    @discardableResult
    public func toggleSaved(item: SwiftMediaItem) async -> Bool {
        guard let next = try? await core.toggleSaved(
            profileId: activeProfileId,
            itemKey: item.itemKey,
            mediaType: item.mediaType.rawValue,
            title: item.title,
            posterUrl: item.posterUrl
        ).boolValue else {
            return false
        }
        await loadSavedItems()
        noteLocalChange()
        return next
    }

    public func setVote(itemKey: String, vote: Int) async {
        try? await core.setVote(profileId: activeProfileId, itemKey: itemKey, vote: Int32(vote))
        await loadHomeFeed()
        noteLocalChange()
    }

    public func saveWatchProgress(
        itemKey: String,
        mediaType: SlateMediaType,
        title: String,
        posterUrl: String,
        positionMs: Int64,
        durationMs: Int64,
        seasonNum: Int = 0,
        episodeNum: Int = 0,
        episodeTitle: String = ""
    ) async {
        try? await core.saveWatchProgress(
            profileId: activeProfileId,
            itemKey: itemKey,
            mediaType: mediaType.rawValue,
            title: title,
            posterUrl: posterUrl,
            positionMs: positionMs,
            durationMs: durationMs,
            seasonNum: Int32(seasonNum),
            episodeNum: Int32(episodeNum),
            episodeTitle: episodeTitle
        )
        await loadContinueWatching()
        await loadWatchHistory()
        noteLocalChange()
    }

    public func loadContinueWatching(profileId: Int64? = nil) async {
        let pid = profileId ?? activeProfileId
        if let items = try? await core.getContinueWatching(profileId: pid).map(SwiftWatchHistoryItem.init) {
            continueWatching = items
        }
    }

    public func loadSavedItems(profileId: Int64? = nil) async {
        let pid = profileId ?? activeProfileId
        if let items = try? await core.getSavedItems(profileId: pid).map(SwiftMediaItem.init) {
            savedItems = items
        }
    }

    public func loadWatchHistory(profileId: Int64? = nil, limit: Int = 100) async {
        let pid = profileId ?? activeProfileId
        if let items = try? await core.getWatchHistory(profileId: pid, limit: Int32(limit)).map(SwiftWatchHistoryItem.init) {
            watchHistory = items
        }
    }

    public func removeFromContinueWatching(itemKey: String) async {
        try? await core.removeFromContinueWatching(profileId: activeProfileId, itemKey: itemKey)
        await loadContinueWatching()
        await loadHomeFeed()
        noteLocalChange()
    }

    // MARK: - Custom Channel Groups

    public func loadCustomGroups(profileId: Int64? = nil) async {
        let pid = profileId ?? activeProfileId
        if let groups = try? await core.listCustomGroups(profileId: pid).map(SwiftCustomGroup.init) {
            customGroups = groups
        }
    }

    @discardableResult
    public func createCustomGroup(name: String) async -> Int64? {
        guard let id = try? await core.createCustomGroup(profileId: activeProfileId, name: name).int64Value else {
            return nil
        }
        await loadCustomGroups()
        noteLocalChange()
        return id
    }

    public func deleteCustomGroup(groupId: Int64) async {
        try? await core.deleteCustomGroup(groupId: groupId)
        await loadCustomGroups()
        noteLocalChange()
    }

    public func setChannelInGroup(groupId: Int64, channelKey: String, included: Bool) async {
        try? await core.setChannelInGroup(groupId: groupId, channelKey: channelKey, included: included)
        await loadCustomGroups()
        noteLocalChange()
    }

    // MARK: - Downloads DB

    public func refreshDownloads() async {
        if let items = try? await core.listDownloads().map(SwiftDownloadItem.init) {
            downloads = items
        }
    }

    @discardableResult
    public func enqueueDownload(
        itemKey: String,
        title: String,
        mediaType: SlateMediaType,
        streamUrl: String,
        posterUrl: String,
        seasonNum: Int = 0,
        episodeNum: Int = 0,
        playlistId: Int64 = 0
    ) async -> Int64? {
        guard let id = try? await core.enqueueDownload(
            itemKey: itemKey,
            title: title,
            mediaType: mediaType.rawValue,
            streamUrl: streamUrl,
            posterUrl: posterUrl,
            seasonNum: Int32(seasonNum),
            episodeNum: Int32(episodeNum),
            playlistId: playlistId
        ).int64Value else {
            return nil
        }
        await refreshDownloads()
        return id
    }

    public func updateDownloadState(
        id: Int64,
        state: String,
        downloadedBytes: Int64,
        totalBytes: Int64,
        localPath: String = "",
        error: String = ""
    ) async {
        try? await core.updateDownloadState(
            id: id,
            state: state,
            downloadedBytes: downloadedBytes,
            totalBytes: totalBytes,
            localPath: localPath,
            error: error
        )
        await refreshDownloads()
    }

    public func deleteDownload(id: Int64) async {
        try? await core.deleteDownload(id: id)
        await refreshDownloads()
    }

    // MARK: - Cloud Account & Entitlements

    public func fetchCloudConfig(host: String = defaultCloudHost) async {
        if let dto = try? await core.fetchCloudConfig(host: host) {
            cloudConfig = SwiftCloudConfig(dto)
        }
    }

    public func startDeviceLink(
        host: String = defaultCloudHost,
        deviceName: String,
        deviceModel: String,
        appVersion: String = "1.1.0"
    ) async -> SwiftDeviceLinkSession? {
        guard let dto = try? await core.startDeviceLink(
            host: host,
            deviceName: deviceName,
            deviceModel: deviceModel,
            appVersion: appVersion
        ) else {
            return nil
        }
        return SwiftDeviceLinkSession(dto)
    }

    public func pollDeviceLink(
        host: String = defaultCloudHost,
        session: SwiftDeviceLinkSession
    ) async -> SwiftDeviceLinkPollResult {
        guard let dto = try? await core.pollDeviceLink(
            host: host,
            pollToken: session.pollToken,
            pair: session.keyPair,
            code: session.code
        ) else {
            return SwiftDeviceLinkPollResult(
                AppleDeviceLinkPoll(
                    status: "pending",
                    deviceId: "",
                    deviceToken: "",
                    entitlement: "",
                    emailHint: "",
                    householdSecretB64: "",
                    error: ""
                )
            )
        }
        let result = SwiftDeviceLinkPollResult(dto)
        if result.status == "approved" {
            // Clear sync bookkeeping before first link so existing local data merges cleanly
            try? await core.resetAccountSyncState()
            keychain.setString(result.deviceId, forKey: KeychainStore.Key.deviceId)
            keychain.setString(result.deviceToken, forKey: KeychainStore.Key.deviceToken)
            keychain.setString(result.householdSecretB64, forKey: KeychainStore.Key.householdSecret)
            keychain.setString(result.entitlement, forKey: KeychainStore.Key.entitlementJws)
            keychain.setString(result.emailHint, forKey: KeychainStore.Key.emailHint)

            deviceId = result.deviceId
            emailHint = result.emailHint
            isLinked = true
            accountSyncStatus = "idle"
            applyVerifiedEntitlement(jws: result.entitlement, deviceId: result.deviceId)
            await configureAccountSyncFromKeychain(host: host)
            await refreshLinkedDevices(host: host)
            await syncAccountNow(host: host)
        }
        return result
    }

    private func configureAccountSyncFromKeychain(host: String = defaultCloudHost) async {
        let token = keychain.string(forKey: KeychainStore.Key.deviceToken) ?? ""
        let secret = keychain.string(forKey: KeychainStore.Key.householdSecret) ?? ""
        if !token.isEmpty, !secret.isEmpty {
            try? await core.configureAccountSync(host: host, deviceToken: token, householdSecretB64: secret)
            lastAccountSyncMs = (try? await core.getLastAccountSyncMs().int64Value) ?? 0
            if accountSyncStatus == "off" {
                accountSyncStatus = "idle"
            }
        }
    }

    public func noteLocalChange() {
        guard isLinked else { return }
        accountSyncDebounceTask?.cancel()
        accountSyncDebounceTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(15))
            guard !Task.isCancelled, let self, self.isLinked else { return }
            let hasChanges = (try? await self.core.captureLocalChanges().boolValue) ?? false
            if hasChanges {
                await self.syncAccountNow()
            }
        }
    }

    public func syncAccountNow(host: String = defaultCloudHost) async {
        guard isLinked else {
            accountSyncStatus = "off"
            return
        }
        await configureAccountSyncFromKeychain(host: host)
        accountSyncStatus = "syncing"
        guard let outcome = try? await core.syncAccountNow() else {
            accountSyncStatus = "error"
            return
        }
        lastAccountSyncMs = outcome.lastSyncMs
        switch outcome.status {
        case "done":
            accountSyncStatus = "idle"
            drive.refreshConnection()
            await refreshProfiles()
            await refreshPlaylists()
            await refreshActiveProfileContent()
            if outcome.playlistsChanged {
                await syncAllPlaylists()
            }
        case "not_premium":
            accountSyncStatus = "paused"
            await refreshLinkedDevices(host: host)
        case "unlinked":
            await clearLocalAccountState()
            showToast("This device was unlinked from your account", isError: true)
        default:
            accountSyncStatus = "error"
        }
    }

    private func clearLocalAccountState() async {
        accountSyncDebounceTask?.cancel()
        try? await core.clearAccountSync()
        await drive.clearLocal()
        keychain.clearAccountKeys()
        deviceId = ""
        emailHint = ""
        isLinked = false
        linkedDevices = []
        entitlement = nil
        isPremium = false
        accountSyncStatus = "off"
        lastAccountSyncMs = 0
    }

    public func refreshLinkedDevices(host: String = defaultCloudHost) async {
        guard let token = keychain.string(forKey: KeychainStore.Key.deviceToken), !token.isEmpty else {
            return
        }
        guard let me = try? await core.fetchAccountMe(host: host, deviceToken: token) else {
            return
        }
        linkedDevices = me.devices.map(SwiftCloudDevice.init)
        if !me.entitlement.isEmpty {
            keychain.setString(me.entitlement, forKey: KeychainStore.Key.entitlementJws)
            applyVerifiedEntitlement(jws: me.entitlement, deviceId: deviceId)
        }
    }

    @discardableResult
    public func renameDevice(host: String = defaultCloudHost, name: String) async -> Bool {
        guard let token = keychain.string(forKey: KeychainStore.Key.deviceToken), !token.isEmpty else {
            return false
        }
        let ok = (try? await core.renameDevice(host: host, deviceToken: token, name: name).boolValue) ?? false
        if ok {
            await refreshLinkedDevices(host: host)
        }
        return ok
    }

    @discardableResult
    public func unlinkDevice(host: String = defaultCloudHost) async -> Bool {
        if let token = keychain.string(forKey: KeychainStore.Key.deviceToken), !token.isEmpty {
            _ = try? await core.unlinkDevice(host: host, deviceToken: token)
        }
        await clearLocalAccountState()
        showToast("Device unlinked")
        return true
    }

    private func applyVerifiedEntitlement(jws: String, deviceId: String) {
        #if DEBUG
        let allowStaging = true
        #else
        let allowStaging = false
        #endif
        if !jws.isEmpty,
           !deviceId.isEmpty,
           let verified = core.verifyEntitlement(token: jws, deviceId: deviceId, allowStaging: allowStaging) {
            let ent = SwiftEntitlement(verified)
            entitlement = ent
            isPremium = ent.premium
        }
    }

    // MARK: - Subtitles & Skip Times

    public func searchSubtitles(
        host: String = defaultCloudHost,
        imdbId: String,
        title: String,
        season: Int = 0,
        episode: Int = 0,
        lang: String = "en"
    ) async -> [SwiftSubtitleResult] {
        (try? await core.searchSubtitles(
            host: host,
            imdbId: imdbId,
            title: title,
            season: Int32(season),
            episode: Int32(episode),
            lang: lang
        ).map(SwiftSubtitleResult.init)) ?? []
    }

    public func fetchSkipTimes(tmdbId: Int, season: Int, episode: Int) async -> [SwiftSkipSegment] {
        guard tmdbId > 0 else { return [] }
        return (try? await core.fetchSkipTimes(
            tmdbId: Int32(tmdbId),
            season: Int32(season),
            episode: Int32(episode)
        ).map(SwiftSkipSegment.init)) ?? []
    }
}
