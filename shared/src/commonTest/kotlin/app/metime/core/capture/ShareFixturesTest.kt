package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.toDomain
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T079 (SC-009): every way the apps in spec User Story 4 share is saved with the right source, kind and identity. */
class ShareFixturesTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    @Test
    fun everyShareShapeIsSavedAsExpected() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            assertTrue(ShareFixtures.all.size >= 10, "fixtures cover the apps")
            for (fixture in ShareFixtures.all + ShareFixtures.shows) {
                val outcome = core.capture.capture(fixture.payload)
                val id =
                    when (outcome) {
                        is CaptureOutcome.Saved -> outcome.itemId
                        is CaptureOutcome.AlreadySaved -> outcome.itemId
                        else -> error("${fixture.name}: $outcome")
                    }
                val item =
                    core.connection.database.contentItemQueries
                        .selectById(id)
                        .executeAsOne()
                        .toDomain()
                assertEquals(fixture.source, item.source, fixture.name)
                assertEquals(fixture.kind, item.kind, fixture.name)
                assertEquals(fixture.identityKey, item.identityKey, fixture.name)
            }
        }
}
