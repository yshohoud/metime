package app.metime.core.capture

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.LibraryFixtures
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testDriverFactory
import app.metime.core.library.model.toRow
import app.metime.core.platform.DatabaseDriverFactory
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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

    /** A library as the v1 → v2 migration leaves it: each item's identity is its own link. */
    private suspend fun upgradedLibrary(vararg urls: String): List<String> {
        val core = started()
        val db = core.connection.database
        val ids =
            urls.mapIndexed { n, url ->
                val item =
                    LibraryFixtures
                        .item(
                            n,
                            longTitle = false,
                        ).copy(url = url, identityKey = url, createdAt = 1_000L + n)
                db.contentItemQueries.insert(item.toRow())
                item.id
            }
        db.libraryMetaQueries.setValue(IdentityBackfill.DONE_KEY, "")
        core.close()
        return ids
    }

    private fun AppCore.keyOf(id: String): String? =
        connection.database.contentItemQueries
            .selectById(id)
            .executeAsOne()
            .identity_key

    @Test
    fun existingItemsGetRecognisedIdentities() =
        runTest {
            val (video, article) =
                upgradedLibrary("https://youtu.be/dQw4w9WgXcQ?si=abc", "https://example.com/a?utm_source=x&id=7")
            val core = started()
            assertEquals("youtube:dQw4w9WgXcQ", core.keyOf(video))
            assertEquals("https://example.com/a?id=7", core.keyOf(article))
            // Sharing the same video in another form now finds it.
            assertEquals(
                CaptureOutcome.AlreadySaved(video),
                core.capture.capture(SharePayload(text = "https://www.youtube.com/watch?v=dQw4w9WgXcQ")),
            )
        }

    @Test
    fun twoItemsThatWouldCollideKeepTheirKeysAndBothStay() =
        runTest {
            val (older, newer) =
                upgradedLibrary("https://youtu.be/dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            val core = started()
            assertEquals("youtube:dQw4w9WgXcQ", core.keyOf(older), "the older one gets the identity")
            assertEquals(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                core.keyOf(newer),
                "the other keeps its plain key",
            )
            assertEquals(
                2L,
                core.connection.database.contentItemQueries
                    .count()
                    .executeAsOne(),
                "never merged",
            )
            assertEquals(1, core.identityBackfillCollisions)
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
            assertEquals("youtube:vid00000000", core.keyOf(ids.first()))
            assertEquals("youtube:vid${(urls.size - 1).toString().padStart(8, '0')}", core.keyOf(ids.last()))
            assertEquals(
                "done",
                core.connection.database.libraryMetaQueries
                    .getValue(IdentityBackfill.DONE_KEY)
                    .executeAsOne(),
            )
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
            assertEquals("youtube:dQw4w9WgXcQ", core.keyOf(video), "finished on the next start")
        }
}
