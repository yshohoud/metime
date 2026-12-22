package app.metime.core.library

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.AppCore
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.exported
import app.metime.core.fakes.feedItem
import app.metime.core.fakes.feedItems
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** T017: automatic recovery of a damaged library (research.md R4, FR-010). */
class LibraryRecoveryTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private fun core(services: TestPlatformServices = platform) = AppCore(services.services).also { cores += it }

    private companion object {
        /**
         * Rows of every table are interleaved across the file, so a window this wide in the middle
         * hits item pages whatever the schema's size (feature 005 added tables, shifting the layout;
         * feature 006's entry ids and indexes put ten index pages in a row in the middle, so 9 missed).
         */
        const val DAMAGED_PAGES = 13
    }

    private suspend fun createLibrary(items: Int) {
        val c = core()
        assertIs<StartupState.Ready>(c.start())
        LibraryFixtures.populate(c, platform.clock, items)
        c.close()
    }

    private fun quarantined(): Path = fs.list(platform.locations.quarantineDir).single { it.name.endsWith(".db") }

    private fun hash(path: Path): ByteString = fs.read(path) { readByteString() }.sha256()

    @Test
    fun damagedLibraryIsQuarantinedAndRepaired() =
        runTest {
            createLibrary(items = 300)
            val original = platform.locations.libraryDb
            val pages = (fs.metadata(original).size!! / 4096).toInt()
            LibraryFixtures.damagePages(fs, original, fromPage = pages / 2, toPage = pages / 2 + DAMAGED_PAGES)
            val damagedHash = hash(original)

            val repaired = core()
            val state = assertIs<StartupState.LibraryRecovered>(repaired.start())
            val report = state.report

            // The damaged copy is kept, byte for byte (never deleted or modified).
            assertEquals(damagedHash, hash(quarantined()))
            // Counts match what the app shows of the new library.
            val counts = repaired.libraryCounts()
            assertEquals(report.recovered.items, counts.items)
            assertEquals(report.recovered.items, repaired.feedItems().size)
            assertEquals(report.recovered.notes, counts.notes)
            assertEquals(report.recovered.engagementEvents, counts.engagementEvents)
            assertEquals(report.recovered.playlists, counts.playlists)
            assertTrue(
                report.recovered.items in 1 until 300,
                "some, but not all, items survive: ${report.recovered.items}",
            )
            assertTrue(report.recovered.total + report.skipped.total > 0)
            assertEquals(false, report.timedOut)
            assertNull(repaired.startupProgress.value, "progress is null once repair finishes")
        }

    @Test
    fun destroyedHeaderGivesEmptyLibrary() =
        runTest {
            createLibrary(items = 10)
            LibraryFixtures.destroyHeader(fs, platform.locations.libraryDb)

            val c = core()
            val report = assertIs<StartupState.LibraryRecovered>(c.start()).report

            assertTrue(report.nothingRecovered)
            assertEquals(emptyList(), c.feedItems())
            assertEquals(0, c.libraryCounts().items)
            assertTrue(fs.exists(quarantined()))
        }

    @Test
    fun invalidRowsAndOrphansAreSkippedAndCounted() =
        runTest {
            // A source library written without constraints, holding rows the validators reject: rows
            // today's app can't write (an unsafe address, an empty title, orphans), so written directly.
            val source = platform.root / "source.db"
            val driver = platform.drivers.open(source)
            listOf(
                "CREATE TABLE content_item (id TEXT, kind TEXT, source TEXT, url TEXT, local_ref TEXT, title TEXT, " +
                    "thumbnail_url TEXT, duration_seconds INTEGER, state TEXT, progress_seconds INTEGER, " +
                    "availability TEXT, " +
                    "enrichment_status TEXT, metadata TEXT, saved_at INTEGER, created_at INTEGER, updated_at INTEGER)",
                "CREATE TABLE note (id TEXT, item_id TEXT, body TEXT, created_at INTEGER, updated_at INTEGER)",
                "CREATE TABLE playlist (id TEXT, name TEXT, sort_index INTEGER, created_at INTEGER, " +
                    "updated_at INTEGER)",
                "CREATE TABLE playlist_entry (playlist_id TEXT, item_id TEXT, position INTEGER, added_at INTEGER)",
                "CREATE TABLE engagement_event (id TEXT, item_id TEXT, type TEXT, occurred_at INTEGER, " +
                    "duration_seconds INTEGER, is_estimated INTEGER, created_at INTEGER)",
                "CREATE TABLE setting (key TEXT, value TEXT, updated_at INTEGER)",
            ).forEach { driver.execute(null, it, 0) }
            val good = LibraryFixtures.item(1)
            val lost = LibraryFixtures.randomId()

            fun insertItem(
                id: String,
                url: String?,
                title: String,
            ) = driver.execute(
                null,
                "INSERT INTO content_item VALUES (?, 'video', 'youtube', ?, NULL, ?, NULL, 60, 'unplayed', 0, " +
                    "'available', 'pending', '{}', 1, 1, 1)",
                3,
            ) {
                bindString(0, id)
                bindString(1, url)
                bindString(2, title)
            }
            insertItem(good.id, good.url, "Good item")
            insertItem(LibraryFixtures.randomId(), "javascript:alert(1)", "Bad URL")
            insertItem(LibraryFixtures.randomId(), "https://example.com/empty", "")
            driver.execute(
                null,
                "INSERT INTO note VALUES ('${LibraryFixtures.randomId()}', '${good.id}', 'kept', 1, 1)",
                0,
            )
            driver.execute(
                null,
                "INSERT INTO note VALUES ('${LibraryFixtures.randomId()}', '$lost', 'orphan', 1, 1)",
                0,
            )
            driver.execute(
                null,
                "INSERT INTO engagement_event VALUES " +
                    "('${LibraryFixtures.randomId()}', '$lost', 'opened', 1, NULL, 0, 1)",
                0,
            )
            driver.close()

            val target = core()
            assertIs<StartupState.Ready>(target.start())
            val report = LibraryRepairer(platform.services).repair(source, target.connection) { }

            assertEquals(1, report.recovered.items)
            assertEquals(2, report.skipped.items)
            assertEquals(1, report.recovered.notes)
            assertEquals(1, report.skipped.notes, "orphan note is skipped")
            assertEquals(1, report.skipped.engagementEvents, "orphan event is skipped")
        }

    /** Stage 1 review: shows keep their feed details, episodes their played state, events their episode. */
    @Test
    fun showsAndTheirEpisodesSurviveARepair() =
        runTest {
            val shows =
                app.metime.core.shows
                    .ShowsTestSupport(platform)
            cores += shows.core
            shows.start().runFetcher(backgroundScope)
            val feed = "https://slow.example.com/feed.xml"
            shows.serve(feed, "cases/rss-podcast.xml")
            val showId = assertIs<app.metime.core.shows.AddResult.Added>(shows.core.shows.add(feed)).itemId
            val episodes =
                shows.core.shows
                    .episodes(showId)
                    .episodes
            val played = episodes.first { it.isPlayable }
            shows.core.shows.setEpisodeFinished(played.id, finished = true)
            shows.core.shutdown()

            val target = core(TestPlatformServices())
            assertIs<StartupState.Ready>(target.start())
            val report = LibraryRepairer(platform.services).repair(platform.locations.libraryDb, target.connection) { }

            assertEquals(1, report.recovered.shows)
            assertEquals(episodes.size, report.recovered.episodes)
            assertEquals(0, report.skipped.shows + report.skipped.episodes)
            // What the app shows of the repaired library: the show, its feed, its episodes and history.
            assertEquals(
                episodes.size,
                target.shows
                    .episodes(showId)
                    .episodes.size,
            )
            // The count the show's screen and card give, kept with the show, survives the repair.
            assertEquals(episodes.size, checkNotNull(target.shows.show(showId)).episodeCount)
            assertEquals(episodes.size, target.feedItem(showId).show?.episodeCount)
            val exported = target.exported()
            val show = exported.item(showId)
            assertEquals(feed, show.show?.feedUrl)
            val exportedEpisodes = checkNotNull(show.episodes)
            assertEquals(episodes.size, exportedEpisodes.size)
            assertEquals("finished", exportedEpisodes.single { it.id == played.id }.state)
            assertEquals(played.id, exported.events(showId).single().episodeId)
        }

    @Test
    fun progressIsReportedWhileRepairing() =
        runTest {
            createLibrary(items = 200)
            val db = platform.locations.libraryDb
            val pages = (fs.metadata(db).size!! / 4096).toInt()
            LibraryFixtures.damagePages(fs, db, fromPage = pages / 2, toPage = pages / 2 + 3)
            // Recorded straight from the opener's callback: a StateFlow observer can miss short-lived
            // values, because StateFlow keeps only the latest.
            val seen = mutableListOf<StartupProgress?>()
            val result = LibraryOpener(platform.services, DefaultLibrarySchema) { seen += it }.open()
            assertIs<LibraryOpener.Result.Recovered>(result).connection.close()
            assertTrue(seen.any { it != null }, "progress emitted during repair")
            assertTrue(seen.filterNotNull().zipWithNext().all { (a, b) -> b.rowsProcessed >= a.rowsProcessed })
            assertNull(seen.last(), "progress ends with null")
        }

    @Test
    fun budgetExhaustionKeepsRowsCopiedSoFar() =
        runTest {
            createLibrary(items = 300)
            val original = platform.locations.libraryDb
            val pages = (fs.metadata(original).size!! / 4096).toInt()
            LibraryFixtures.damagePages(fs, original, fromPage = pages / 2, toPage = pages / 2 + DAMAGED_PAGES)
            // Every clock read moves time forward 1 s. Splitting the damaged ranges takes far more than
            // 30 reads, so the 30 s budget runs out part-way through.
            platform.clock.autoAdvance = 1.seconds

            val c = core()
            val report = assertIs<StartupState.LibraryRecovered>(c.start()).report

            assertTrue(report.timedOut)
            assertEquals(report.recovered.items, c.libraryCounts().items)
        }

    @Test
    fun onlyCorruptionErrorsAreCaught() =
        runTest {
            createLibrary(items = 5)
            val failing =
                TestPlatformServices(root = platform.root, drivers = ExplodingDriverFactory(platform.drivers))
            assertFailsWith<IllegalStateException> { core(failing).start() }
        }

    /** Opens real drivers whose queries fail with a non-corruption error. */
    private class ExplodingDriverFactory(private val real: DatabaseDriverFactory) : DatabaseDriverFactory {
        override fun open(
            db: Path,
            foreignKeys: Boolean,
        ): SqlDriver {
            val delegate = real.open(db, foreignKeys)
            return object : SqlDriver by delegate {
                override fun <R> executeQuery(
                    identifier: Int?,
                    sql: String,
                    mapper: (SqlCursor) -> QueryResult<R>,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<R> = error("disk unplugged")
            }
        }
    }

    /** T125: repair never carries over a consent without its consent time. */
    @Test
    fun repairTurnsUnprovenConsentOff() =
        runTest {
            createLibrary(items = 3)
            // A consent with no consent time, as an older version could store; today's app can't.
            val driver = platform.drivers.open(platform.locations.libraryDb)
            driver.execute(
                null,
                "INSERT OR REPLACE INTO setting VALUES ('privacy.crash_reports', '{\"enabled\":true}', 1)",
                0,
            )
            driver.close()
            val source = platform.root / "source.db"
            fs.copy(platform.locations.libraryDb, source)

            val other = TestPlatformServices()
            val target = core(other)
            assertIs<StartupState.Ready>(target.start())
            LibraryRepairer(platform.services).repair(source, target.connection) { }

            val stored = assertNotNull(target.exported().settings["privacy.crash_reports"]).toString()
            assertFalse(stored.contains("\"enabled\":true"), stored)
        }
}
