@preconcurrency import MeTimeCore
import Foundation
import Testing
@testable import MeTime

/// Feature 005 T021 (contracts/feed-fetch.md "How"): the fetcher sends what the core planned and
/// nothing else, and hands back everything the core needs.
@Suite(.serialized)
struct FeedFetcherTests {
    private let fetcher = FeedFetcher(version: "9.9", allowLocal: false, extraProtocols: [StubProtocol.self])

    private func fetch(
        _ url: String = "https://feeds.example.com/feed.xml",
        max: Int64 = 1_000,
        etag: String? = nil,
        authorization: String? = nil,
        authorizationHost: String? = nil
    ) -> FeedFetch {
        FeedFetch(
            showId: "s", url: url, purpose: .feed, maxBytes: max, accept: FeedChecks.companion.ACCEPT_FEED,
            ifNoneMatch: etag, ifModifiedSince: nil, authorization: authorization,
            authorizationHost: authorizationHost, attempt: 0, checkId: 1
        )
    }

    @Test
    func credentialsGoOnlyToTheirOwnHostAndPort() throws {
        // T076 review: the host the core kept is an origin, host[:port], with https's 443 left out.
        func same(_ url: String, _ host: String?) throws -> Bool { FeedFetcher.sameHost(try #require(URL(string: url)), host) }
        #expect(try same("https://a.com/feed", "a.com"))
        #expect(try same("https://a.com:443/feed", "a.com"))
        #expect(try same("https://A.COM/feed", "a.com"))
        #expect(try same("https://a.com:8443/feed", "a.com:8443"))
        #expect(try !same("https://a.com:8443/feed", "a.com"))
        #expect(try !same("https://a.com/feed", "a.com:8443"))
        #expect(try !same("https://b.a.com/feed", "a.com"))
        #expect(try !same("https://a.com/feed", nil))
    }

    @Test
    func aPrivateFilesChallengeIsAnsweredOnlyForItsOwnHostAndPort() {
        let loader = AuthenticatingLoader(host: "a.com", username: "u", password: "p")
        func space(
            _ host: String, _ port: Int, _ scheme: String = "https", _ method: String = NSURLAuthenticationMethodHTTPBasic
        ) -> URLProtectionSpace {
            URLProtectionSpace(host: host, port: port, protocol: scheme, realm: "r", authenticationMethod: method)
        }
        #expect(loader.accepts(space("a.com", 443)))
        #expect(loader.accepts(space("A.com", 443, "https", NSURLAuthenticationMethodHTTPDigest)))
        #expect(!loader.accepts(space("a.com", 8443)))
        #expect(!loader.accepts(space("cdn.com", 443)))
        #expect(!loader.accepts(space("a.com", 80, "http")))
        #expect(!loader.accepts(space("a.com", 443, "https", NSURLAuthenticationMethodServerTrust)))
        let onPort = AuthenticatingLoader(host: "a.com:8443", username: "u", password: "p")
        #expect(onPort.accepts(space("a.com", 8443)))
        #expect(!onPort.accepts(space("a.com", 443)))
    }

    @Test
    func sendsThePlannedHeadersAndReturnsTheValidators() async throws {
        StubProtocol.reset { _ in
            StubProtocol.Stub(
                status: 200,
                headers: ["Content-Type": "application/rss+xml", "ETag": "\"v2\"", "Last-Modified": "Mon, 01 Dec 2025 00:00:00 GMT"],
                body: Data("<rss/>".utf8)
            )
        }
        let response = try #require(await fetcher.fetch(fetch(etag: "\"v1\"")) as? FeedResponseBody)
        #expect(response.status == 200)
        #expect(response.etag == "\"v2\"")
        #expect(response.lastModified == "Mon, 01 Dec 2025 00:00:00 GMT")
        #expect(response.truncated == false)
        #expect(response.permanentRedirect == false)
        let sent = try #require(StubProtocol.requests.first)
        #expect(sent.value(forHTTPHeaderField: "If-None-Match") == "\"v1\"")
        #expect(sent.value(forHTTPHeaderField: "User-Agent") == "MeTime/9.9")
        #expect(sent.value(forHTTPHeaderField: "Accept")?.hasPrefix("application/rss+xml") == true)
        #expect(sent.value(forHTTPHeaderField: "Cookie") == nil)
        #expect(sent.value(forHTTPHeaderField: "Authorization") == nil)
    }

    @Test
    func readsToTheCapThenSaysTruncated() async throws {
        StubProtocol.reset { _ in StubProtocol.Stub(status: 200, body: Data(repeating: 65, count: 5_000)) }
        let response = try #require(await fetcher.fetch(fetch(max: 1_000)) as? FeedResponseBody)
        #expect(response.truncated)
        #expect(response.bytes.size == 1_000)
    }

    @Test
    func refusesInsecureAndPrivateAddresses() async {
        StubProtocol.reset { _ in StubProtocol.Stub(status: 200) }
        #expect(await fetcher.fetch(fetch("http://feeds.example.com/feed")) is FeedResponseFailure)
        #expect(await fetcher.fetch(fetch("https://192.168.1.4/feed")) is FeedResponseFailure)
        #expect(StubProtocol.requests.isEmpty, "nothing was sent")
    }

    @Test
    func authorizationGoesOnlyToTheNamedHost() {
        let mine = fetcher.request(for: fetch(authorization: "Basic eA==", authorizationHost: "feeds.example.com"))
        #expect(mine?.value(forHTTPHeaderField: "Authorization") == "Basic eA==")
        let other = fetcher.request(for: fetch(authorization: "Basic eA==", authorizationHost: "elsewhere.example.com"))
        #expect(other?.value(forHTTPHeaderField: "Authorization") == nil)
    }

    @Test
    func passesChallengesAndStatusBack() async throws {
        StubProtocol.reset { _ in StubProtocol.Stub(status: 401, headers: ["WWW-Authenticate": "Basic realm=\"x\""]) }
        let response = try #require(await fetcher.fetch(fetch()) as? FeedResponseBody)
        #expect(response.status == 401)
        #expect(response.wwwAuthenticate == ["Basic realm=\"x\""])
    }

    @Test
    func noConnectionIsOffline() async {
        StubProtocol.reset(error: URLError(.notConnectedToInternet))
        #expect(await fetcher.fetch(fetch()) is FeedResponseOffline)
    }
}

/// Answers requests in-process and records them.
final class StubProtocol: URLProtocol, @unchecked Sendable {
    struct Stub {
        var status: Int
        var headers: [String: String] = [:]
        var body = Data()
    }

    typealias Answer = (URLRequest) -> Stub
    nonisolated(unsafe) private static var answer: Answer?
    nonisolated(unsafe) private static var error: Error?
    nonisolated(unsafe) static var requests: [URLRequest] = []

    static func reset(answer: Answer? = nil, error: Error? = nil) {
        self.answer = answer
        self.error = error
        requests = []
    }

    static func reset(_ answer: @escaping Answer) { reset(answer: answer, error: nil) }

    override static func canInit(with request: URLRequest) -> Bool { true }
    override static func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request)
        if let error = Self.error {
            client?.urlProtocol(self, didFailWithError: error)
            return
        }
        let stub = Self.answer?(request) ?? Stub(status: 404)
        guard let url = request.url,
              let response = HTTPURLResponse(url: url, statusCode: stub.status, httpVersion: "HTTP/1.1", headerFields: stub.headers)
        else {
            client?.urlProtocol(self, didFailWithError: URLError(.badURL))
            return
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: stub.body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
