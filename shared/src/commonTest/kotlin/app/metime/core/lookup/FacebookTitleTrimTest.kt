package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Facebook titles saved with Facebook's counts before them lose the counts, once. */
class FacebookTitleTrimTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun save(
        link: String,
        subject: String,
    ): String {
        assertIs<StartupState.Ready>(core.start())
        return assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = link, subject = subject))).itemId
    }

    private fun trim() = FacebookTitleTrim(core.connection) { platform.clock.now().toEpochMilliseconds() }.runIfNeeded()

    @Test
    fun facebookTitlesLoseTheCountsBeforeThemOnce() =
        runTest {
            val reel =
                save("https://www.facebook.com/reel/1000000000000001/", "48K views · 91K reactions | A morning run")
            val plain = save("https://www.facebook.com/somepage/posts/1", "Fresh bread today")
            val other = save("https://example.com/a", "Prices | Example shop")
            core.connection.database.libraryMetaQueries
                .setValue(FacebookTitleTrim.FACEBOOK_TRIM_DONE_KEY, "")

            assertEquals(1, trim())
            assertEquals("A morning run", core.item(reel).title)
            assertEquals("Fresh bread today", core.item(plain).title)
            assertEquals("Prices | Example shop", core.item(other).title, "only Facebook items")
            assertEquals(0, trim(), "once")
        }

    @Test
    fun aTitleThatIsOnlyFacebooksPageTitleKeepsItsName() =
        runTest {
            val post = save("https://www.facebook.com/somepage/posts/2", "Jane's 40th birthday | Facebook")
            core.connection.database.libraryMetaQueries
                .setValue(FacebookTitleTrim.FACEBOOK_TRIM_DONE_KEY, "")

            assertEquals(0, trim())
            assertEquals("Jane's 40th birthday | Facebook", core.item(post).title)
        }

    @Test
    fun anItemThatFailsANewerRuleKeepsItsTitleAndTheLibraryStillOpens() =
        runTest {
            val reel = save("https://www.facebook.com/reel/1000000000000002/", "12 views | A run")
            val good = save("https://www.facebook.com/reel/1000000000000003/", "9 views | A swim")
            val db = core.connection.database
            db.contentItemQueries.setMetadata("[]", 1L, reel)
            db.libraryMetaQueries.setValue(FacebookTitleTrim.FACEBOOK_TRIM_DONE_KEY, "")

            assertEquals(1, trim())
            assertEquals(
                "12 views | A run",
                db.contentItemQueries
                    .selectById(reel)
                    .executeAsOne()
                    .title,
            )
            assertEquals("A swim", core.item(good).title)
        }
}
