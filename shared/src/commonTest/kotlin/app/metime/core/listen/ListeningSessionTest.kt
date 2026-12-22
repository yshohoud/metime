package app.metime.core.listen

import app.metime.core.fakes.exported
import app.metime.core.fakes.testResource
import app.metime.core.shows.AddResult
import app.metime.core.shows.CheckOutcome
import app.metime.core.shows.Episode
import app.metime.core.shows.MediaKind
import app.metime.core.shows.NotPlayableReason
import app.metime.core.shows.ShowsTestSupport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** T025 (research R8, FR-040–FR-045): the rules of listening, from the player's facts. */
class ListeningSessionTest {
    private val t = ShowsTestSupport()
    private lateinit var showId: String
    private lateinit var episodes: List<Episode>

    @AfterTest
    fun tearDown() = t.close()

    private val url = "https://slow.example.com/feed.xml"

    private suspend fun setUp(scope: kotlinx.coroutines.CoroutineScope) {
        t.start().runFetcher(scope)
        t.serve(url, "cases/rss-podcast.xml")
        showId = assertIs<AddResult.Added>(t.core.shows.add(url)).itemId
        episodes =
            t.core.shows
                .episodes(showId)
                .episodes
    }

    private fun episode(title: String) = episodes.single { it.title.startsWith(title) }

    /** The episode as the show's screen lists it. */
    private suspend fun row(id: String) =
        t.core.shows
            .episodes(showId)
            .episodes
            .single { it.id == id }

    /** The episode's history, as the app's export holds it; the checks here don't depend on its order. */
    private suspend fun events(id: String) =
        t.core
            .exported()
            .eventsInAnyOrder(showId)
            .filter { it.episodeId == id }

    private suspend fun stream(id: String) = assertIs<PlayPlan.Stream>(t.core.listening.play(id))

    private fun advance(seconds: Int) = t.platform.clock.advance(seconds.seconds)

    @Test
    fun playingPlansTheStreamAndRecordsOpenedOnce() =
        runTest {
            setUp(backgroundScope)
            val three = episode("Episode 3")
            assertTrue(three.isNew)
            val plan = stream(three.id)
            assertEquals("https://cdn.example.com/slow-3.mp3", plan.mediaUrl)
            assertEquals(MediaKind.AUDIO, plan.kind)
            assertEquals(0L, plan.startAtSeconds)
            assertEquals("Slow Mornings", plan.showTitle)
            assertNull(plan.signInHost)
            val session = plan.session
            session.started(0)
            advance(3)
            session.paused(3)
            session.started(3)
            session.settled()
            assertEquals(listOf("opened"), events(three.id).filter { it.type == "opened" }.map { it.type })
            assertEquals(showId, events(three.id).first().itemId)
            assertFalse(row(three.id).isNew)
            assertEquals(
                0,
                t.core.shows
                    .show(showId)!!
                    .newCount,
            )
            assertEquals(
                three.id,
                t.core.listening.nowPlaying.value
                    ?.episodeId,
            )
        }

    @Test
    fun progressIsSavedEveryTenSecondsAndTheEpisodeIsInProgressAfterTen() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            advance(5)
            session.position(5, null)
            session.settled()
            assertEquals("unplayed", row(id).state.raw)
            assertEquals(0L, row(id).progressSeconds)
            advance(6)
            session.position(11, null)
            session.settled()
            assertEquals("in_progress", row(id).state.raw)
            assertEquals(11L, row(id).progressSeconds)
        }

    /** Feature 002 FR-020: a Library filtered by status hears that the show was started, and only that. */
    @Test
    fun startingAnEpisodeTellsTheLibraryOnceNotWithEverySave() =
        runTest {
            setUp(backgroundScope)
            val session = stream(episode("Episode 2").id).session
            session.started(0)
            session.settled()
            var changes = 0
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                t.core.libraryFeed.changes
                    .collect { changes++ }
            }
            testScheduler.runCurrent()
            advance(11)
            session.position(11, null)
            session.settled()
            testScheduler.runCurrent()
            assertEquals(1, changes)
            advance(11)
            session.position(22, null)
            session.settled()
            testScheduler.runCurrent()
            assertEquals(1, changes)
        }

    @Test
    fun resumingStartsFiveSecondsBackNeverBelowZero() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val first = stream(id).session
            first.started(0)
            advance(100)
            first.paused(100)
            first.settled()
            assertEquals(100L, row(id).progressSeconds, "saved at pause")
            assertEquals(95L, stream(id).startAtSeconds)
            val second = t.core.listening.play(id) as PlayPlan.Stream
            second.session.started(95)
            second.session.paused(3)
            second.session.settled()
            assertEquals(0L, stream(id).startAtSeconds)
        }

    @Test
    fun theEndFinishesAndResetsProgress() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            advance(30)
            session.position(2_690, 2_700)
            session.ended()
            session.settled()
            assertEquals("finished", row(id).state.raw)
            assertEquals(0L, row(id).progressSeconds)
            assertEquals(1, events(id).count { it.type == "finished" })
            assertEquals(0L, stream(id).startAtSeconds)
        }

    @Test
    fun stoppingNearTheEndFinishes() =
        runTest {
            setUp(backgroundScope)
            val short = episode("Episode 2").id // 45 minutes: the last 2 % (54 s) counts.
            val s1 = stream(short).session
            s1.started(0)
            advance(20)
            s1.stopped(2_650)
            s1.settled()
            assertEquals("finished", row(short).state.raw)

            val other = episode("Episode 1").id // 2,730 s.
            val s2 = stream(other).session
            s2.started(0)
            advance(20)
            s2.stopped(2_600)
            s2.settled()
            assertEquals("in_progress", row(other).state.raw, "130 s from the end isn't the end")
            assertEquals(2_600L, row(other).progressSeconds)
        }

    @Test
    fun aShortEpisodeFinishesInItsLastFifteenSeconds() {
        assertTrue(ListeningRules.isAtEnd(positionSeconds = 290, durationSeconds = 300))
        assertFalse(ListeningRules.isAtEnd(positionSeconds = 280, durationSeconds = 300))
        assertTrue(ListeningRules.isAtEnd(positionSeconds = 3_540, durationSeconds = 3_600), "last 2 % of an hour")
        assertFalse(ListeningRules.isAtEnd(positionSeconds = 3_500, durationSeconds = 3_600))
        assertFalse(ListeningRules.isAtEnd(positionSeconds = 100, durationSeconds = null))
    }

    @Test
    fun listeningTimeIsMeasuredInWallTime() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            advance(30)
            session.paused(45) // At 1.5×: 45 s of audio, 30 s of the user's time.
            session.started(45)
            advance(1)
            session.paused(46) // 1 s: too short to record.
            session.settled()
            val spent = events(id).filter { it.type == "time_spent" }
            assertEquals(listOf(30L), spent.map { it.durationSeconds })
            assertFalse(spent.single().isEstimated)
        }

    @Test
    fun thePlayersLengthReplacesTheFeeds() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            session.position(1, 2_712)
            session.settled()
            assertEquals(2_712L, row(id).durationSeconds)
        }

    @Test
    fun startingAnotherEpisodeClosesTheFirstAndSavesIt() =
        runTest {
            setUp(backgroundScope)
            val a = episode("Episode 2").id
            val b = episode("Episode 1").id
            val first = stream(a).session
            first.started(0)
            advance(20)
            first.position(20, null)
            stream(b).session.started(0)
            first.position(500, null) // Late fact from the closed session: ignored.
            first.settled()
            assertEquals(20L, row(a).progressSeconds)
            assertEquals(
                b,
                t.core.listening.nowPlaying.value
                    ?.episodeId,
            )
            assertEquals(listOf(20L), events(a).filter { it.type == "time_spent" }.map { it.durationSeconds })
        }

    @Test
    fun episodesWithoutAPlayableFileSaySo() =
        runTest {
            setUp(backgroundScope)
            val noFile = assertIs<PlayPlan.NotPlayable>(t.core.listening.play(episode("Bonus").id))
            assertEquals(NotPlayableReason.NO_FILE, noFile.reason)
            assertEquals("https://slow.example.com/bonus", noFile.webUrl)
            val pdf = assertIs<PlayPlan.NotPlayable>(t.core.listening.play(episode("An item").id))
            assertEquals(NotPlayableReason.UNSUPPORTED, pdf.reason)
            assertEquals(NotPlayableReason.NOT_FOUND, (t.core.listening.play("missing") as PlayPlan.NotPlayable).reason)
        }

    @Test
    fun markingFinishedFromThePlayer() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            advance(12)
            session.markFinished()
            session.settled()
            assertEquals("finished", row(id).state.raw)
            assertEquals(0L, row(id).progressSeconds)
            assertNull(t.core.listening.nowPlaying.value)
        }

    /** US1 review: the 10 s rule counts the whole session, across pauses. */
    @Test
    fun playingInShortBurstsStillCountsTowardsInProgress() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            advance(8)
            session.paused(8)
            session.started(8)
            advance(8)
            session.paused(16)
            session.settled()
            assertEquals("in_progress", row(id).state.raw)
            assertEquals(16L, row(id).progressSeconds)
        }

    /** US1 review: replaying a finished episode keeps its place again (FR-043). */
    @Test
    fun replayingAFinishedEpisodeKeepsItsPlace() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            t.core.shows.setEpisodeFinished(id, finished = true)
            val session = stream(id).session
            session.started(0)
            advance(20)
            session.stopped(20)
            session.settled()
            assertEquals("in_progress", row(id).state.raw)
            assertEquals(20L, row(id).progressSeconds)
        }

    /** US1 review: "Mark as finished" in the list isn't undone by the playing session. */
    @Test
    fun markingThePlayingEpisodeFinishedFromTheListSticks() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            session.started(0)
            advance(15)
            session.position(15, null)
            t.core.shows.setEpisodeFinished(id, finished = true)
            advance(15)
            session.position(30, null)
            session.paused(30)
            session.settled()
            assertEquals("finished", row(id).state.raw)
            assertEquals(0L, row(id).progressSeconds)
            assertNull(t.core.listening.nowPlaying.value)
        }

    /** US1 review: an episode removed by a check while playing gets nothing written, and nothing crashes. */
    @Test
    fun anEpisodeRemovedWhilePlayingIsLeftAlone() =
        runTest {
            setUp(backgroundScope)
            val id = episode("Episode 2").id
            val session = stream(id).session
            // The feed drops the episode, still unplayed, and a check removes it (research R7).
            val without =
                testResource("feeds/cases/rss-podcast.xml")
                    .decodeToString()
                    .replace(Regex("<item>\\s*<title>Episode 2</title>[\\s\\S]*?</item>"), "")
            t.responses[url] = { ShowsTestSupport.body(url, without.encodeToByteArray()) }
            t.nextOutcome() // the follow's own check
            t.core.feedChecks.refresh(showId)
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertTrue(
                t.core.shows
                    .episodes(showId)
                    .episodes
                    .none { it.id == id },
                "the check removed it",
            )
            session.started(0)
            advance(15)
            session.paused(15)
            session.settled()
            assertTrue(events(id).isEmpty())
            assertNull(t.core.listening.nowPlaying.value)
        }
}
