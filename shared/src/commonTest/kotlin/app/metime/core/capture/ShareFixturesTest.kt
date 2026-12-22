package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.exported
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
            val fixtures = ShareFixtures.all + ShareFixtures.shows
            val saved = mutableMapOf<String, String>() // identity key → the item it was saved as
            for (fixture in fixtures) {
                val outcome = core.capture.capture(fixture.payload)
                val id =
                    when (outcome) {
                        is CaptureOutcome.Saved -> outcome.itemId
                        is CaptureOutcome.AlreadySaved -> outcome.itemId
                        else -> error("${fixture.name}: $outcome")
                    }
                val item = core.exported().item(id)
                assertEquals(fixture.source, item.source, fixture.name)
                assertEquals(fixture.kind.raw, item.kind, fixture.name)
                // The identity is seen the way the user sees it: shares with the same identity are one
                // item, shares with different ones are different items, and sharing again finds it.
                val sameIdentity = saved.getOrPut(fixture.identityKey) { id }
                assertEquals(sameIdentity, id, "${fixture.name}: the same identity is the same item")
                assertEquals(CaptureOutcome.AlreadySaved(id), core.capture.capture(fixture.payload), fixture.name)
                // The identity it was saved with is the one expected: another form of the link finds it.
                assertEquals(
                    CaptureOutcome.AlreadySaved(id),
                    core.capture.capture(SharePayload(text = fixture.otherForm)),
                    "${fixture.name}: ${fixture.otherForm}",
                )
            }
            assertEquals(saved.size, saved.values.toSet().size, "different identities are different items")
            assertEquals(saved.size, core.exported().items.size)
        }
}
