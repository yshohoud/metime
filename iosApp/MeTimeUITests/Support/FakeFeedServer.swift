import Foundation
import Network

/// A feed server on 127.0.0.1 for the shows UI tests (feature 005 T004). Serves:
/// - `/podcast.xml`: "Fake Mornings", three audio episodes (newest first: 3, 2, 1);
/// - `/blog/`: a page announcing `/podcast.xml` once (followed straight away, research R6);
/// - `/plain/`: a page announcing no feed;
/// - `/private.xml`: 401 with a Basic challenge (sign-in, US2);
/// - `/audio/<n>.wav`: one minute of silence, with byte ranges (AVPlayer streams by range);
/// anything else: 404. Records every request's path and headers.
final class FakeFeedServer: @unchecked Sendable {
    struct Request {
        let path: String
        let headers: [String: String]
    }

    private let listener: NWListener
    private let queue = DispatchQueue(label: "FakeFeedServer")
    private let lock = NSLock()
    private var recorded: [Request] = []
    private let wav = FakeFeedServer.silence(seconds: 60)

    var requests: [Request] { lock.withLock { recorded } }
    var base: String { "http://127.0.0.1:\(listener.port?.rawValue ?? 0)" }

    init() throws {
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
            self.respond(to: path, headers: headers, on: connection)
        }
    }

    private func respond(to path: String, headers: [String: String], on connection: NWConnection) {
        let send = { (status: String, body: Data, extra: String) in
            let head = "HTTP/1.1 \(status)\r\nContent-Length: \(body.count)\r\nConnection: close\r\n" + extra + "\r\n"
            connection.send(content: Data(head.utf8) + body, completion: .contentProcessed { _ in connection.cancel() })
        }
        switch path {
        case "/podcast.xml":
            send("200 OK", Data(podcast.utf8), "Content-Type: application/rss+xml; charset=utf-8\r\n")
        case "/blog/":
            let page = "<html><head><link rel=\"alternate\" type=\"application/rss+xml\" href=\"/podcast.xml\"></head></html>"
            send("200 OK", Data(page.utf8), "Content-Type: text/html; charset=utf-8\r\n")
        case "/plain/":
            send("200 OK", Data("<html><body><p>Hello</p></body></html>".utf8), "Content-Type: text/html\r\n")
        case "/private.xml":
            send("401 Unauthorized", Data(), "WWW-Authenticate: Basic realm=\"Members\"\r\n")
        case let audio where audio.hasPrefix("/audio/"):
            sendRange(of: wav, type: "audio/wav", range: headers["range"], send: send)
        default:
            send("404 Not Found", Data(), "")
        }
    }

    /// A `Range: bytes=a-b` request gets 206 with that part; none gets the whole file.
    private func sendRange(of body: Data, type: String, range: String?, send: (String, Data, String) -> Void) {
        let common = "Content-Type: \(type)\r\nAccept-Ranges: bytes\r\n"
        guard let range, range.hasPrefix("bytes=") else {
            send("200 OK", body, common)
            return
        }
        let bounds = range.dropFirst("bytes=".count).split(separator: "-", omittingEmptySubsequences: false)
        let start = Int(bounds.first ?? "") ?? 0
        let end = min(Int(bounds.dropFirst().first ?? "") ?? (body.count - 1), body.count - 1)
        guard start <= end else {
            send("416 Range Not Satisfiable", Data(), "Content-Range: bytes */\(body.count)\r\n")
            return
        }
        send("206 Partial Content", body.subdata(in: start..<(end + 1)), common + "Content-Range: bytes \(start)-\(end)/\(body.count)\r\n")
    }

    private var podcast: String {
        let items = (1...3).reversed().map { number in
            """
            <item><guid>fake-\(number)</guid><title>Episode \(number)</title>
            <pubDate>\(["", "Mon, 01 Dec 2025", "Tue, 02 Dec 2025", "Wed, 03 Dec 2025"][number]) 06:00:00 GMT</pubDate>
            <itunes:duration>60</itunes:duration>
            <description>Notes for episode \(number).</description>
            <enclosure url="\(base)/audio/\(number).wav" type="audio/wav" length="\(wav.count)"/></item>
            """
        }
        return """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
        <title>Fake Mornings</title><link>\(base)/</link><itunes:author>MeTime tests</itunes:author>
        <description>A podcast for the UI tests.</description>
        \(items.joined(separator: "\n"))
        </channel></rss>
        """
    }

    /// 8 kHz, 8-bit mono PCM silence in a WAV file.
    private static func silence(seconds: Int) -> Data {
        let rate = 8_000
        let samples = rate * seconds
        var data = Data("RIFF".utf8)
        func append<T: FixedWidthInteger>(_ value: T) { withUnsafeBytes(of: value.littleEndian) { data.append(contentsOf: $0) } }
        append(UInt32(36 + samples))
        data.append(Data("WAVEfmt ".utf8))
        append(UInt32(16))
        append(UInt16(1))
        append(UInt16(1))
        append(UInt32(rate))
        append(UInt32(rate))
        append(UInt16(1))
        append(UInt16(8))
        data.append(Data("data".utf8))
        append(UInt32(samples))
        data.append(Data(repeating: 128, count: samples))
        return data
    }
}
