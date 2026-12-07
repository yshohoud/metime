package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toRow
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

    /** A library from before playlists were recognised, holding these YouTube links. */
    private suspend fun oldLibrary(vararg urls: String): List<String> {
        val core = started()
        val db = core.connection.database
        val ids =
            urls.mapIndexed { n, url ->
                val normalized = LinkNormalizer.normalize(url)
                val item =
                    LibraryFixtures.item(n, longTitle = false).copy(
                        kind = ItemKind.Link,
                        source = "youtube",
                        url = normalized,
                        identityKey = LinkNormalizer.identity(normalized),
                        thumbnailUrl = null,
                        createdAt = 1_000L + n,
                    )
                db.contentItemQueries.insert(item.toRow())
                item.id
            }
        db.libraryMetaQueries.setValue(PlaylistUpgrade.DONE_KEY, "")
        core.close()
        cores.clear()
        return ids
    }

    private fun AppCore.row(id: String) =
        connection.database.contentItemQueries
            .selectById(id)
            .executeAsOne()

    @Test
    fun anOldPlaylistLinkBecomesAPlaylistAndIsLookedUpAgain() =
        runTest {
            val (playlist, channel) =
                oldLibrary(
                    "https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH&si=abc",
                    "https://www.youtube.com/@RickAstleyYT",
                )
            val core = started()
            val upgraded = core.row(playlist)
            assertEquals(ItemKind.Playlist.raw, upgraded.kind)
            assertEquals("youtube:playlist:PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH", upgraded.identity_key)
            assertEquals("pending", upgraded.enrichment_status)
            assertEquals(
                listOf("details"),
                core.connection.database.detailsLookupQueries
                    .forItem(playlist)
                    .executeAsList()
                    .map { it.purpose },
                "its details are looked up again, for the picture",
            )
            // A channel page stays a link.
            assertEquals(ItemKind.Link.raw, core.row(channel).kind)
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
            oldLibrary("https://youtube.com/playlist?list=PLRqwX-V7Uu6ZiZxtDDRCi6uhfTH4FilpH")
            val core = started()
            assertEquals(
                "done",
                core.connection.database.libraryMetaQueries
                    .getValue(PlaylistUpgrade.DONE_KEY)
                    .executeAsOne(),
            )
        }
}
