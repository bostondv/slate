import Foundation
import Network

/// A loopback HTTP server that lets VLC play a Drive file: it adds the `Authorization` header Drive needs,
/// passes `Range` requests through so seeking works, and refreshes the token once on a 401.
///
/// Only the random path in `url` is served, so other apps on the device can't use it.
final class DriveProxy: @unchecked Sendable {
    typealias TokenProvider = @Sendable (_ forceRefresh: Bool) async -> String?

    private let upstream: URL
    private let token: TokenProvider
    private let path = "/\(UUID().uuidString)/recording.ts"
    private let queue = DispatchQueue(label: "com.slate.tv.drive-proxy")
    private var listener: NWListener?
    private var relays: [ObjectIdentifier: DriveRelay] = [:]

    private(set) var url: URL?

    init?(upstream: URL, token: @escaping TokenProvider) {
        self.upstream = upstream
        self.token = token

        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        guard let listener = try? NWListener(using: parameters) else { return nil }
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { state in
            switch state {
            case .ready, .failed, .cancelled: ready.signal()
            default: break
            }
        }
        listener.newConnectionHandler = { [weak self] connection in
            self?.accept(connection)
        }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 2) == .success,
              let port = listener.port, port.rawValue != 0 else {
            listener.cancel()
            return nil
        }
        self.listener = listener
        self.url = URL(string: "http://127.0.0.1:\(port.rawValue)\(path)")
    }

    func stop() {
        queue.async { [self] in
            listener?.cancel()
            listener = nil
            relays.values.forEach { $0.close() }
            relays = [:]
        }
    }

    private func accept(_ connection: NWConnection) {
        let relay = DriveRelay(connection: connection, upstream: upstream, path: path, token: token, queue: queue)
        let id = ObjectIdentifier(relay)
        relays[id] = relay
        relay.onClose = { [weak self] in
            self?.relays[id] = nil
        }
        relay.start()
    }
}

/// One request from the player. Everything runs on the proxy's queue, the URLSession callbacks included.
private final class DriveRelay: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    /// Bytes handed to the socket and not yet sent. Past the high mark the download pauses.
    private static let highWater = 4 * 1024 * 1024
    private static let lowWater = 1024 * 1024

    var onClose: (() -> Void)?

    private let connection: NWConnection
    private let upstream: URL
    private let path: String
    private let token: DriveProxy.TokenProvider
    private let queue: DispatchQueue
    private var session: URLSession?
    private var task: URLSessionDataTask?
    private var request = Data()
    private var method = "GET"
    private var range: String?
    private var pending = 0
    private var paused = false
    private var retried = false
    private var headersSent = false
    private var closed = false

    init(connection: NWConnection, upstream: URL, path: String, token: @escaping DriveProxy.TokenProvider, queue: DispatchQueue) {
        self.connection = connection
        self.upstream = upstream
        self.path = path
        self.token = token
        self.queue = queue
    }

    func start() {
        connection.stateUpdateHandler = { [weak self] state in
            switch state {
            case .failed, .cancelled: self?.close()
            default: break
            }
        }
        connection.start(queue: queue)
        readRequest()
    }

    func close() {
        guard !closed else { return }
        closed = true
        task?.cancel()
        session?.invalidateAndCancel()
        session = nil
        connection.cancel()
        onClose?()
    }

    private func readRequest() {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) { [weak self] data, _, complete, error in
            guard let self, !self.closed else { return }
            if let data { self.request.append(data) }
            if let end = self.request.range(of: Data("\r\n\r\n".utf8)) {
                self.handle(String(decoding: self.request[..<end.lowerBound], as: UTF8.self))
            } else if complete || error != nil || self.request.count > 32_768 {
                self.close()
            } else {
                self.readRequest()
            }
        }
    }

    private func handle(_ head: String) {
        let lines = head.components(separatedBy: "\r\n")
        let parts = lines.first?.split(separator: " ") ?? []
        guard parts.count >= 2, parts[0] == "GET" || parts[0] == "HEAD", String(parts[1]) == path else {
            respond(status: 404, headers: [:], thenClose: true)
            return
        }
        method = String(parts[0])
        range = lines.dropFirst()
            .first { $0.lowercased().hasPrefix("range:") }
            .map { $0.dropFirst("range:".count).trimmingCharacters(in: .whitespaces) }
        fetch(forceRefresh: false)
    }

    private func fetch(forceRefresh: Bool) {
        Task { [self] in
            let bearer = await token(forceRefresh)
            queue.async { [self] in
                guard !closed else { return }
                guard let bearer else {
                    respond(status: 401, headers: [:], thenClose: true)
                    return
                }
                var upstreamRequest = URLRequest(url: upstream)
                upstreamRequest.httpMethod = method
                upstreamRequest.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization")
                upstreamRequest.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
                if let range { upstreamRequest.setValue(range, forHTTPHeaderField: "Range") }
                session?.invalidateAndCancel()
                let delegateQueue = OperationQueue()
                delegateQueue.maxConcurrentOperationCount = 1
                delegateQueue.underlyingQueue = queue
                let configuration = URLSessionConfiguration.ephemeral
                configuration.urlCache = nil
                let session = URLSession(configuration: configuration, delegate: self, delegateQueue: delegateQueue)
                self.session = session
                task = session.dataTask(with: upstreamRequest)
                task?.resume()
            }
        }
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        guard session === self.session, !closed, let http = response as? HTTPURLResponse else {
            completionHandler(.cancel)
            return
        }
        if http.statusCode == 401 && !retried {
            retried = true
            self.session = nil
            completionHandler(.cancel)
            session.invalidateAndCancel()
            fetch(forceRefresh: true)
            return
        }
        var headers = ["Content-Type": "video/mp2t", "Accept-Ranges": "bytes"]
        for name in ["Content-Length", "Content-Range"] {
            if let value = http.value(forHTTPHeaderField: name) { headers[name] = value }
        }
        respond(status: http.statusCode, headers: headers, thenClose: false)
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard session === self.session, !closed else { return }
        pending += data.count
        if pending > Self.highWater && !paused {
            paused = true
            dataTask.suspend()
        }
        connection.send(content: data, completion: .contentProcessed { [weak self] error in
            guard let self, !self.closed else { return }
            if error != nil {
                // The player hung up, as it does on every seek
                self.close()
                return
            }
            self.pending -= data.count
            if self.paused && self.pending < Self.lowWater {
                self.paused = false
                dataTask.resume()
            }
        })
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard session === self.session, !closed else { return }
        if error != nil && !headersSent {
            respond(status: 502, headers: [:], thenClose: true)
        } else {
            finish()
        }
    }

    private func respond(status: Int, headers: [String: String], thenClose: Bool) {
        headersSent = true
        var head = "HTTP/1.1 \(status) \(HTTPURLResponse.localizedString(forStatusCode: status))\r\n"
        for (name, value) in headers { head += "\(name): \(value)\r\n" }
        head += "Connection: close\r\n\r\n"
        connection.send(content: Data(head.utf8), completion: .contentProcessed { _ in })
        if thenClose { finish() }
    }

    /// Closes once everything queued has gone.
    private func finish() {
        connection.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { [weak self] _ in
            self?.close()
        })
    }
}
