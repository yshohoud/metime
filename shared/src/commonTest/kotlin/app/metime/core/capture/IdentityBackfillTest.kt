package app.metime.core.capture

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItems
import app.metime.core.fakes.testDriverFactory
import app.metime.core.library.model.toRow
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T087 (research.md R9): after the upgrade to schema 2, existing items get recognised identities on
 * first start, in batches; two that would collide keep their plain keys, counted, never merged.
 */
class IdentityBackfillTest {
    /** Fails identity updates with a full disk while [failures] > 0. */
    private class FailingKeys(
        private val real: DatabaseDriverFactory,
    ) : DatabaseDriverFactory by real {
        var failures = 0

        override fun open(
            db: okio.Path,
            foreignKeys: Boolean,
        ): SqlDriver {
            val delegate = real.open(db, foreignKeys)
            return object : SqlDriver by delegate {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<Long> {
                    if (failures > 0 && "SET identity_key" in sql) {
                        failures--
                        error("[SQLITE_FULL] database or disk is full")
                    }
                    return delegate.execute(identifier, sql, parameters, binders)
                }
            }
        }
    }

    private val failingKeys = FailingKeys(testDriverFactory())
    private val platform = TestPlatformServices(drivers = failingKeys)
    private val cores = mutableListOf<AppCore>()

    @AfterTest
    fun tearDown() = cores.forEach { it.close() }

    private suspend fun started(): AppCore =
        AppCore(platform.services).also {
            cores += it
            assertIs<StartupState.Ready>(it.start())
        }

    /**
     * A library as the v1 → v2 migration leaves it: each item's identity is its own link. Written
     * directly: these are rows an older version wrote, which today's app can't produce (it saves
     * every item with its recognised identity), and the pending backfill marker the migration sets.
     */
    private suspend fun upgradedLibrary(vararg urls: String): List<String> {
        val core = started()
        val ids = core.insertOldItems(urls.toList())
        core.connection.database.libraryMetaQueries
            .setValue(IdentityBackfill.DONE_KEY, "")
        core.close()
        cores.remove(core)
        return ids
    }

    /** Items as an older version saved them, keyed by their plain link (see [upgradedLibrary]). */
    private fun AppCore.insertOldItems(
        urls: List<String>,
        first: Int = 0,
    ): List<String> =
        urls.mapIndexed { n, url ->
            val item =
                LibraryFixtures
                    .item(
                        first + n,
                        longTitle = false,
                    ).copy(url = url, identityKey = url, createdAt = 1_000L + first + n)
            connection.database.contentItemQueries
                .insert(item.toRow())
            item.id
        }

    /** What sharing [url] finds: the item it's already saved as, or null when it's saved anew. */
    private suspend fun AppCore.sharing(url: String): String? =
        (capture.capture(SharePayload(text = url)) as? CaptureOutcome.AlreadySaved)?.itemId

    @Test
    fun existingItemsGetRecognisedIdentities() =
        runTest {
            val (video, article) =
                upgradedLibrary("https://youtu.be/dQw4w9WgXcQ?si=abc", "https://example.com/a?utm_source=x&id=7")
            val core = started()
            // Sharing the same video in another form now finds it (identity youtube:dQw4w9WgXcQ) ...
            assertEquals(video, core.sharing("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
            // ... and the article without its tracking parameter (identity https://example.com/a?id=7).
            assertEquals(article, core.sharing("https://example.com/a?id=7"))
        }

    @Test
    fun twoItemsThatWouldCollideKeepTheirKeysAndBothStay() =
        runTest {
            val (older, newer) =
                upgradedLibrary("https://youtu.be/dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            val core = started()
            assertEquals(1, core.identityBackfillCollisions)
            assertEquals(setOf(older, newer), core.feedItems().map { it.id }.toSet(), "never merged")
            // The older one gets the identity: the video shared in any form finds it, never the other
            // (which keeps its plain key) and never a third card.
            assertEquals(
                older,
                core.sharing("https://youtu.be/dQw4w9WgXcQ?si=again"),
                "the older one gets the identity",
            )
            assertEquals(
                older,
                core.sharing("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
                "even its plain address finds the older one",
            )
            // The newer item's own key (its plain link, kept) isn't checked: no app path reads it back,
            // since every share of that link now finds the older item. That both stay is checked below.
            assertEquals(setOf(older, newer), core.feedItems().map { it.id }.toSet())
        }

    @Test
    fun itRunsOnceAndCoversLargeLibrariesInBatches() =
        runTest {
            val urls =
                (0 until IdentityBackfill.BATCH_SIZE * 2 + 7).map {
                    "https://youtu.be/vid${it.toString().padStart(
                        8,
                        '0',
                    )}"
                }
            val ids = upgradedLibrary(*urls.toTypedArray())
            val core = started()
            assertEquals(ids.first(), core.sharing("https://www.youtube.com/watch?v=vid00000000"))
            val last = (urls.size - 1).toString().padStart(8, '0')
            assertEquals(ids.last(), core.sharing("https://www.youtube.com/watch?v=vid$last"))
            // Done: an old-style row that turns up afterwards (written directly, as an older version
            // would) is left as it is on the next start, so the backfill didn't run again.
            val straggler = core.insertOldItems(listOf("https://youtu.be/late0000000"), first = urls.size).single()
            core.close()
            cores.remove(core)
            val again = started()
            assertEquals(null, again.sharing("https://www.youtube.com/watch?v=late0000000"), "not run again")
            assertTrue(again.feedItems().any { it.id == straggler })
        }

    /** Batch 7 review: a full disk (or any storage failure) during the backfill never stops the app opening. */
    @Test
    fun aStorageFailureLeavesTheBackfillForTheNextStart() =
        runTest {
            val (video) = upgradedLibrary("https://youtu.be/dQw4w9WgXcQ?si=abc")
            failingKeys.failures = 1
            assertIs<StartupState.Ready>(started().start())
            cores.forEach { it.close() }
            cores.clear()
            failingKeys.failures = 0
            val core = started()
            assertEquals(
                video,
                core.sharing("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
                "finished on the next start",
            )
        }
}
