package app.metime.android.player

import app.metime.android.lookup.OkHttpDetailsFetcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.atomic.AtomicInteger

/** T099 review (invariant 20, F6): a private or http address is refused before MeTime connects to it. */
class MediaHttpTest {
    private val server = MockWebServer()
    private val connects = AtomicInteger()
    private val connected = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val counting =
        object : EventListener() {
            override fun connectStart(
                call: Call,
                inetSocketAddress: InetSocketAddress,
                proxy: Proxy,
            ) {
                connects.incrementAndGet()
                connected += inetSocketAddress.address.hostAddress.orEmpty()
            }
        }

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun get(
        allowLocal: Boolean,
        path: String = "/ep.mp3",
    ) = MediaHttp
        .client(null, allowLocal)
        .newBuilder()
        .eventListener(counting)
        .build()
        .newCall(Request.Builder().url(server.url(path)).build())
        .execute()

    @Test
    fun aPrivateAddressIsNeverConnectedTo() {
        assertThrows(OkHttpDetailsFetcher.BlockedAddress::class.java) { get(allowLocal = false) }
        assertEquals(0, connects.get())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aRedirectToThePrivateNetworkIsRefusedBeforeConnecting() {
        server.enqueue(
            MockResponse
                .Builder()
                .code(302)
                .addHeader("Location", "https://192.168.1.1:9/x")
                .build(),
        )
        assertThrows(OkHttpDetailsFetcher.BlockedAddress::class.java) { get(allowLocal = true) }
        assertFalse(connected.toString(), "192.168.1.1" in connected)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aSixthRedirectEndsIt() {
        repeat(6) { n ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(302)
                    .addHeader("Location", "/hop$n")
                    .build(),
            )
        }
        server.enqueue(MockResponse.Builder().body("audio").build())
        assertThrows(OkHttpDetailsFetcher.BlockedAddress::class.java) { get(allowLocal = true) }
        assertEquals(6, server.requestCount)
    }

    @Test
    fun fiveRedirectsArrive() {
        repeat(5) { n ->
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(302)
                    .addHeader("Location", "/hop$n")
                    .build(),
            )
        }
        server.enqueue(MockResponse.Builder().body("audio").build())
        get(allowLocal = true).use { assertEquals("audio", it.body.string()) }
    }
}
