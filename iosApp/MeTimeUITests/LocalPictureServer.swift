import Foundation
import Network
import UIKit

/// A tiny HTTP server on 127.0.0.1 for the picture tests (feature 002 T021). Serves:
/// - `/ok/…`: a small JPEG, with a cookie (which must never come back);
/// - `/big/…` and `/chunked/…`: a valid JPEG padded past 6 MB, with a length or chunked;
/// - `/large/…`: a 3,000 × 2,000 JPEG (for thumbnail decoding);
/// - `/slow/…`: a JPEG after four seconds;
/// - `/article/…`: an HTML page titled "Why Slow Mornings Matter" whose picture is `/ok/picture.jpg`
///   (feature 003 lookups); `/down/…`: 503; anything else: 404.
/// Records every request's path and headers.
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
    private let largeJpeg: Data
    private var padded: Data { jpeg + Data(count: 6 * 1_024 * 1_024) }

    var requests: [Request] { lock.withLock { recorded } }
    var base: String { "http://127.0.0.1:\(listener.port?.rawValue ?? 0)" }

    init() throws {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 36))
        jpeg = renderer.jpegData(withCompressionQuality: 0.9) { context in
            UIColor(red: 0.8, green: 0.25, blue: 0.15, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 64, height: 36))
        }
        largeJpeg = UIGraphicsImageRenderer(size: CGSize(width: 3_000, height: 2_000), format: {
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            return format
        }()).jpegData(withCompressionQuality: 0.5) { context in
            UIColor(red: 0.1, green: 0.4, blue: 0.7, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 3_000, height: 2_000))
        }
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = NWEndpoint.hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
        let settled = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { state in
            switch state {
            case .ready, .failed, .cancelled: settled.signal()
            default: break
            }
        }
        listener.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        listener.start(queue: queue)
        // A slow CI simulator can take a while. Without a port the base address would be port 0,
        // and every request would fail with "Could not connect to the server", far from the cause.
        _ = settled.wait(timeout: .now() + 30)
        guard case .ready = listener.state, listener.port != nil else {
            listener.cancel()
            throw StartError.notReady("\(listener.state)")
        }
    }

    enum StartError: Error {
        case notReady(String)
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
        let send = { (status: String, body: Data, extra: String) in
            var head = "HTTP/1.1 \(status)\r\nContent-Length: \(body.count)\r\nConnection: close\r\n" + extra
            if status.hasPrefix("200"), !extra.contains("Content-Type") { head += "Content-Type: image/jpeg\r\n" }
            connection.send(content: Data((head + "\r\n").utf8) + body, completion: .contentProcessed { _ in connection.cancel() })
        }
        if path.hasPrefix("/ok/") {
            send("200 OK", jpeg, "Set-Cookie: tracker=1; Path=/\r\n")
        } else if path.hasPrefix("/big/") {
            send("200 OK", padded, "")
        } else if path.hasPrefix("/large/") {
            send("200 OK", largeJpeg, "")
        } else if path.hasPrefix("/chunked/") {
            sendChunked(padded, on: connection)
        } else if path.hasPrefix("/article/") {
            let page = """
            <html><head><title>Why Slow Mornings Matter</title>
            <meta property="og:image" content="\(base)/ok/picture.jpg"></head>
            <body><article><p>Mornings set the tone.</p>
            <p><a href="\(base)/article/a">Share this article</a></p></article></body></html>
            """
            send("200 OK", Data(page.utf8), "Content-Type: text/html; charset=utf-8\r\n")
        } else if path.hasPrefix("/down/") {
            send("503 Service Unavailable", Data(), "")
        } else if path.hasPrefix("/slow/") {
            queue.asyncAfter(deadline: .now() + 4) { send("200 OK", self.jpeg, "") }
        } else {
            send("404 Not Found", Data(), "")
        }
    }

    /// No declared length: the client only finds out the size by counting.
    private func sendChunked(_ body: Data, on connection: NWConnection) {
        var out = Data("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Type: image/jpeg\r\nConnection: close\r\n\r\n".utf8)
        var offset = 0
        while offset < body.count {
            let chunk = body[offset..<min(offset + 65_536, body.count)]
            out += Data(String(chunk.count, radix: 16).utf8) + Data("\r\n".utf8) + chunk + Data("\r\n".utf8)
            offset += chunk.count
        }
        out += Data("0\r\n\r\n".utf8)
        connection.send(content: out, completion: .contentProcessed { _ in connection.cancel() })
    }
}
