package app.metime.core.shows

import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.test.Test

/** Writes the golden files when `RECORD_FEED_GOLDENS` is set; does nothing otherwise. */
class RecordFeedGoldens {
    @Test
    fun record() {
        if (System.getenv("RECORD_FEED_GOLDENS").isNullOrEmpty()) return
        val dir = "src/commonTest/resources/feeds/real".toPath()
        for (name in FeedGoldens.feeds()) {
            FileSystem.SYSTEM.write(
                dir / "${name.removeSuffix(".xml")}.expected.json",
            ) { writeUtf8(FeedGoldens.render(name)) }
        }
    }
}
