import SwiftUI

/// Library screen strictly scoped to iPhone & iPad with EXACTLY TWO TABS: `Saved` and `Offline`.
/// No Scheduled tab and no recording here: these devices only play the TV's Google Drive recordings.
public struct LibraryScreenView: View {
    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var selectedTabIndex: Int = 0
    @State private var downloadManager = DownloadManager.shared
    @State private var expandedSeriesKeys: Set<String> = []
    @State private var selectedDownloadForSheet: SwiftDownloadItem? = nil
    @State private var downloadPendingDeletion: SwiftDownloadItem? = nil

    @State private var recordingPendingDeletion: SwiftDriveRecording? = nil

    private let tabs = ["Saved", "Offline"]
    private let twoPaneBreakpoint: CGFloat = 840

    public init() {}

    public var body: some View {
        VStack(spacing: 0) {
            TouchPageHeader(title: "Library")

            TouchTabStrip(
                tabs: tabs,
                selectedIndex: selectedTabIndex,
                useRgbBar: true
            ) { index in
                selectedTabIndex = index
            }

            Rectangle()
                .fill(SlateColors.hairlineSubtle)
                .frame(height: SlateSize.hairline)

            if selectedTabIndex == 0 {
                savedTabContent
            } else {
                offlineTabContent
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .onAppear {
            downloadManager.attach(store: store)
            downloadManager.refreshStorageStats()
        }
        .task(id: driveRefreshKey) {
            await store.drive.refreshRecordings(profileId: store.activeProfileId)
        }
        .confirmationDialog(
            "Delete \(recordingPendingDeletion?.title ?? "")?",
            isPresented: Binding(
                get: { recordingPendingDeletion != nil },
                set: { if !$0 { recordingPendingDeletion = nil } }
            ),
            titleVisibility: .visible,
            presenting: recordingPendingDeletion
        ) { recording in
            Button("Delete recording", role: .destructive) {
                Task { await store.drive.delete(recording) }
            }
            Button("Keep", role: .cancel) {}
        } message: { recording in
            let size = recording.sizeBytes > 0 ? " (\(SlateTimeFormatter.formatBytes(recording.sizeBytes)))" : ""
            Text("The recording\(size) will be permanently deleted from Google Drive, on every device.")
        }
        .confirmationDialog(
            deleteDialogTitle,
            isPresented: Binding(
                get: { downloadPendingDeletion != nil },
                set: { if !$0 { downloadPendingDeletion = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let item = downloadPendingDeletion {
                Button(isDownloaded(item) ? "Delete download" : "Cancel download", role: .destructive) {
                    if isDownloaded(item) {
                        downloadManager.delete(item: item)
                    } else {
                        downloadManager.cancel(id: item.id)
                    }
                    downloadPendingDeletion = nil
                }
            }
            Button("Keep", role: .cancel) {
                downloadPendingDeletion = nil
            }
        } message: {
            if let item = downloadPendingDeletion {
                Text("The \(SlateTimeFormatter.formatBytes(item.downloadedBytes)) saved on this device will be removed.")
            }
        }
        .sheet(item: $selectedDownloadForSheet) { item in
            downloadDetailSheet(item: item)
                .presentationDetents([.medium])
                .presentationBackground(SlateColors.rail)
        }
    }

    // MARK: - Saved Tab

    private var favoriteChannels: [SwiftLiveChannel] {
        store.liveChannels.filter(\.isFavorite)
    }

    private var savedTabContent: some View {
        let hasAnything = !store.continueWatching.isEmpty ||
            !store.savedItems.isEmpty ||
            !favoriteChannels.isEmpty ||
            !store.watchHistory.isEmpty

        return Group {
            if !hasAnything {
                TouchEmptyState(
                    title: "Nothing saved yet",
                    message: "What you start, save, or mark as a favorite channel shows up here."
                )
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(alignment: .leading, spacing: SlateSpace.s18) {
                        if !store.continueWatching.isEmpty {
                            continueWatchingShelf
                        }

                        if !store.savedItems.isEmpty {
                            savedItemsShelf
                        }

                        if !favoriteChannels.isEmpty {
                            favoriteChannelsSection
                        }

                        if !store.watchHistory.isEmpty {
                            watchHistoryShelf
                        }
                    }
                    .padding(.top, SlateSpace.s10)
                    .padding(.bottom, SlateSpace.s32)
                }
            }
        }
    }

    private var continueWatchingShelf: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            TouchSectionHeader(
                title: "Continue watching",
                accent: SlateColors.accentMovie,
                trailing: "\(store.continueWatching.count)"
            )

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: SlateSpace.s12) {
                    ForEach(store.continueWatching) { item in
                        let sub: String? = {
                            if item.mediaType == .series && (item.seasonNumber > 0 || item.episodeNumber > 0) {
                                return "S\(item.seasonNumber) E\(item.episodeNumber)"
                            }
                            if item.durationMs > 0 && item.positionMs < item.durationMs {
                                let leftMins = max(1, Int((item.durationMs - item.positionMs) / 60_000))
                                return "\(leftMins) min left"
                            }
                            return nil
                        }()

                        TouchPosterCard(
                            title: item.title,
                            posterURL: item.posterURL,
                            width: touchPosterWidth(for: formFactor),
                            progress: item.progressFraction,
                            caption: item.title,
                            subcaption: sub,
                            onTap: {
                                resumeWatchItem(item)
                            }
                        ) {
                            Button {
                                resumeWatchItem(item)
                            } label: {
                                Label("Resume", systemImage: "play.fill")
                            }
                            Button {
                                store.pushDetail(.item(itemKey: item.itemKey))
                            } label: {
                                Label("View details", systemImage: "info.circle")
                            }
                            Button(role: .destructive) {
                                Task {
                                    await store.removeFromContinueWatching(itemKey: item.itemKey)
                                }
                            } label: {
                                Label("Remove", systemImage: "trash")
                            }
                        }
                    }
                }
                .padding(.horizontal, touchEdge(for: formFactor))
            }
        }
    }

    private var savedItemsShelf: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            TouchSectionHeader(
                title: "Saved titles",
                accent: SlateColors.accentSeries,
                trailing: "\(store.savedItems.count)"
            )

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: SlateSpace.s12) {
                    ForEach(store.savedItems) { item in
                        TouchPosterCard(
                            title: item.title,
                            posterURL: item.posterURL,
                            width: touchPosterWidth(for: formFactor),
                            progress: item.progressFraction > 0 ? item.progressFraction : nil,
                            caption: item.title,
                            subcaption: item.year > 0 ? "\(item.year)" : item.mediaType.displayLabel,
                            onTap: {
                                store.pushDetail(.item(itemKey: item.itemKey))
                            }
                        )
                    }
                }
                .padding(.horizontal, touchEdge(for: formFactor))
            }
        }
    }

    private var favoriteChannelsSection: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            TouchSectionHeader(
                title: "Favorite channels",
                accent: SlateColors.stateLive,
                trailing: "\(favoriteChannels.count)"
            )

            VStack(spacing: 0) {
                ForEach(favoriteChannels) { channel in
                    Button {
                        playLiveChannel(channel)
                    } label: {
                        HStack(spacing: SlateSpace.s12) {
                            TouchChannelLogo(url: channel.logoURL, name: channel.name, size: 46)

                            VStack(alignment: .leading, spacing: SlateSpace.s2) {
                                HStack(spacing: SlateSpace.s6) {
                                    if channel.channelNum > 0 {
                                        Text("\(channel.channelNum)")
                                            .font(SlateFont.caption)
                                            .foregroundStyle(SlateColors.inkMuted)
                                    }
                                    Text(channel.name)
                                        .font(SlateFont.rowTitle)
                                        .foregroundStyle(SlateColors.inkPrimary)
                                        .lineLimit(1)
                                }

                                if !channel.nowTitle.isEmpty {
                                    Text(channel.nowTitle)
                                        .font(SlateFont.meta)
                                        .foregroundStyle(SlateColors.inkSecondary)
                                        .lineLimit(1)
                                }
                            }

                            Spacer(minLength: SlateSpace.s8)

                            HStack(spacing: SlateSpace.s4) {
                                Circle()
                                    .fill(SlateColors.stateLive)
                                    .frame(width: 6, height: 6)
                                Text("LIVE")
                                    .font(SlateFont.caption.weight(.semibold))
                                    .foregroundStyle(SlateColors.stateLive)
                            }
                        }
                        .padding(.horizontal, touchEdge(for: formFactor))
                        .padding(.vertical, SlateSpace.s10)
                        .frame(minHeight: 60)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private var watchHistoryShelf: some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            TouchSectionHeader(
                title: "Watch history",
                accent: SlateColors.inkSecondary,
                trailing: "\(store.watchHistory.count)"
            )

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: SlateSpace.s12) {
                    ForEach(store.watchHistory) { item in
                        let sub: String? = {
                            if item.mediaType == .series && (item.seasonNumber > 0 || item.episodeNumber > 0) {
                                return "S\(item.seasonNumber) E\(item.episodeNumber)"
                            }
                            if item.completed { return "Watched" }
                            return nil
                        }()

                        TouchPosterCard(
                            title: item.title,
                            posterURL: item.posterURL,
                            width: touchPosterWidth(for: formFactor),
                            progress: item.progressFraction > 0 ? item.progressFraction : nil,
                            caption: item.title,
                            subcaption: sub,
                            onTap: {
                                store.pushDetail(.item(itemKey: item.itemKey))
                            }
                        )
                    }
                }
                .padding(.horizontal, touchEdge(for: formFactor))
            }
        }
    }

    // MARK: - Offline Tab (Downloads and Google Drive recordings)

    private var queuedDownloads: [SwiftDownloadItem] {
        store.downloads
            .filter { !isDownloaded($0) }
            .sorted { lhs, rhs in
                queueOrder(lhs.state) < queueOrder(rhs.state)
            }
    }

    private var readyGroups: [OfflineReadyGroup] {
        let finished = store.downloads.filter { isDownloaded($0) }
        var grouped: [String: [SwiftDownloadItem]] = [:]
        var order: [String] = []
        for row in finished {
            let key = row.mediaType == .series && !row.itemKey.isEmpty ? "series:\(row.itemKey)" : "item:\(row.id)"
            if grouped[key] == nil {
                order.append(key)
            }
            grouped[key, default: []].append(row)
        }
        return order.compactMap { key in
            guard let rows = grouped[key], !rows.isEmpty else { return nil }
            let sortedRows = rows.sorted {
                if $0.seasonNumber != $1.seasonNumber { return $0.seasonNumber < $1.seasonNumber }
                return $0.episodeNumber < $1.episodeNumber
            }
            return OfflineReadyGroup(
                id: key,
                isSeries: key.hasPrefix("series:") && sortedRows.count > 1,
                rows: sortedRows
            )
        }
    }

    private var offlineTabContent: some View {
        let queue = queuedDownloads
        let groups = readyGroups

        return Group {
            if queue.isEmpty && groups.isEmpty && store.drive.recordings.isEmpty {
                driveEmptyState
            } else {
                GeometryReader { geo in
                    if geo.size.width >= twoPaneBreakpoint {
                        HStack(alignment: .top, spacing: SlateSpace.s12) {
                            ScrollView(.vertical, showsIndicators: false) {
                                offlineQueueColumn(queue: queue)
                                    .padding(.bottom, SlateSpace.s24)
                            }
                            .frame(width: (geo.size.width - SlateSpace.s12) * 0.4)

                            Rectangle()
                                .fill(SlateColors.hairlineSubtle)
                                .frame(width: SlateSize.hairline)

                            ScrollView(.vertical, showsIndicators: false) {
                                VStack(alignment: .leading, spacing: SlateSpace.s8) {
                                    offlineReadyColumn(groups: groups)
                                    driveRecordingsColumn
                                }
                                .padding(.bottom, SlateSpace.s24)
                            }
                            .frame(maxWidth: .infinity)
                        }
                    } else {
                        ScrollView(.vertical, showsIndicators: false) {
                            VStack(alignment: .leading, spacing: SlateSpace.s8) {
                                offlineQueueColumn(queue: queue)
                                offlineReadyColumn(groups: groups)
                                driveRecordingsColumn
                            }
                            .padding(.bottom, SlateSpace.s28)
                        }
                    }
                }
            }
        }
    }

    private func offlineQueueColumn(queue: [SwiftDownloadItem]) -> some View {
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            storageSummaryBar

            if !queue.isEmpty {
                TouchSectionHeader(
                    title: "Downloading",
                    accent: SlateColors.inkPrimary,
                    trailing: "\(queue.count)"
                )

                ForEach(queue) { row in
                    queueRowView(row: row)
                }
            }
        }
        .padding(.top, SlateSpace.s8)
    }

    private func offlineReadyColumn(groups: [OfflineReadyGroup]) -> some View {
        let totalReadyCount = groups.reduce(0) { $0 + $1.rows.count }
        let totalReadyBytes = groups.flatMap(\.rows).reduce(Int64(0)) { $0 + $1.downloadedBytes }

        return VStack(alignment: .leading, spacing: SlateSpace.s4) {
            if totalReadyCount > 0 {
                TouchSectionHeader(
                    title: "Ready to watch",
                    accent: SlateColors.accentMovie,
                    trailing: totalReadyBytes > 0 ? SlateTimeFormatter.formatBytes(totalReadyBytes) : "\(totalReadyCount)"
                )

                ForEach(groups) { group in
                    if group.isSeries {
                        seriesReadyGroupView(group: group)
                    } else if let row = group.rows.first {
                        readyRowView(row: row, indented: false)
                    }
                }
            }
        }
        .padding(.top, SlateSpace.s8)
    }

    // MARK: - Google Drive Recordings

    private var driveRefreshKey: String {
        "\(store.activeProfileId)|\(store.drive.connection)"
    }

    /// What is wrong with Drive, and the one thing to do about it.
    private var driveProblem: (message: String, action: String?, run: () -> Void)? {
        let reconnect = { store.connectDrive() }
        let retry: () -> Void = {
            Task { await store.drive.refreshRecordings(profileId: store.activeProfileId) }
        }
        if case .needsReconnect = store.drive.connection {
            return ("Reconnect Google Drive to see and play your Drive recordings.", "Reconnect Google Drive", reconnect)
        }
        if let error = store.drive.deleteError {
            return (error, nil, {})
        }
        switch store.drive.listState {
        case .offline: return ("Offline — can't refresh Google Drive recordings right now.", "Retry Google Drive", retry)
        case .error: return ("Couldn't load Google Drive recordings.", "Retry Google Drive", retry)
        default: return nil
        }
    }

    private var driveEmptyState: some View {
        let problem = driveProblem
        let connect = store.drive.connection == .disconnected
        let message = problem?.message ?? "Download a movie or episode from its page to watch it offline."
        return TouchEmptyState(
            title: "Nothing offline yet",
            message: message,
            actionTitle: "Browse Movies",
            onAction: { store.selectTab(.movies) },
            secondaryTitle: problem?.action ?? (connect ? "Connect Google Drive" : "Browse Series"),
            onSecondary: {
                if let problem, problem.action != nil {
                    problem.run()
                } else if connect {
                    store.connectDrive()
                } else {
                    store.selectTab(.series)
                }
            }
        )
    }

    @ViewBuilder
    private var driveRecordingsColumn: some View {
        let recordings = store.drive.recordings
        let edge = touchEdge(for: formFactor)
        VStack(alignment: .leading, spacing: SlateSpace.s4) {
            if let problem = driveProblem {
                VStack(alignment: .leading, spacing: SlateSpace.s8) {
                    Text(problem.message)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkPrimary)
                    if let action = problem.action {
                        TouchSecondaryButton(action, action: problem.run)
                    }
                }
                .padding(.horizontal, edge)
                .padding(.vertical, SlateSpace.s8)
            } else if store.drive.connection == .disconnected {
                TouchSecondaryButton("Connect Google Drive", action: { store.connectDrive() })
                    .padding(.horizontal, edge)
                    .padding(.vertical, SlateSpace.s8)
            }

            if !recordings.isEmpty {
                TouchSectionHeader(
                    title: "Recordings",
                    accent: SlateColors.accentMovie,
                    trailing: "\(recordings.count)"
                )
                ForEach(recordings) { recordingRow($0) }
            }
        }
        .padding(.top, SlateSpace.s8)
    }

    private func recordingRow(_ recording: SwiftDriveRecording) -> some View {
        HStack(spacing: SlateSpace.s12) {
            Button {
                store.startPlayback(recording.playbackRequest)
            } label: {
                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text(recording.title)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)
                    Text(recording.caption)
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(2)
                    Text("DRIVE")
                        .font(SlateFont.caption)
                        .foregroundStyle(SlateColors.inkSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            TouchIconButton(systemImage: "play.fill", accessibilityLabel: "Play \(recording.title)") {
                store.startPlayback(recording.playbackRequest)
            }
            TouchIconButton(
                systemImage: "trash",
                accessibilityLabel: "Delete \(recording.title)",
                tint: SlateColors.inkSecondary
            ) {
                recordingPendingDeletion = recording
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s10)
    }

    private var storageSummaryBar: some View {
        let free = max(0, downloadManager.freeBytes)
        let used = max(0, max(downloadManager.usedBySlateBytes, store.downloads.reduce(Int64(0)) { $0 + $1.downloadedBytes }))
        let total = max(1, free + used)
        let usedFraction = min(max(Double(used) / Double(total), used > 0 ? 0.015 : 0), 1.0)

        return VStack(alignment: .leading, spacing: SlateSpace.s10) {
            HStack(alignment: .firstTextBaseline) {
                Text("\(SlateTimeFormatter.formatBytes(free)) free")
                    .font(SlateFont.rowTitle)
                    .foregroundStyle(SlateColors.inkPrimary)

                Spacer(minLength: SlateSpace.s8)

                Text("\(SlateTimeFormatter.formatBytes(used)) used by Slate")
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.inkSecondary)
            }

            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Rectangle()
                        .fill(SlateColors.hairlineRail)
                    if used > 0 {
                        Rectangle()
                            .fill(SlateColors.inkPrimary)
                            .frame(width: geo.size.width * usedFraction)
                    }
                }
            }
            .frame(height: 6)

            HStack(spacing: SlateSpace.s6) {
                Rectangle()
                    .fill(SlateColors.inkPrimary)
                    .frame(width: 8, height: 8)
                Text("Downloads \(SlateTimeFormatter.formatBytes(used))")
                    .font(SlateFont.caption)
                    .foregroundStyle(SlateColors.inkSecondary)
            }
        }
        .padding(.horizontal, touchEdge(for: formFactor))
        .padding(.vertical, SlateSpace.s10)
    }

    private func queueRowView(row: SwiftDownloadItem) -> some View {
        let state = row.state.lowercased()
        let showProgress = (state == "downloading" || state == "paused") && row.progress > 0

        return Button {
            selectedDownloadForSheet = row
        } label: {
            VStack(spacing: 0) {
                HStack(spacing: SlateSpace.s12) {
                    downloadPoster(url: row.posterURL, title: row.title)

                    VStack(alignment: .leading, spacing: SlateSpace.s4) {
                        Text(row.title)
                            .font(SlateFont.rowTitle)
                            .foregroundStyle(SlateColors.inkPrimary)
                            .lineLimit(1)

                        Text(queueSubtitle(for: row))
                            .font(SlateFont.meta)
                            .foregroundStyle(state == "failed" ? SlateColors.stateLive : SlateColors.inkSecondary)
                            .lineLimit(1)

                        if showProgress {
                            TouchProgressStrip(progress: row.progress, isLive: false, height: 3)
                        }
                    }

                    Spacer(minLength: SlateSpace.s4)

                    if state == "downloading" || state == "queued" {
                        TouchIconButton(
                            systemImage: "pause.fill",
                            accessibilityLabel: "Pause \(row.title)"
                        ) {
                            downloadManager.pause(id: row.id)
                        }
                    } else if state == "paused" {
                        TouchIconButton(
                            systemImage: "play.fill",
                            accessibilityLabel: "Resume \(row.title)"
                        ) {
                            downloadManager.resume(item: row)
                        }
                    } else if state == "failed" {
                        TouchIconButton(
                            systemImage: "arrow.clockwise",
                            accessibilityLabel: "Retry \(row.title)"
                        ) {
                            downloadManager.retry(item: row)
                        }
                    }

                    TouchIconButton(
                        systemImage: "xmark",
                        accessibilityLabel: "Cancel \(row.title)",
                        tint: SlateColors.inkSecondary
                    ) {
                        if row.downloadedBytes > 0 {
                            downloadPendingDeletion = row
                        } else {
                            downloadManager.cancel(id: row.id)
                        }
                    }
                }
                .padding(.horizontal, touchEdge(for: formFactor))
                .padding(.vertical, SlateSpace.s10)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func seriesReadyGroupView(group: OfflineReadyGroup) -> some View {
        let isOpen = expandedSeriesKeys.contains(group.id)
        let first = group.rows[0]
        let totalBytes = group.rows.reduce(Int64(0)) { $0 + $1.downloadedBytes }

        return VStack(spacing: 0) {
            Button {
                if isOpen {
                    expandedSeriesKeys.remove(group.id)
                } else {
                    expandedSeriesKeys.insert(group.id)
                }
            } label: {
                HStack(spacing: SlateSpace.s12) {
                    downloadPoster(url: first.posterURL, title: first.title)

                    VStack(alignment: .leading, spacing: SlateSpace.s2) {
                        Text(first.title)
                            .font(SlateFont.rowTitle)
                            .foregroundStyle(SlateColors.inkPrimary)
                            .lineLimit(1)

                        Text("\(group.rows.count) episodes · \(SlateTimeFormatter.formatBytes(totalBytes))")
                            .font(SlateFont.meta)
                            .foregroundStyle(SlateColors.inkSecondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: SlateSpace.s8)

                    Image(systemName: isOpen ? "chevron.up" : "chevron.down")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(SlateColors.inkMuted)

                    TouchIconButton(
                        systemImage: "play.fill",
                        accessibilityLabel: "Play \(first.title)"
                    ) {
                        playOfflineDownload(first)
                    }
                }
                .padding(.horizontal, touchEdge(for: formFactor))
                .padding(.vertical, SlateSpace.s10)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isOpen {
                ForEach(group.rows) { row in
                    readyRowView(row: row, indented: true)
                }
            }
        }
    }

    private func readyRowView(row: SwiftDownloadItem, indented: Bool) -> some View {
        Button {
            selectedDownloadForSheet = row
        } label: {
            HStack(spacing: SlateSpace.s12) {
                downloadPoster(url: row.posterURL, title: row.title)

                VStack(alignment: .leading, spacing: SlateSpace.s2) {
                    Text(row.title)
                        .font(SlateFont.rowTitle)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(1)

                    Text(readySubtitle(for: row))
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                        .lineLimit(1)
                }

                Spacer(minLength: SlateSpace.s8)

                TouchIconButton(
                    systemImage: "play.fill",
                    accessibilityLabel: "Play \(row.title)"
                ) {
                    playOfflineDownload(row)
                }
            }
            .padding(.leading, touchEdge(for: formFactor) + (indented ? SlateSpace.s20 : 0))
            .padding(.trailing, touchEdge(for: formFactor))
            .padding(.vertical, SlateSpace.s10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func downloadDetailSheet(item: SwiftDownloadItem) -> some View {
        let done = isDownloaded(item)
        let state = item.state.lowercased()

        return VStack(alignment: .leading, spacing: SlateSpace.s14) {
            HStack {
                VStack(alignment: .leading, spacing: SlateSpace.s4) {
                    Text(item.title)
                        .font(SlateFont.section)
                        .foregroundStyle(SlateColors.inkPrimary)
                        .lineLimit(2)

                    Text([
                        episodeTag(for: item),
                        state.capitalized,
                        item.downloadedBytes > 0 ? SlateTimeFormatter.formatBytes(item.downloadedBytes) : nil,
                    ].compactMap { $0 }.joined(separator: " · "))
                        .font(SlateFont.meta)
                        .foregroundStyle(SlateColors.inkSecondary)
                }

                Spacer()

                TouchIconButton(systemImage: "xmark", accessibilityLabel: "Close") {
                    selectedDownloadForSheet = nil
                }
            }

            if !item.error.isEmpty {
                Text(item.error)
                    .font(SlateFont.meta)
                    .foregroundStyle(SlateColors.stateLive)
            }

            VStack(spacing: SlateSpace.s8) {
                if done {
                    TouchPrimaryButton("Play offline", systemImage: "play.fill", fullWidth: true) {
                        selectedDownloadForSheet = nil
                        playOfflineDownload(item)
                    }
                } else if state == "downloading" || state == "queued" {
                    TouchPrimaryButton("Pause download", systemImage: "pause.fill", fullWidth: true) {
                        downloadManager.pause(id: item.id)
                        selectedDownloadForSheet = nil
                    }
                } else if state == "paused" {
                    TouchPrimaryButton("Resume download", systemImage: "play.fill", fullWidth: true) {
                        downloadManager.resume(item: item)
                        selectedDownloadForSheet = nil
                    }
                } else if state == "failed" {
                    TouchPrimaryButton("Retry download", systemImage: "arrow.clockwise", fullWidth: true) {
                        downloadManager.retry(item: item)
                        selectedDownloadForSheet = nil
                    }
                }

                if !item.itemKey.isEmpty {
                    TouchSecondaryButton("View details", systemImage: "info.circle", fullWidth: true) {
                        selectedDownloadForSheet = nil
                        store.pushDetail(.item(itemKey: item.itemKey))
                    }
                }

                TouchSecondaryButton(
                    done ? "Delete download" : "Cancel download",
                    systemImage: "trash",
                    fullWidth: true
                ) {
                    selectedDownloadForSheet = nil
                    downloadPendingDeletion = item
                }
            }

            Spacer()
        }
        .padding(SlateSpace.s20)
    }

    private func downloadPoster(url: URL?, title: String) -> some View {
        ZStack {
            SlateColors.cardElevated
            Text(String(title.prefix(2)).uppercased())
                .font(SlateFont.caption)
                .foregroundStyle(SlateColors.inkMuted)
            if let url {
                AsyncImage(url: url) { phase in
                    if case .success(let image) = phase {
                        image.resizable().scaledToFill()
                    }
                }
            }
        }
        .frame(width: 52, height: 78)
        .clipShape(RoundedRectangle(cornerRadius: SlateRadius.md))
    }

    // MARK: - Actions

    private func playOfflineDownload(_ item: SwiftDownloadItem) {
        let localPath = item.localPath.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !localPath.isEmpty else {
            store.showToast("Offline file path is missing", isError: true)
            return
        }
        let req = SwiftPlaybackRequest(
            itemKey: item.itemKey,
            title: item.title,
            subtitle: episodeTag(for: item) ?? "",
            mediaType: item.mediaType,
            streamUrl: "file://\(localPath)",
            posterUrl: item.posterUrl,
            seasonNum: item.seasonNumber,
            episodeNum: item.episodeNumber,
            isOffline: true,
            localFilePath: localPath
        )
        store.startPlayback(req)
    }

    private func playLiveChannel(_ channel: SwiftLiveChannel) {
        let req = SwiftPlaybackRequest(
            itemKey: channel.channelKey,
            title: channel.name,
            subtitle: channel.nowTitle,
            mediaType: .liveTv,
            streamUrl: channel.streamUrl,
            posterUrl: channel.logoUrl,
            channelKey: channel.channelKey,
            playlistId: channel.playlistId
        )
        store.startPlayback(req)
    }

    private func resumeWatchItem(_ item: SwiftWatchHistoryItem) {
        Task {
            guard let detail = await store.getItemDetail(itemKey: item.itemKey) else {
                store.pushDetail(.item(itemKey: item.itemKey))
                return
            }
            if item.mediaType == .series {
                let seasons = await store.getEpisodesForSeries(itemKey: item.itemKey)
                let match = seasons
                    .flatMap(\.episodes)
                    .first { $0.seasonNumber == item.seasonNumber && $0.episodeNumber == item.episodeNumber }
                if let ep = match {
                    let req = SwiftPlaybackRequest(
                        itemKey: item.itemKey,
                        title: item.title,
                        subtitle: "S\(ep.seasonNumber) E\(ep.episodeNumber) · \(ep.title)",
                        mediaType: .series,
                        streamUrl: ep.streamUrl,
                        posterUrl: item.posterUrl,
                        backdropUrl: item.backdropUrl,
                        startPositionMs: item.positionMs,
                        durationMs: item.durationMs,
                        seasonNum: ep.seasonNumber,
                        episodeNum: ep.episodeNumber,
                        episodeTitle: ep.title,
                        tmdbId: detail.item.tmdbId
                    )
                    store.startPlayback(req)
                    return
                }
            } else if let primary = detail.sources.first(where: \.isPrimary) ?? detail.sources.first {
                let req = SwiftPlaybackRequest(
                    itemKey: item.itemKey,
                    title: item.title,
                    subtitle: primary.qualityLabel,
                    mediaType: item.mediaType,
                    streamUrl: primary.streamUrl,
                    posterUrl: item.posterUrl,
                    backdropUrl: item.backdropUrl,
                    startPositionMs: item.positionMs,
                    durationMs: item.durationMs,
                    playlistId: primary.playlistId,
                    tmdbId: detail.item.tmdbId
                )
                store.startPlayback(req)
                return
            }
            store.pushDetail(.item(itemKey: item.itemKey))
        }
    }

    // MARK: - Formatting Helpers

    private var deleteDialogTitle: String {
        guard let item = downloadPendingDeletion else { return "" }
        return isDownloaded(item) ? "Delete \(item.title)?" : "Cancel \(item.title)?"
    }

    private func isDownloaded(_ item: SwiftDownloadItem) -> Bool {
        item.state.lowercased() == "downloaded"
    }

    private func queueOrder(_ state: String) -> Int {
        switch state.lowercased() {
        case "downloading": return 0
        case "queued": return 1
        case "paused": return 2
        case "failed": return 3
        default: return 4
        }
    }

    private func episodeTag(for item: SwiftDownloadItem) -> String? {
        guard item.mediaType == .series && (item.seasonNumber > 0 || item.episodeNumber > 0) else {
            return nil
        }
        return "S\(item.seasonNumber) E\(item.episodeNumber)"
    }

    private func queueSubtitle(for item: SwiftDownloadItem) -> String {
        let status: String
        switch item.state.lowercased() {
        case "downloading":
            if item.totalBytes > 0 {
                status = "\(Int((item.progress * 100).rounded()))% · \(SlateTimeFormatter.formatBytes(item.downloadedBytes)) of \(SlateTimeFormatter.formatBytes(item.totalBytes))"
            } else {
                status = "Downloading…"
            }
        case "queued":
            status = "Queued"
        case "paused":
            status = item.totalBytes > 0
                ? "Paused · \(Int((item.progress * 100).rounded()))%"
                : "Paused"
        case "failed":
            status = item.error.isEmpty ? "Failed" : item.error
        default:
            status = item.state.capitalized
        }
        return [episodeTag(for: item), status].compactMap { $0 }.joined(separator: " · ")
    }

    private func readySubtitle(for item: SwiftDownloadItem) -> String {
        let size = item.downloadedBytes > 0 ? SlateTimeFormatter.formatBytes(item.downloadedBytes) : nil
        return [episodeTag(for: item), "Ready offline", size].compactMap { $0 }.joined(separator: " · ")
    }
}

private struct OfflineReadyGroup: Identifiable {
    let id: String
    let isSeries: Bool
    let rows: [SwiftDownloadItem]
}
