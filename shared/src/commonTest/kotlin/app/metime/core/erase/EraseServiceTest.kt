package app.metime.core.erase

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** T091: erase removes every MeTime file and nothing else, and finishes if interrupted (FR-022, FR-023, SC-007). */
class EraseServiceTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val at = platform.locations
    private val cores = mutableListOf<AppCore>()

    /** A file in "the user's own folder", next to app storage. */
    private val userFile: Path = at.root.parent!! / "UserFolder" / "my-video.mp4"

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core() = AppCore(platform.services).also { cores += it }

    private fun write(path: Path) {
        fs.createDirectories(path.parent!!)
        fs.write(path) { writeUtf8("x") }
    }

    private suspend fun populatedCore(): AppCore {
        val c = core()
        assertIs<StartupState.Ready>(c.start())
        LibraryFixtures.populate(c.connection, items = 20)
        c.settings.setCrashReports(true, Instant.fromEpochMilliseconds(1))
        listOf(
            at.backupsDir / "library-backup-v1.db",
            at.quarantineDir / "library-1.db",
            at.workDir / "repair.db",
            at.exportsTmpDir / "MeTime-Export-2026-01-01.json",
            at.downloadsDir / "episode.mp3",
            // Feature 002 (FR-009a): picture cache and card colours.
            at.imageCacheDir / "3f2a.1",
            at.paletteCacheDir / "ab12.json",
            // Feature 003: the share inbox and kept pictures.
            at.inboxDir / "0b8f.json",
            at.picturesDir / "0b8f.jpg",
        ).forEach(::write)
        write(userFile)
        return c
    }

    private fun everythingUnderRoot(): List<Path> =
        if (fs.exists(at.root)) fs.listRecursively(at.root).toList() else emptyList()

    @Test
    fun eraseDeletesEverythingMeTimeStoresAndNothingElse() =
        runTest {
            val c = populatedCore()
            assertTrue(fs.exists(at.installIdFile))

            assertEquals(EraseResult.Completed, c.eraseAll())

            assertEquals(emptyList(), everythingUnderRoot(), "nothing left under app storage")
            assertTrue(fs.exists(userFile), "files in the user's folders are never touched")
            assertEquals("stop", platform.diagnostics.calls.last(), "diagnostics stopped and queued events deleted")
        }

    @Test
    fun eraseForgetsCardColoursKeptInMemory() =
        runTest {
            val c = populatedCore()
            val red = IntArray(16 * 16) { 0xFFD03030.toInt() }
            c.cardColors.learn("https://a.example/1.jpg", red, 16, 16)
            assertEquals(EraseResult.Completed, c.eraseAll())
            assertNull(c.cardColors.known("https://a.example/1.jpg"))
        }

    @Test
    fun afterErasingTheAppStartsLikeANewInstall() =
        runTest {
            val c = populatedCore()
            c.eraseAll()
            assertIs<StartupState.Ready>(c.start())
            assertEquals(0, c.libraryCounts().items)
            // Back to the defaults: the recorded consent time is gone.
            assertNull(c.settings.current.value.crashReports.consentedAt)
        }

    /** Feature 006 (T059): playlists, their entries and a playlist playing are gone after an erase. */
    @Test
    fun eraseRemovesPlaylistsAndStopsOneThatIsPlaying() =
        runTest {
            val support =
                app.metime.core.playlists
                    .PlaylistTestSupport(platform)
                    .start()
            val c = support.core.also { cores += it }
            val list =
                (
                    c.playlists.create(
                        "Commute",
                    ) as app.metime.core.playlists.PlaylistCreateResult.Created
                ).playlistId
            c.playlists.add(
                list,
                app.metime.core.playlists.PlaylistTarget
                    .Item(support.item(1)),
            )
            c.playlistPlayback.play(list)
            kotlin.test.assertNotNull(c.playlistPlayback.state.value)

            assertEquals(EraseResult.Completed, c.eraseAll())

            assertNull(c.playlistPlayback.state.value, "nothing plays from an erased library")
            assertIs<StartupState.Ready>(c.start())
            assertEquals(emptyList(), c.playlists.list().first())
            assertEquals(
                0L,
                c.connection.database.playlistQueries
                    .countEntries()
                    .executeAsOne(),
            )
        }

    @Test
    fun anInterruptedEraseIsFinishedAtTheNextStart() =
        runTest {
            val c = populatedCore()
            c.close()
            // The marker was written and then the app died before deleting anything.
            fs.write(at.erasePendingMarker) { writeUtf8("1") }

            val next = core()
            assertIs<StartupState.Ready>(next.start())

            assertEquals(0, next.libraryCounts().items)
            assertFalse(fs.exists(at.erasePendingMarker))
            assertFalse(fs.exists(at.backupsDir / "library-backup-v1.db"))
            assertTrue(fs.exists(userFile))
        }
}
