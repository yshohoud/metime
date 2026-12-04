package app.metime.core.open

import app.metime.core.fakes.testResource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T038 (FR-052, contracts/embed-bridge.md): only well-formed player messages are accepted. */
class PlayerEventsTest {
    private fun fixture(name: String): List<String> =
        (Json.parseToJsonElement(testResource("bridge/$name").decodeToString()) as JsonArray).map {
            it.jsonPrimitive.content
        }

    @Test
    fun aRecordedWatchParses() {
        assertEquals(
            listOf(
                PlayerEvent.Ready(212.4),
                PlayerEvent.Playing(0.0),
                PlayerEvent.Position(2.01, 212.4),
                PlayerEvent.Position(4.02, 212.4),
                PlayerEvent.Paused(5.5),
                PlayerEvent.Playing(5.5),
                PlayerEvent.Ended,
            ),
            fixture("youtube-watch.json").map { PlayerEvents.parse(it) },
        )
    }

    @Test
    fun errorsCarryTheirKind() {
        assertEquals(
            listOf(
                PlayerErrorKind.NOT_EMBEDDABLE,
                PlayerErrorKind.UNAVAILABLE,
                PlayerErrorKind.NETWORK,
                PlayerErrorKind.OTHER,
            ),
            fixture("youtube-errors.json").map { (PlayerEvents.parse(it) as PlayerEvent.Error).kind },
        )
    }

    @Test
    fun readyWithoutALengthIsAllowed() {
        assertEquals(PlayerEvent.Ready(null), PlayerEvents.parse("""{"type":"ready"}"""))
    }

    @Test
    fun hostileOrMalformedMessagesAreDropped() {
        val dropped =
            listOf(
                "",
                "not json",
                "[1,2]",
                """{"type":"playing"}""",
                """{"type":"playing","position":"12"}""",
                """{"type":"playing","position":-1}""",
                """{"type":"playing","position":1e309}""",
                """{"type":"position","position":700000}""",
                """{"type":"playing","position":{"x":1}}""",
                """{"type":"error","kind":"<script>"}""",
                """{"type":"navigate","url":"https://evil.example"}""",
                """{"type":"ready","duration":10,"extra":""" + "\"" + "x".repeat(1_100) + "\"}",
                "{".repeat(500) + "}".repeat(500),
            )
        for (message in dropped) assertNull(PlayerEvents.parse(message), message.take(60))
    }
}
