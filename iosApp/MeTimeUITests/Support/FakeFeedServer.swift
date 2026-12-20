import CryptoKit
import Foundation
import Network

/// A feed server on 127.0.0.1 for the shows UI tests (feature 005 T004). Serves:
/// - `/podcast.xml`: "Fake Mornings", audio episodes [episodes] (newest first; 1, 2, 3 at first),
///   with an ETag: 304 while they don't change;
/// - `/two/`: a page announcing `/podcast.xml` and `/atom.xml`;
/// - `/blog/`: a page announcing `/podcast.xml` once (followed straight away, research R6);
/// - `/plain/`: a page announcing no feed;
/// - `/private.xml` and `/private-audio/<n>.wav`: Basic sign-in (US2), user "ana", password [password];
/// - `/digest.xml` and `/digest-audio/<n>.wav`: the same with Digest (MD5, qop=auth);
/// - `/atom.xml`: "Fake Notes", an Atom blog: a full post with a script canary and a link to
///   `/plain/`, and a summary-only post (US3);
/// - `/rss-blog.xml`: "Fake Letters", an RSS blog with `content:encoded` (US3);
/// - `/feed.xml`: the same podcast at an address shared as a feed (US5);
/// - `/lookup?id=<n>&…`: a stand-in for Apple's podcast lookup naming `/feed.xml` (US5);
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
    private var currentPassword = "right"
    private var currentEpisodes = [1, 2, 3]
    private var currentMove: String?
    private var currentDelay: TimeInterval = 0
    private var currentUnavailable = false
    static let username = "ana"
    static let nonce = "dcd98b7102dd2f0e8b11d0f600bfb0c093"

    /// The episode numbers the podcasts list (US4: a test adds and removes some).
    var episodes: [Int] {
        get { lock.withLock { currentEpisodes } }
        set { lock.withLock { currentEpisodes = newValue } }
    }

    /// Set: a signed-in `/private.xml` answers 301 to this address (US4).
    var privateMovedTo: String? {
        get { lock.withLock { currentMove } }
        set { lock.withLock { currentMove = newValue } }
    }

    /// Seconds every answer waits before it's sent (T004's slow switch: a check a test can watch).
    var delay: TimeInterval {
        get { lock.withLock { currentDelay } }
        set { lock.withLock { currentDelay = newValue } }
    }

    /// Set: every connection is closed unanswered, as when the site can't be reached (US5).
    var unavailable: Bool {
        get { lock.withLock { currentUnavailable } }
        set { lock.withLock { currentUnavailable = newValue } }
    }

    /// The same server under another host name: credentials must never reach it.
    var otherHostBase: String { "http://localhost:\(listener.port?.rawValue ?? 0)" }

    /// The password the private paths accept; a test changes it to make a sign-in fail.
    var password: String {
        get { lock.withLock { currentPassword } }
        set { lock.withLock { currentPassword = newValue } }
    }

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
            if self.unavailable { return connection.cancel() }
            let wait = self.delay
            guard wait > 0 else { return self.respond(to: path, headers: headers, on: connection) }
            self.queue.asyncAfter(deadline: .now() + wait) { self.respond(to: path, headers: headers, on: connection) }
        }
    }

    private func respond(to path: String, headers: [String: String], on connection: NWConnection) {
        let send = { (status: String, body: Data, extra: String) in
            let head = "HTTP/1.1 \(status)\r\nContent-Length: \(body.count)\r\nConnection: close\r\n" + extra + "\r\n"
            connection.send(content: Data(head.utf8) + body, completion: .contentProcessed { _ in connection.cancel() })
        }
        if let refusal = refusal(of: path, headers: headers) {
            send(refusal.status, Data(), refusal.header)
            return
        }
        if let document = document(at: path) {
            return send("200 OK", Data(document.body.utf8), "Content-Type: \(document.type)\r\n")
        }
        switch path {
        case "/podcast.xml", "/feed.xml":
            let answer = podcastAnswer(ifNoneMatch: headers["if-none-match"])
            send(answer.status, answer.body, answer.header)
        case "/private.xml":
            send("200 OK", Data(podcast(title: "Members' Mornings", audio: "private-audio").utf8), "Content-Type: application/rss+xml\r\n")
        case "/digest.xml":
            send("200 OK", Data(podcast(title: "Digest Mornings", audio: "digest-audio").utf8), "Content-Type: application/rss+xml\r\n")
        case let audio where audio.hasPrefix("/audio/") || audio.hasPrefix("/private-audio/") || audio.hasPrefix("/digest-audio/"):
            sendRange(of: wav, type: "audio/wav", range: headers["range"], send: send)
        default:
            send("404 Not Found", Data(), "")
        }
    }

    /// The canary: if any script ran, the reader would show this text.
    static let canary = "SCRIPT RAN"

    private var atomBlog: String {
        let full = """
        <p>Full text of the <em>first</em> post.</p>\
        <script>document.body.innerHTML = '<p>\(Self.canary)</p>'</script>\
        <p onclick="document.body.innerHTML='\(Self.canary)'">A paragraph with a handler.</p>\
        <p><a href="\(base)/plain/">A link out</a></p>
        """
        return """
        <?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom"><title>Fake Notes</title>
        <link rel="self" href="\(base)/atom.xml"/><link href="\(base)/"/><id>urn:fake:notes</id>
        <updated>2025-12-02T10:00:00Z</updated><author><name>MeTime tests</name></author>
        <entry><title>Full post</title><id>urn:fake:notes:2</id><link href="\(base)/posts/2"/>
        <updated>2025-12-02T10:00:00Z</updated><content type="html">\(Self.xmlEscaped(full))</content></entry>
        <entry><title>Summary post</title><id>urn:fake:notes:1</id><link href="\(base)/posts/1"/>
        <updated>2025-12-01T10:00:00Z</updated><summary>Only the start of the second post.</summary></entry>
        </feed>
        """
    }

    private var rssBlog: String {
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel>
        <title>Fake Letters</title><link>\(base)/</link><description>An RSS blog for the UI tests.</description>
        <item><title>A letter</title><link>\(base)/letters/1</link><guid>urn:fake:letters:1</guid>
        <pubDate>Tue, 02 Dec 2025 10:00:00 GMT</pubDate><description>The letter's summary.</description>
        <content:encoded><![CDATA[<p>The whole letter, in <strong>RSS</strong>.</p>]]></content:encoded></item>
        </channel></rss>
        """
    }

    private static func xmlEscaped(_ text: String) -> String {
        text.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
    }

    /// An ETag from the episode list: unchanged, the podcast answers 304 (T004, research R7).
    private struct Answer {
        let status: String
        let body: Data
        let header: String
    }

    private func podcastAnswer(ifNoneMatch: String?) -> Answer {
        let tag = "\"eps-\(episodes.sorted().map(String.init).joined(separator: "-"))\""
        if ifNoneMatch == tag { return Answer(status: "304 Not Modified", body: Data(), header: "ETag: \(tag)\r\n") }
        return Answer(
            status: "200 OK",
            body: Data(podcast().utf8),
            header: "Content-Type: application/rss+xml; charset=utf-8\r\nETag: \(tag)\r\n"
        )
    }

    /// A move or a sign-in challenge, answered before the content (US2, US4).
    private func refusal(of path: String, headers: [String: String]) -> (status: String, header: String)? {
        guard let scheme = Self.protection(of: path) else { return nil }
        if authorized(headers["authorization"], scheme: scheme, path: path) {
            // Moved only once signed in: the redirect is the one that carried credentials (US4 review).
            guard path == "/private.xml", let moved = privateMovedTo else { return nil }
            return ("301 Moved Permanently", "Location: \(moved)\r\n")
        }
        let challenge = scheme == "Basic"
            ? "Basic realm=\"Members\""
            : "Digest realm=\"Members\", qop=\"auth\", nonce=\"\(Self.nonce)\", algorithm=MD5"
        return ("401 Unauthorized", "WWW-Authenticate: \(challenge)\r\n")
    }

    /// Which sign-in a path asks for, if any.
    static func protection(of path: String) -> String? {
        if path == "/private.xml" || path.hasPrefix("/private-audio/") { return "Basic" }
        if path == "/digest.xml" || path.hasPrefix("/digest-audio/") { return "Digest" }
        return nil
    }

    private func authorized(_ header: String?, scheme: String, path: String) -> Bool {
        guard let header else { return false }
        if scheme == "Basic" {
            return header == "Basic " + Data("\(Self.username):\(password)".utf8).base64EncodedString()
        }
        guard header.hasPrefix("Digest ") else { return false }
        var params: [String: String] = [:]
        for part in header.dropFirst("Digest ".count).components(separatedBy: ",") {
            let pair = part.split(separator: "=", maxSplits: 1).map { $0.trimmingCharacters(in: .whitespaces) }
            if pair.count == 2 { params[pair[0]] = pair[1].trimmingCharacters(in: CharacterSet(charactersIn: "\"")) }
        }
        func md5(_ text: String) -> String { Insecure.MD5.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined() }
        guard let count = params["nc"], let cnonce = params["cnonce"], params["username"] == Self.username else { return false }
        let ha1 = md5("\(Self.username):Members:\(password)")
        let ha2 = md5("GET:\(params["uri"] ?? path)")
        return params["response"] == md5("\(ha1):\(Self.nonce):\(count):\(cnonce):auth:\(ha2)")
    }

    private func podcast(title: String = "Fake Mornings", audio: String = "audio") -> String {
        let days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
        // Episode numbers run 1–31 (a day in December).
        let items = episodes.filter { (1...31).contains($0) }.sorted(by: >).map { number in
            """
            <item><guid>fake-\(number)</guid><title>Episode \(number)</title>
            <pubDate>\(days[(number - 1) % 7]), \(String(format: "%02d", number)) Dec 2025 06:00:00 GMT</pubDate>
            <itunes:duration>60</itunes:duration>
            <description>Notes for episode \(number).</description>
            <enclosure url="\(base)/\(audio)/\(number).wav" type="audio/wav" length="\(wav.count)"/></item>
            """
        }
        return """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
        <title>\(title)</title><link>\(base)/</link><itunes:author>MeTime tests</itunes:author>
        <description>A podcast for the UI tests.</description>
        \(items.joined(separator: "\n"))
        </channel></rss>
        """
    }
}

extension FakeFeedServer {
    /// Fixed documents: the blogs, the pages and the lookup stand-in.
    private func document(at path: String) -> (body: String, type: String)? {
        if path.hasPrefix("/lookup?") {
            let answer = #"{"resultCount":1,"results":[{"collectionName":"Fake Mornings","feedUrl":"\#(base)/feed.xml"}]}"#
            return (answer, "application/json")
        }
        switch path {
        case "/atom.xml": return (atomBlog, "application/atom+xml; charset=utf-8")
        case "/rss-blog.xml": return (rssBlog, "application/rss+xml; charset=utf-8")
        case "/blog/":
            let head = "<title>Morning notes</title><link rel=\"alternate\" type=\"application/rss+xml\" href=\"/podcast.xml\">"
            return ("<html><head>\(head)</head></html>",
                    "text/html; charset=utf-8")
        case "/two/":
            let head = "<link rel=\"alternate\" type=\"application/rss+xml\" title=\"Audio\" href=\"/podcast.xml\">"
                + "<link rel=\"alternate\" type=\"application/atom+xml\" title=\"Notes\" href=\"/atom.xml\">"
            return ("<html><head>\(head)</head></html>", "text/html; charset=utf-8")
        case "/plain/": return ("<html><body><p>Hello</p></body></html>", "text/html")
        default: return nil
        }
    }

    /// A `Range: bytes=a-b` request gets 206 with that part; none gets the whole file.
    fileprivate func sendRange(of body: Data, type: String, range: String?, send: (String, Data, String) -> Void) {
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

    /// 8 kHz, 8-bit mono PCM silence in a WAV file.
    fileprivate static func silence(seconds: Int) -> Data {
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
