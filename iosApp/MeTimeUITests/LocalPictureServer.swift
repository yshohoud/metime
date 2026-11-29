import Foundation
import Network
import UIKit

/// A tiny HTTP server on 127.0.0.1 for the picture tests (feature 002 T021). Serves a small JPEG for
/// `/ok/…`, a 6 MB body for `/big/…`, a JPEG after four seconds for `/slow/…` and 404 otherwise, and
/// records every request's path and header names.
final class LocalPictureServer: @unchecked Sendable {
    struct Request {
        let path: String
        let headers: [String: String]
    }

    private let listener: NWListener
    private let queue = DispatchQueue(label: "LocalPictureServer")
    private let lock = NSLock()
    private var recorded: [Request] = []
    private let jpeg: Data

    var requests: [Request] { lock.withLock { recorded } }
    var base: String { "http://127.0.0.1:\(listener.port?.rawValue ?? 0)" }

    init() throws {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 36))
        jpeg = renderer.jpegData(withCompressionQuality: 0.9) { context in
            UIColor(red: 0.8, green: 0.25, blue: 0.15, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 64, height: 36))
        }
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = NWEndpoint.hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { state in if case .ready = state { ready.signal() } }
        listener.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        listener.start(queue: queue)
        _ = ready.wait(timeout: .now() + 5)
    }

    func stop() { listener.cancel() }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, _, _ in
            guard let self, let data, let text = String(data: data, encoding: .utf8) else {
                connection.cancel()
                return
            }
            let lines = text.components(separatedBy: "\r\n")
            let path = lines.first?.split(separator: " ").dropFirst().first.map(String.init) ?? "/"
            var headers: [String: String] = [:]
            for line in lines.dropFirst() {
                guard let colon = line.firstIndex(of: ":") else { continue }
                headers[String(line[..<colon]).lowercased()] = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
            }
            self.lock.withLock { self.recorded.append(Request(path: path, headers: headers)) }
            self.respond(to: path, on: connection)
        }
    }

    private func respond(to path: String, on connection: NWConnection) {
        let send = { (status: String, body: Data) in
            var head = "HTTP/1.1 \(status)\r\nContent-Length: \(body.count)\r\nConnection: close\r\n"
            if status.hasPrefix("200") { head += "Content-Type: image/jpeg\r\n" }
            connection.send(content: Data((head + "\r\n").utf8) + body, completion: .contentProcessed { _ in connection.cancel() })
        }
        if path.hasPrefix("/ok/") {
            send("200 OK", jpeg)
        } else if path.hasPrefix("/big/") {
            send("200 OK", Data(count: 6 * 1_024 * 1_024))
        } else if path.hasPrefix("/slow/") {
            queue.asyncAfter(deadline: .now() + 4) { send("200 OK", self.jpeg) }
        } else {
            send("404 Not Found", Data())
        }
    }
}
