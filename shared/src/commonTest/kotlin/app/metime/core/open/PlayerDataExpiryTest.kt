package app.metime.core.open

import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T042 (research R11, YouTube Developer Policies III.E.4.d): what YouTube's player reported (the
 * position and length) is kept at most 30 days after it last reported them.
 */
class PlayerDataExpiryTest {
    private val t = OpenTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    private suspend fun watched(video: String = "dQw4w9WgXcQ"): String {
        val id = t.add("https://www.youtube.com/watch?v=$video", "youtube", ItemKind.Video, 300)
        val session = t.openShown(id)
        session.playerMessage("""{"type":"ready","duration":300}""")
        session.playerMessage("""{"type":"paused","position":120}""")
        session.close()
        return id
    }

    @Test
    fun playerDataOlderThanThirtyDaysIsCleared() =
        runTest {
            t.start()
            val id = watched()
            val other = t.add("https://example.com/a", durationSeconds = 600)
            t.advance("30d")
            t.advance("1h")
            assertEquals(1, PlayerDataExpiry.run(t.core.connection, t.now()))
            val row = t.row(id)
            assertEquals(0, row.progressSeconds)
            assertEquals(null, row.durationSeconds)
            assertEquals(ItemState.InProgress, row.state, "the state stays")
            assertTrue("youtube.playerDataAt" !in row.metadata)
            assertEquals(600, t.row(other).durationSeconds, "other sources untouched")
        }

    @Test
    fun recentPlayerDataStays() =
        runTest {
            t.start()
            val id = watched()
            t.advance("29d")
            assertEquals(0, PlayerDataExpiry.run(t.core.connection, t.now()))
            assertEquals(120, t.row(id).progressSeconds)
            assertEquals(300, t.row(id).durationSeconds)
        }

    @Test
    fun itRunsWhenTheLibraryOpens() =
        runTest {
            t.start()
            val id = watched()
            t.advance("31d")
            t.core.shutdown()
            t.core.start()
            assertEquals(0, t.row(id).progressSeconds)
        }

    /** Review: a row that breaks a newer rule mustn't stop the app starting, nor the other rows' expiry. */
    @Test
    fun aRowThatFailsValidationIsSkippedAndTheRestExpire() =
        runTest {
            t.start()
            val bad = watched()
            val good = watched("9bZkp7q19f0")
            // A row breaking a newer rule: today's app never saves a non-web address, so it is written directly.
            t.core.connection.driver.execute(
                null,
                "UPDATE content_item SET url = 'ftp://example.com/a' WHERE id = '$bad'",
                0,
            )
            t.advance("31d")
            assertEquals(1, PlayerDataExpiry.run(t.core.connection, t.now()))
            assertEquals(0, t.row(good).progressSeconds)
            assertEquals(120, t.row(bad).progressSeconds, "left as it was")
        }
}
