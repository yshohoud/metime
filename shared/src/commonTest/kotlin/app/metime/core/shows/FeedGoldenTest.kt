package app.metime.core.shows

import app.metime.core.fakes.testResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T007, SC-009: every recorded feed parses to exactly its golden file, on JVM and on iOS. To
 * re-record after a deliberate change: `RECORD_FEED_GOLDENS=1 ./gradlew :shared:jvmTest --tests '*RecordFeedGoldens*'`.
 */
class FeedGoldenTest {
    @Test
    fun everyRecordedFeedMatchesItsGolden() {
        val names = FeedGoldens.feeds()
        assertTrue(names.size >= 50, "${names.size} recorded feeds")
        val wrong =
            names.filter { name ->
                val expected = testResource("feeds/real/${name.removeSuffix(".xml")}.expected.json").decodeToString()
                FeedGoldens.render(name) != expected
            }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun recordedFeedsGiveFeedsWithItems() {
        val empty =
            FeedGoldens.feeds().filter { name ->
                val result = FeedParser.read(testResource("feeds/real/$name"), "https://feeds.example/$name")
                (result as? FeedParser.Result.Feed)?.feed?.items.isNullOrEmpty()
            }
        assertEquals(emptyList(), empty)
    }
}
