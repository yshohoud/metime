package app.metime.core.feed

import app.metime.core.fakes.LibraryFixtures
import app.metime.core.library.model.Availability
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** T006: display values (data-model.md FeedItem; research.md R8, R9; spec edge cases). */
class FeedItemMappingTest {
    private val now = 1_764_000_000_000L
    private val base = LibraryFixtures.item(1, longTitle = false).copy(savedAt = now)

    private fun map(
        item: ContentItem,
        hasNotes: Boolean = false,
        at: Long = now,
        testPictures: TestPictureAddresses? = null,
    ): FeedItem = FeedItemMapper(testPictures).map(item, hasNotes, at)

    /** What a debug build allows: its own scheme and nothing else. */
    private val debugPictures = TestPictureAddresses { it.startsWith("test-scheme://") }

    private fun savedAgo(ago: Duration): SavedAgo = map(base.copy(savedAt = now - ago.inWholeMilliseconds)).savedAgo

    // FeedItem.byline (tester's report, 2026-12-02)

    private fun reel(
        title: String = "facebook.com/reel/2212002239719895",
        metadata: String = """{"author":"Example Page"}""",
        url: String = "https://www.facebook.com/reel/2212002239719895/",
    ) = base.copy(kind = ItemKind.Video, source = "facebook", url = url, title = title, metadata = metadata)

    @Test
    fun anItemTitledOnlyByItsAddressIsNamedByItsPoster() {
        assertEquals(Byline("Example Page", BylineKind.REEL), map(reel()).byline)
        val video = reel(title = "fb.watch/LgoQDvqs2X", url = "https://fb.watch/LgoQDvqs2X/")
        assertEquals(Byline("Example Page", BylineKind.VIDEO), map(video).byline)
        val post =
            reel(
                title = "facebook.com/someone/posts/pfbid0abc",
                url = "https://www.facebook.com/someone/posts/pfbid0abc",
            ).copy(kind = ItemKind.Link)
        assertEquals(Byline("Example Page", BylineKind.POST), map(post).byline)
    }

    @Test
    fun aRealTitleOrNoPosterMeansNoByline() {
        assertNull(map(reel(title = "Morning stretches")).byline, "a found title always wins")
        assertNull(map(reel(metadata = "{}")).byline)
        assertNull(map(reel(metadata = """{"author":"  "}""")).byline)
        assertNull(map(reel(metadata = "not json")).byline)
    }

    // FeedItem.length

    @Test
    fun mediaShowsItsDuration() {
        assertEquals(ItemLength.Duration(754), map(base.copy(kind = ItemKind.Video, durationSeconds = 754)).length)
        assertEquals(
            ItemLength.Duration(3_600),
            map(base.copy(kind = ItemKind.PodcastEpisode, durationSeconds = 3_600)).length,
        )
        assertEquals(ItemLength.Duration(42), map(base.copy(kind = ItemKind.LocalMedia, durationSeconds = 42)).length)
    }

    @Test
    fun missingZeroOrAbsurdDurationsShowNoLength() {
        assertNull(map(base.copy(durationSeconds = null)).length)
        assertNull(map(base.copy(durationSeconds = 0)).length)
        assertNull(map(base.copy(durationSeconds = -5)).length)
        assertNull(map(base.copy(durationSeconds = 100 * 3_600 + 1)).length)
    }

    @Test
    fun articlesShowReadingTimeFromTheWordCount() {
        val article = base.copy(kind = ItemKind.Article, durationSeconds = null)
        assertEquals(ItemLength.ReadingTime(6), map(article.copy(metadata = """{"word_count":1350}""")).length)
        // Rounded to the nearest minute.
        assertEquals(ItemLength.ReadingTime(2), map(article.copy(metadata = """{"word_count":400}""")).length)
        // At least a minute.
        assertEquals(ItemLength.ReadingTime(1), map(article.copy(metadata = """{"word_count":20}""")).length)
    }

    @Test
    fun articlesWithoutAUsableWordCountShowNoLength() {
        val article = base.copy(kind = ItemKind.Article, durationSeconds = null)
        assertNull(map(article.copy(metadata = "{}")).length)
        assertNull(map(article.copy(metadata = """{"word_count":0}""")).length)
        assertNull(map(article.copy(metadata = """{"word_count":-3}""")).length)
        assertNull(map(article.copy(metadata = """{"word_count":"many"}""")).length)
        assertNull(map(article.copy(metadata = """{"word_count":999999999}""")).length)
        assertNull(map(article.copy(metadata = "not json")).length)
    }

    @Test
    fun linksShowNoReadingTime() {
        val link = base.copy(kind = ItemKind.Link, durationSeconds = null, metadata = """{"word_count":1350}""")
        assertNull(map(link).length)
    }

    // FeedItem.progress

    @Test
    fun progressFollowsTheState() {
        assertEquals(Progress.None, map(base.copy(state = ItemState.Unplayed, progressSeconds = 30)).progress)
        assertEquals(Progress.Finished, map(base.copy(state = ItemState.Finished)).progress)
        assertEquals(Progress.None, map(base.copy(state = ItemState.Unknown("archived"))).progress)
    }

    /** T008 (feature 004): the card menu offers Mark as finished or Mark as not finished from the state. */
    @Test
    fun theStateIsCarriedOverAsStored() {
        val states = listOf(ItemState.Unplayed, ItemState.InProgress, ItemState.Finished, ItemState.Unknown("archived"))
        for (state in states) {
            assertEquals(state, map(base.copy(state = state)).state)
        }
    }

    @Test
    fun inProgressShowsHowFarAlongClampedToOne() {
        val started = base.copy(state = ItemState.InProgress, durationSeconds = 600)
        assertEquals(Progress.Partial(0.25), map(started.copy(progressSeconds = 150)).progress)
        assertEquals(Progress.Partial(1.0), map(started.copy(progressSeconds = 9_000)).progress)
        assertEquals(Progress.Partial(0.0), map(started.copy(progressSeconds = 0)).progress)
    }

    @Test
    fun inProgressWithoutAUsableLengthHasAnUnknownFraction() {
        val started = base.copy(state = ItemState.InProgress, progressSeconds = 100)
        assertEquals(Progress.Partial(null), map(started.copy(durationSeconds = null)).progress)
        assertEquals(Progress.Partial(null), map(started.copy(durationSeconds = -1)).progress)
    }

    // FeedItem.savedAgo

    @Test
    fun savedTimeIsRelativeForAWeekThenADate() {
        assertEquals(SavedAgo.JustNow, savedAgo(30.seconds))
        assertEquals(SavedAgo.Minutes(1), savedAgo(1.minutes))
        assertEquals(SavedAgo.Minutes(59), savedAgo(59.minutes + 59.seconds))
        assertEquals(SavedAgo.Hours(2), savedAgo(2.hours + 10.minutes))
        assertEquals(SavedAgo.Days(1), savedAgo(1.days))
        assertEquals(SavedAgo.Days(6), savedAgo(7.days - 1.seconds))
        assertEquals(SavedAgo.Date(now - 7.days.inWholeMilliseconds), savedAgo(7.days))
    }

    @Test
    fun aSaveTimeInTheFutureCountsAsJustNow() {
        assertEquals(SavedAgo.JustNow, savedAgo((-3).hours))
    }

    // FeedItem.hasNotes, FeedItem.availability, FeedItem.kind, FeedItem.cursor

    @Test
    fun notesAvailabilityKindAndCursorAreCarriedOver() {
        val item = map(base.copy(kind = ItemKind.Unknown("hologram")), hasNotes = true)
        assertEquals(true, item.hasNotes)
        assertEquals(FeedAvailability.Available, item.availability)
        assertEquals(ItemKind.Unknown("hologram"), item.kind)
        assertEquals(FeedCursor(base.savedAt, base.id), item.cursor)
        assertEquals(base.title, item.title)
    }

    @Test
    fun unavailableItemsGiveAReasonByKind() {
        val gone = base.copy(availability = Availability.Unavailable)
        assertEquals(
            FeedAvailability.Unavailable(UnavailableReason.FILE_MISSING),
            map(gone.copy(kind = ItemKind.LocalMedia, url = null, localRef = "folder/file.mp4")).availability,
        )
        assertEquals(
            FeedAvailability.Unavailable(UnavailableReason.REMOVED_AT_SOURCE),
            map(gone.copy(kind = ItemKind.Video)).availability,
        )
        // A value from a newer version isn't treated as unavailable.
        assertEquals(FeedAvailability.Available, map(base.copy(availability = Availability.Unknown("x"))).availability)
    }

    // FeedItem.pictureAddress

    @Test
    fun httpsPicturesAreKeptAndHttpIsUpgraded() {
        assertEquals(
            "https://i.example.com/a.jpg",
            map(base.copy(thumbnailUrl = "https://i.example.com/a.jpg")).pictureAddress,
        )
        assertEquals(
            "https://i.example.com/a.jpg",
            map(base.copy(thumbnailUrl = "http://i.example.com/a.jpg")).pictureAddress,
        )
        assertEquals(
            "https://i.example.com/a.jpg",
            map(base.copy(thumbnailUrl = "HTTP://i.example.com/a.jpg")).pictureAddress,
        )
        // The http port isn't carried over to https.
        assertEquals(
            "https://i.example.com/a.jpg",
            map(base.copy(thumbnailUrl = "http://i.example.com:80/a.jpg")).pictureAddress,
        )
    }

    @Test
    fun otherPictureAddressesAreDropped() {
        listOf(
            null,
            "",
            "ftp://x.com/a.jpg",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "https://",
            "metime-sample://cat",
        ).forEach { assertNull(map(base.copy(thumbnailUrl = it)).pictureAddress, "for $it") }
        assertNull(map(base.copy(thumbnailUrl = "https://user:pw@i.example.com/a.jpg")).pictureAddress)
        // The user's own network is never asked, unless test pictures are allowed (CLEANUP).
        listOf(
            "http://127.0.0.1:8080/a.jpg",
            "https://192.168.1.10/a.jpg",
            "https://10.0.0.2/a.jpg",
            "https://169.254.169.254/a.jpg",
            "https://printer.local/a.jpg",
            "https://localhost/a.jpg",
            "https://[fe80::1]/a.jpg",
        ).forEach { assertNull(map(base.copy(thumbnailUrl = it)).pictureAddress, "for $it") }
    }

    @Test
    fun testPicturesAreKeptOnlyWhenTheAppAllowsThem() {
        val test = base.copy(thumbnailUrl = "test-scheme://cat")
        assertNull(map(test).pictureAddress)
        assertEquals("test-scheme://cat", map(test, testPictures = debugPictures).pictureAddress)
        // Everything else follows the normal rules.
        val web = base.copy(thumbnailUrl = "http://i.example.com/a.jpg")
        assertEquals("https://i.example.com/a.jpg", map(web, testPictures = debugPictures).pictureAddress)
    }

    @Test
    fun theCoreKnowsNoTestSchemeOfItsOwn() {
        // Release builds must not contain debug picture addresses (invariant 15).
        listOf("metime-sample://p01", "http://127.0.0.1:8080/a.jpg", "http://localhost/a.jpg").forEach {
            val address = map(base.copy(thumbnailUrl = it)).pictureAddress
            kotlin.test.assertTrue(address == null || address.startsWith("https://"), "$it → $address")
        }
    }

    @Test
    fun theSourceComesFromTheCatalog() {
        val item = map(base.copy(source = "YouTube", kind = ItemKind.Video))
        assertIs<SourceInfo>(item.source)
        assertEquals(SourceIcon.YOUTUBE, item.source.icon)
    }
}

/** The saved-time rule the apps use to keep labels current without re-reading (FR-005). */
class SavedAgoRuleTest {
    @Test
    fun theRuleMatchesWhatPagesCarry() {
        val now = 1_764_000_000_000L
        assertEquals(SavedAgo.JustNow, savedAgo(now - 10_000, now))
        assertEquals(SavedAgo.Minutes(2), savedAgo(now - 120_000, now))
        assertEquals(SavedAgo.Hours(3), savedAgo(now - 3 * 3_600_000L, now))
        assertEquals(SavedAgo.Days(2), savedAgo(now - 2 * 86_400_000L, now))
        assertEquals(SavedAgo.Date(now - 8 * 86_400_000L), savedAgo(now - 8 * 86_400_000L, now))
    }

    @Test
    fun theCoreTellsTheTimeByItsOwnClock() =
        kotlinx.coroutines.test.runTest {
            val platform =
                app.metime.core.fakes
                    .TestPlatformServices()
            val core = app.metime.core.AppCore(platform.services)
            assertEquals(platform.clock.current.toEpochMilliseconds(), core.nowMillis())
            core.close()
        }

    /** Feature 003 T050: a kept picture is offered to the loader as a file. */
    @Test
    fun aKeptPictureIsOfferedAsAFile() {
        val item = LibraryFixtures.item(1)
        val dir = "/data/metime/pictures".toPath()
        val kept = item.copy(metadata = """{"picture_kept":true}""")
        assertEquals(
            "/data/metime/pictures/${item.id}.jpg",
            FeedItemMapper(null, dir).map(kept, false, 0).keptPicturePath,
        )
        assertNull(FeedItemMapper(null, dir).map(item, false, 0).keptPicturePath)
    }
}
