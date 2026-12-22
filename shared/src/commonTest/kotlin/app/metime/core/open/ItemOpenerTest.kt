package app.metime.core.open

import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.exported
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

/** T005 (FR-001–FR-004, FR-003, research R8, contracts/open-api.md): choosing the viewer and recording "opened". */
class ItemOpenerTest {
    private val t = OpenTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    @Test
    fun openingAWebLinkRecordsOneOpenedEventAndPlansTheInAppBrowser() =
        runTest {
            t.start()
            val id = t.add()
            val opened = assertIs<OpenResult.Opened>(t.core.opener.open(id))
            assertEquals(ViewerPlan.InAppBrowser("https://example.com/article", null), opened.session.plan)
            assertEquals(id, opened.session.itemId)
            assertEquals(listOf("opened"), t.eventTypes(id))
            assertEquals(Instant.fromEpochMilliseconds(t.now()).toString(), t.events(id).single().occurredAt)
        }

    @Test
    fun openingTwiceWhileTheViewerIsOpenReturnsTheSameSessionAndRecordsNothingMore() =
        runTest {
            t.start()
            val id = t.add()
            val first = assertIs<OpenResult.Opened>(t.core.opener.open(id)).session
            val again = assertIs<OpenResult.Reopened>(t.core.opener.open(id)).session
            assertSame(first, again)
            assertEquals(listOf("opened"), t.eventTypes(id))
            first.close()
            t.advance("1s")
            assertIs<OpenResult.Opened>(t.core.opener.open(id))
            assertEquals(listOf("opened", "opened"), t.eventTypes(id))
        }

    @Test
    fun onlyWebAddressesAreOpened() =
        runTest {
            t.start()
            val id = t.add()
            for (address in listOf("ftp://example.com/f", "javascript:alert(1)", "https://user:pw@example.com/a")) {
                // Damage: the app only ever saves http(s) addresses, so an older version's or a damaged row is the
                // only way an item holds another kind of address.
                t.core.connection.driver.execute(null, "UPDATE content_item SET url = ? WHERE id = ?", 2) {
                    bindString(0, address)
                    bindString(1, id)
                }
                val refused = OpenResult.NotOpenable(NotOpenableReason.NOT_A_WEB_ADDRESS)
                assertEquals(refused, t.core.opener.open(id), address)
            }
            assertTrue(t.events(id).isEmpty(), "nothing recorded for an item that can't be opened")
        }

    @Test
    fun localFilesUnavailableAndDeletedItemsDontOpen() =
        runTest {
            t.start()
            val local =
                LibraryFixtures.item(1).copy(
                    kind = ItemKind.LocalMedia,
                    source = "local_folder",
                    url = null,
                    localRef = "content://x/1",
                    identityKey = null,
                )
            // The app has no way to save a local file yet (no API writes local_ref), so it is written directly.
            t.core.connection.database.contentItemQueries
                .insert(local.toRow())
            assertEquals(
                OpenResult.NotOpenable(NotOpenableReason.LOCAL_FILE_NOT_SUPPORTED_YET),
                t.core.opener.open(local.id),
            )

            val gone = t.add("https://example.com/gone")
            // Nothing in the app marks an item unavailable yet, so the state is written directly.
            t.core.connection.driver.execute(
                null,
                "UPDATE content_item SET availability = 'unavailable' WHERE id = ?",
                1,
            ) {
                bindString(0, gone)
            }
            assertEquals(OpenResult.NotOpenable(NotOpenableReason.UNAVAILABLE), t.core.opener.open(gone))

            val deleted = t.add("https://example.com/deleted")
            t.core.items.delete(deleted)
            assertEquals(OpenResult.NotFound, t.core.opener.open(deleted))
            assertEquals(OpenResult.NotFound, t.core.opener.open("00000000-0000-4000-8000-00000000dead"))
        }

    @Test
    fun anUnknownSourceOpensInTheInAppBrowser() =
        runTest {
            t.start()
            val id = t.add("https://example.com/x", source = "something_newer", kind = ItemKind.Link)
            val plan = assertIs<OpenResult.Opened>(t.core.opener.open(id)).session.plan
            assertEquals(ViewerPlan.InAppBrowser("https://example.com/x", null), plan)
        }

    /** Feature 005 T029: a show's card opens its screen; nothing is recorded until an episode plays. */
    @Test
    fun aShowOpensItsScreen() =
        runTest {
            t.start()
            val id = t.add("https://slow.example.com/feed.xml", source = "rss", kind = ItemKind.Show)
            assertEquals(OpenResult.Show(id), t.core.opener.open(id))
            assertTrue(
                t.core
                    .exported()
                    .engagementEvents
                    .isEmpty(),
                "nothing recorded",
            )
            assertEquals(OpenResult.Show(id), t.core.opener.open(id), "no session is held for a show")
        }

    @Test
    fun aSourceWithAnAppOffersIt() =
        runTest {
            t.start()
            val id = t.add("https://www.instagram.com/p/Cabc123/", source = "instagram", kind = ItemKind.Link)
            val session = assertIs<OpenResult.Opened>(t.core.opener.open(id)).session
            val plan = assertIs<ViewerPlan.InAppBrowser>(session.plan)
            assertEquals("Instagram", plan.app?.name)
        }

    @Test
    fun aLibraryThatCantBeReadOrWrittenIsAFailureNotACrash() =
        runTest {
            t.start()
            val id = t.add()
            t.failures.failWhen = { it.trimStart().startsWith("SELECT") && "content_item" in it }
            assertIs<OpenResult.Failed>(t.core.opener.open(id))
            t.failures.failWhen = { it.trimStart().startsWith("INSERT") }
            assertIs<OpenResult.Failed>(t.core.opener.open(id))
            t.failures.failWhen = null
            assertTrue(t.events(id).isEmpty(), "nothing recorded")
            assertIs<OpenResult.Opened>(t.core.opener.open(id), "no session was left behind")
        }
}
