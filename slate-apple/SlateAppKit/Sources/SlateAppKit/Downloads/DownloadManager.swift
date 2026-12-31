import Foundation
import Observation

/// Manages offline downloads stored in `Application Support/slate/downloads/`.
/// Mirrors progress, state, local file path, and errors back into `SlateStore` (Room `downloads` table).
@MainActor
@Observable
public final class DownloadManager: NSObject {
    public static let shared = DownloadManager()

    public private(set) var freeBytes: Int64 = 0
    public private(set) var usedBySlateBytes: Int64 = 0
    public private(set) var activeDownloadIds: Set<Int64> = []

    private weak var store: SlateStore?
    private var session: URLSession!
    private var tasksById: [Int64: URLSessionDownloadTask] = [:]
    private var idByTaskIdentifier: [Int: Int64] = [:]
    private var resumeDataById: [Int64: Data] = [:]
    private var lastProgressSyncById: [Int64: Date] = [:]
    private var bytesById: [Int64: (downloaded: Int64, total: Int64)] = [:]

    public override init() {
        super.init()
        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = true
        config.httpMaximumConnectionsPerHost = 2
        self.session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
        ensureDownloadsDirectory()
        refreshStorageStats()
    }

    public func attach(store: SlateStore) {
        self.store = store
        refreshStorageStats()
    }

    // MARK: - Directories & Storage

    public static var downloadsDirectoryURL: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base
            .appendingPathComponent("slate", isDirectory: true)
            .appendingPathComponent("downloads", isDirectory: true)
    }

    private func ensureDownloadsDirectory() {
        try? FileManager.default.createDirectory(
            at: Self.downloadsDirectoryURL,
            withIntermediateDirectories: true
        )
    }

    private func resumeDataURL(for id: Int64) -> URL {
        Self.downloadsDirectoryURL.appendingPathComponent("dl_\(id).resume")
    }

    private func destinationURL(for id: Int64, streamUrl: String) -> URL {
        let cleaned = streamUrl.split(separator: "?", maxSplits: 1).first.map(String.init) ?? streamUrl
        let rawExt = (cleaned as NSString).pathExtension.lowercased()
        let safeExt = rawExt.isEmpty || rawExt.count > 5 ? "mp4" : rawExt
        return Self.downloadsDirectoryURL.appendingPathComponent("slate_\(id).\(safeExt)")
    }

    public func refreshStorageStats() {
        ensureDownloadsDirectory()
        let dir = Self.downloadsDirectoryURL
        let fm = FileManager.default

        // Compute free device space.
        if let values = try? dir.resourceValues(forKeys: [
            .volumeAvailableCapacityForImportantUsageKey,
            .volumeAvailableCapacityKey,
        ]) {
            if let important = values.volumeAvailableCapacityForImportantUsage, important > 0 {
                freeBytes = important
            } else if let standard = values.volumeAvailableCapacity, standard > 0 {
                freeBytes = Int64(standard)
            }
        }

        // Compute disk usage inside `Application Support/slate/downloads/`.
        var used: Int64 = 0
        if let enumerator = fm.enumerator(
            at: dir,
            includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey],
            options: [.skipsHiddenFiles]
        ) {
            for case let fileURL as URL in enumerator {
                if let vals = try? fileURL.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
                   vals.isRegularFile == true,
                   let size = vals.fileSize {
                    used += Int64(size)
                }
            }
        }
        usedBySlateBytes = used
    }

    // MARK: - Actions

    @discardableResult
    public func enqueue(
        itemKey: String,
        title: String,
        mediaType: SlateMediaType,
        streamUrl: String,
        posterUrl: String,
        seasonNum: Int = 0,
        episodeNum: Int = 0,
        playlistId: Int64 = 0,
        store: SlateStore? = nil
    ) async -> Int64? {
        let activeStore = store ?? self.store
        self.store = activeStore
        guard let activeStore, URL(string: streamUrl) != nil else { return nil }

        guard let id = await activeStore.enqueueDownload(
            itemKey: itemKey,
            title: title,
            mediaType: mediaType,
            streamUrl: streamUrl,
            posterUrl: posterUrl,
            seasonNum: seasonNum,
            episodeNum: episodeNum,
            playlistId: playlistId
        ) else {
            return nil
        }

        startTask(id: id, streamUrl: streamUrl, resumeData: nil)
        return id
    }

    public func pause(id: Int64) {
        guard let task = tasksById[id] else {
            Task {
                await store?.updateDownloadState(
                    id: id,
                    state: "paused",
                    downloadedBytes: bytesById[id]?.downloaded ?? 0,
                    totalBytes: bytesById[id]?.total ?? 0
                )
            }
            return
        }
        let downloaded = bytesById[id]?.downloaded ?? task.countOfBytesReceived
        let total = bytesById[id]?.total ?? max(0, task.countOfBytesExpectedToReceive)

        task.cancel(byProducingResumeData: { [weak self] data in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if let data, !data.isEmpty {
                    self.resumeDataById[id] = data
                    try? data.write(to: self.resumeDataURL(for: id), options: .atomic)
                }
                self.tasksById.removeValue(forKey: id)
                self.activeDownloadIds.remove(id)
                await self.store?.updateDownloadState(
                    id: id,
                    state: "paused",
                    downloadedBytes: downloaded,
                    totalBytes: total
                )
                self.refreshStorageStats()
            }
        })
    }

    public func resume(item: SwiftDownloadItem) {
        let resumeData = resumeDataById[item.id] ?? (try? Data(contentsOf: resumeDataURL(for: item.id)))
        startTask(id: item.id, streamUrl: item.streamUrl, resumeData: resumeData)
    }

    public func retry(item: SwiftDownloadItem) {
        clearResumeData(for: item.id)
        startTask(id: item.id, streamUrl: item.streamUrl, resumeData: nil)
    }

    public func cancel(id: Int64) {
        if let task = tasksById.removeValue(forKey: id) {
            idByTaskIdentifier.removeValue(forKey: task.taskIdentifier)
            task.cancel()
        }
        activeDownloadIds.remove(id)
        clearResumeData(for: id)
        bytesById.removeValue(forKey: id)
        lastProgressSyncById.removeValue(forKey: id)
        removeLocalFiles(for: id, explicitPath: nil)

        Task {
            await store?.deleteDownload(id: id)
            refreshStorageStats()
        }
    }

    public func delete(item: SwiftDownloadItem) {
        if let task = tasksById.removeValue(forKey: item.id) {
            idByTaskIdentifier.removeValue(forKey: task.taskIdentifier)
            task.cancel()
        }
        activeDownloadIds.remove(item.id)
        clearResumeData(for: item.id)
        bytesById.removeValue(forKey: item.id)
        lastProgressSyncById.removeValue(forKey: item.id)
        removeLocalFiles(for: item.id, explicitPath: item.localPath)

        Task {
            await store?.deleteDownload(id: item.id)
            refreshStorageStats()
        }
    }

    // MARK: - Task Lifecycle

    private func startTask(id: Int64, streamUrl: String, resumeData: Data?) {
        guard let url = URL(string: streamUrl) else {
            Task {
                await store?.updateDownloadState(
                    id: id,
                    state: "failed",
                    downloadedBytes: 0,
                    totalBytes: 0,
                    error: "Invalid stream URL."
                )
            }
            return
        }

        if let existing = tasksById.removeValue(forKey: id) {
            idByTaskIdentifier.removeValue(forKey: existing.taskIdentifier)
            existing.cancel()
        }

        ensureDownloadsDirectory()
        let task: URLSessionDownloadTask
        if let resumeData, !resumeData.isEmpty {
            task = session.downloadTask(withResumeData: resumeData)
        } else {
            task = session.downloadTask(with: url)
        }

        tasksById[id] = task
        idByTaskIdentifier[task.taskIdentifier] = id
        activeDownloadIds.insert(id)
        lastProgressSyncById[id] = .distantPast
        task.resume()

        Task {
            await store?.updateDownloadState(
                id: id,
                state: "downloading",
                downloadedBytes: bytesById[id]?.downloaded ?? 0,
                totalBytes: bytesById[id]?.total ?? 0
            )
        }
    }

    private func clearResumeData(for id: Int64) {
        resumeDataById.removeValue(forKey: id)
        try? FileManager.default.removeItem(at: resumeDataURL(for: id))
    }

    private func removeLocalFiles(for id: Int64, explicitPath: String?) {
        let fm = FileManager.default
        if let explicitPath, !explicitPath.isEmpty, fm.fileExists(atPath: explicitPath) {
            try? fm.removeItem(atPath: explicitPath)
        }
        if let contents = try? fm.contentsOfDirectory(at: Self.downloadsDirectoryURL, includingPropertiesForKeys: nil) {
            let prefix = "slate_\(id)."
            for url in contents where url.lastPathComponent.hasPrefix(prefix) {
                try? fm.removeItem(at: url)
            }
        }
    }

    fileprivate func handleProgress(taskIdentifier: Int, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        guard let id = idByTaskIdentifier[taskIdentifier] else { return }
        let expected = max(0, totalBytesExpectedToWrite)
        bytesById[id] = (downloaded: totalBytesWritten, total: expected)

        let now = Date()
        let last = lastProgressSyncById[id] ?? .distantPast
        guard now.timeIntervalSince(last) >= 0.75 else { return }
        lastProgressSyncById[id] = now

        Task {
            await store?.updateDownloadState(
                id: id,
                state: "downloading",
                downloadedBytes: totalBytesWritten,
                totalBytes: expected
            )
        }
    }

    fileprivate func handleFinishedDownload(taskIdentifier: Int, tempFileURL: URL) {
        guard let id = idByTaskIdentifier.removeValue(forKey: taskIdentifier) else { return }
        let task = tasksById.removeValue(forKey: id)
        activeDownloadIds.remove(id)
        clearResumeData(for: id)

        let streamUrl = store?.downloads.first(where: { $0.id == id })?.streamUrl
            ?? task?.originalRequest?.url?.absoluteString
            ?? ""
        let dest = destinationURL(for: id, streamUrl: streamUrl)
        let fm = FileManager.default

        do {
            ensureDownloadsDirectory()
            if fm.fileExists(atPath: dest.path) {
                try fm.removeItem(at: dest)
            }
            try fm.moveItem(at: tempFileURL, to: dest)
            let attrs = try? fm.attributesOfItem(atPath: dest.path)
            let size = (attrs?[.size] as? NSNumber)?.int64Value ?? bytesById[id]?.downloaded ?? 0
            bytesById[id] = (downloaded: size, total: size)

            Task {
                await store?.updateDownloadState(
                    id: id,
                    state: "downloaded",
                    downloadedBytes: size,
                    totalBytes: size,
                    localPath: dest.path
                )
                refreshStorageStats()
            }
        } catch {
            Task {
                await store?.updateDownloadState(
                    id: id,
                    state: "failed",
                    downloadedBytes: bytesById[id]?.downloaded ?? 0,
                    totalBytes: bytesById[id]?.total ?? 0,
                    error: "Could not save file: \(error.localizedDescription)"
                )
                refreshStorageStats()
            }
        }
    }

    fileprivate func handleCompletionError(taskIdentifier: Int, error: Error?) {
        guard let id = idByTaskIdentifier.removeValue(forKey: taskIdentifier) else { return }
        tasksById.removeValue(forKey: id)
        activeDownloadIds.remove(id)

        guard let nsError = error as NSError? else { return }
        // Cancelled tasks are already handled by pause() or cancel().
        if nsError.code == NSURLErrorCancelled {
            return
        }

        if let data = nsError.userInfo[NSURLSessionDownloadTaskResumeData] as? Data, !data.isEmpty {
            resumeDataById[id] = data
            try? data.write(to: resumeDataURL(for: id), options: .atomic)
        }

        let downloaded = bytesById[id]?.downloaded ?? 0
        let total = bytesById[id]?.total ?? 0
        let message = nsError.localizedDescription

        Task {
            await store?.updateDownloadState(
                id: id,
                state: "failed",
                downloadedBytes: downloaded,
                totalBytes: total,
                error: message
            )
            refreshStorageStats()
        }
    }
}

// MARK: - URLSessionDownloadDelegate

extension DownloadManager: URLSessionDownloadDelegate {
    public nonisolated func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        let taskId = downloadTask.taskIdentifier
        Task { @MainActor [weak self] in
            self?.handleProgress(
                taskIdentifier: taskId,
                totalBytesWritten: totalBytesWritten,
                totalBytesExpectedToWrite: totalBytesExpectedToWrite
            )
        }
    }

    public nonisolated func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {
        // Move immediately out of the URLSession ephemeral temp directory before returning.
        let safeCopy = FileManager.default.temporaryDirectory
            .appendingPathComponent("slate-dl-\(UUID().uuidString).tmp")
        do {
            try FileManager.default.moveItem(at: location, to: safeCopy)
        } catch {
            return
        }
        let taskId = downloadTask.taskIdentifier
        Task { @MainActor [weak self] in
            self?.handleFinishedDownload(
                taskIdentifier: taskId,
                tempFileURL: safeCopy
            )
        }
    }

    public nonisolated func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didCompleteWithError error: Error?
    ) {
        guard let error else { return }
        let taskId = task.taskIdentifier
        Task { @MainActor [weak self] in
            self?.handleCompletionError(
                taskIdentifier: taskId,
                error: error
            )
        }
    }
}
