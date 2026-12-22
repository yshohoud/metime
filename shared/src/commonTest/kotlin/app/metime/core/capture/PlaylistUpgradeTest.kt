package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
import app.metime.core.lookup.LookupStep
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * YouTube playlists saved before they were recognised are plain links keyed by their address. On
 * the first start after the update they become playlists with the playlist identity, and their
 * details are looked up again, so a new share finds them (FR-011) and their card gets a picture.
 */
class PlaylistUpgradeTest {
    private val platform = TestPlatformServices()
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private suspend fun started(): AppCore =
        AppCore(platform.services).also {
            cores += it
            assertReady(it)
        }

    private suspend fun assertReady(core: AppCore) {
        kotlin.test.assertIs<StartupState.Ready>(core.start())
    }

    /**
     * A library from before playlists were recognised, holding these YouTube links. Written directly:
     * these are rows an older version wrote, which today's app can't produce (it saves a playlist as
     * a playlist), and the pending upgrade marker.
     */
    private suspend fun oldLibrary(vararg urls: String): List<String> {
        val core = started()
        val ids = core.insertOldLinks(urls.toList())
        core.connection.database.libraryMetaQueries
            .setValue(PlaylistUpgrade.DONE_KEY, "")
        core.close()
        cores.clear()
        return ids
    }

    /** YouTube links as an older version saved them (see [oldLibrary]). */
    private fun AppCore.insertOldLinks(
        urls: List<String>,
        first: Int = 0,
    ): List<String> =
        urls.mapIndexed { n, url ->
            val normalized = LinkNormalizer.normalize(url)
            val item =
                LibraryFixtures.item(first + n, longTitle = false).copy(
                    kind = ItemKind.Link,
                    source = "youtube",
                    url = normalized,
                    identityKey = LinkNormalizer.identity(normalized),
                    thumbnailUrl = null,
                    createdAt = 1_000L + first + n,
                )
            connection.database.contentItemQueries
                .insert(item.toRow())
            item.id
        }

    @Test
    fun anOldPlaylistLinkBecomesAPlaylistAndIsLookedUpAgain() =
        runTest {
            val (playlist, channel) =
                oldLibrary(
                    "https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH&si=abc",
                    "https://www.youtube.com/@RickAstleyYT",
                )
            val core = started()
            assertEquals(ItemKind.Playlist, core.feedItem(playlist).kind)
            assertEquals(
                listOf(LookupStep.SOURCE_DETAILS),
                core.lookups
                    .due()
                    .filter { it.itemId == playlist }
                    .map { it.step },
                "its details are looked up again, for the picture",
            )
            // A channel page stays a link.
            assertEquals(ItemKind.Link, core.feedItem(channel).kind)
            // Sharing it again finds it instead of adding a second card.
            assertEquals(
                CaptureOutcome.AlreadySaved(playlist),
                core.capture.capture(
                    SharePayload(text = "https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH&si=xyz"),
                ),
            )
        }

    @Test
    fun itRunsOnce() =
        runTest {
            val (playlist) = oldLibrary("https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH")
            val core = started()
            assertEquals(ItemKind.Playlist, core.feedItem(playlist).kind)
            // Done: an old playlist link that turns up afterwards (written directly, as an older version
            // would) stays a link on the next start, so the upgrade didn't run again.
            val straggler =
                core.insertOldLinks(listOf("https://youtube.com/playlist?list=PLlateLateLate"), first = 1).single()
            core.close()
            cores.clear()
            assertEquals(ItemKind.Link, started().feedItem(straggler).kind, "not run again")
        }
}
