package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.playlists.PlaylistCreateResult
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T041 (Story 3, research R8): "Add to playlist" from the share confirmation, saved or queued. */
class SharePlaylistsTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun playlist(name: String): String {
        assertIs<StartupState.Ready>(core.start())
        return assertIs<PlaylistCreateResult.Created>(core.playlists.create(name)).playlistId
    }

    private suspend fun titles(playlistId: String) =
        core.playlists
            .entries(playlistId)
            .entries.size

    @Test
    fun aQueuedShareIsAddedWhenTheInboxIsDrained() =
        runTest {
            val list = playlist("Later")
            val entry = core.capture.inbox.write(SharePayload(text = "https://a.example/queued"))
            assertTrue(core.capture.choosePlaylists(entry.id, listOf(list)))
            assertEquals(0, titles(list))
            core.capture.drainInbox()
            assertEquals(1, titles(list))
        }

    @Test
    fun aChoiceMadeJustAfterTheShareWasAppliedStillAdds() =
        runTest {
            val list = playlist("Later")
            val entry = core.capture.inbox.write(SharePayload(text = "https://a.example/late"))
            core.capture.drainInbox()
            assertTrue(core.capture.choosePlaylists(entry.id, listOf(list)))
            assertEquals(1, titles(list))
        }

    @Test
    fun aShareThatWasNeverQueuedFindsNothing() =
        runTest {
            val list = playlist("Later")
            assertFalse(core.capture.choosePlaylists("00000000-0000-4000-8000-000000000001", listOf(list)))
        }

    /** A queued capture says which entry it is, so the confirmation can add it. */
    @Test
    fun aQueuedCaptureNamesItsEntry() =
        runTest {
            // Not started: the library isn't open, so the share waits in the inbox.
            assertIs<CaptureOutcome.Queued>(core.capture.capture(SharePayload(text = "https://a.example/x")))
            assertEquals(
                core.capture.inbox
                    .pending()
                    .single()
                    .id,
                core.capture.lastQueuedEntryId,
            )
        }
}
