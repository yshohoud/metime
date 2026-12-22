package app.metime.core.open

import app.metime.core.StartupState
import app.metime.core.fakes.exported
import app.metime.core.fakes.watch
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.UndoResult
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T006 (FR-004, FR-042, SC-007, research R6): what a viewing session writes. Time spent is the time
 * the viewer was on screen with the app in the foreground, always marked as estimated (research R11).
 */
class ViewingSessionTest {
    private val t = OpenTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    private suspend fun open(id: String): ViewingSession = t.openShown(id)

    @Test
    fun closingRecordsTheVisibleTimeAsEstimatedTimeSpent() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("5s")
            session.close()
            val spent = t.events(id).last()
            assertEquals("time_spent", spent.type)
            assertEquals(5, spent.durationSeconds)
            assertTrue(spent.isEstimated)
        }

    @Test
    fun timeInTheBackgroundDoesntCount() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("4s")
            session.hidden()
            t.advance("10m")
            session.shown()
            t.advance("3s")
            session.close()
            assertEquals(7, t.events(id).last().durationSeconds)
        }

    @Test
    fun shortOpeningsRecordOnlyOpened() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("1s")
            session.close()
            assertEquals(listOf("opened"), t.eventTypes(id))
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun tenSecondsOnScreenPutsAPageInProgress() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("9s")
            session.hidden()
            assertEquals(ItemState.Unplayed, t.row(id).state, "under 10 s")
            session.shown()
            t.advance("1s")
            session.hidden()
            assertEquals(ItemState.InProgress, t.row(id).state, "reached at hide")
            session.close()
            assertEquals(ItemState.InProgress, t.row(id).state)
        }

    @Test
    fun tenSecondsAreCountedWithinOneOpeningOnly() =
        runTest {
            t.start()
            val id = t.add()
            repeat(3) {
                val session = open(id)
                t.advance("6s")
                session.close()
            }
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun openingNeverChangesAFinishedItem() =
        runTest {
            t.start()
            val id = t.add()
            assertEquals(ChangeResult.Changed, t.core.items.markFinished(id))
            t.advance("1s")
            val session = open(id)
            t.advance("30s")
            session.close()
            assertEquals(ItemState.Finished, t.row(id).state)
            assertEquals(listOf("finished", "opened", "time_spent"), t.eventTypes(id))
        }

    @Test
    fun nothingIsWrittenAfterClose() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("3s")
            session.close()
            t.advance("20s")
            session.shown()
            session.hidden()
            session.close()
            assertEquals(listOf("opened", "time_spent"), t.eventTypes(id))
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun anItemDeletedWhileOpenGetsNothingMore() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("30s")
            t.core.items.delete(id)
            session.close()
            assertEquals(listOf("opened"), t.eventTypes(id))
            assertEquals(UndoResult.Restored, t.core.items.undoDelete(id))
            assertEquals(ItemState.Unplayed, t.row(id).state, "brought back as it was")
            assertEquals(listOf("opened"), t.eventTypes(id))
        }

    @Test
    fun theAppAddressIsTheItemsAddress() =
        runTest {
            t.start()
            val id = t.add("https://www.instagram.com/p/Cabc123/", source = "instagram")
            assertEquals("https://www.instagram.com/p/Cabc123/", open(id).appAddress())
            val web = t.add("https://example.com/b")
            assertNull(open(web).appAddress(), "no app for a plain web page")
        }

    @Test
    fun aVideoOpenedInTheBrowserDoesntBecomeInProgress() =
        runTest {
            t.start()
            val id = t.add("https://www.tiktok.com/@a/video/1", source = "tiktok", kind = ItemKind.Video)
            val session = open(id)
            t.advance("30s")
            session.close()
            assertEquals(ItemState.Unplayed, t.row(id).state, "videos start from playback progress only (FR-042)")
            assertEquals(30, t.events(id).last().durationSeconds)
        }

    @Test
    fun aSessionWhoseViewerNeverAppearedCountsOnlyFromWhenItShows() =
        runTest {
            t.start()
            val id = t.add()
            assertIs<OpenResult.Opened>(t.core.opener.open(id)) // The caller lost the result.
            t.advance("1h")
            val session = assertIs<OpenResult.Reopened>(t.core.opener.open(id)).session
            session.shown()
            t.advance("5s")
            session.close()
            assertEquals(5, t.events(id).last().durationSeconds)
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun aCancelledCallerStillClosesTheSession() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("3s")
            // A viewer closes its session in `finally`, often while its coroutine is being cancelled.
            val viewer =
                launch {
                    try {
                        awaitCancellation()
                    } finally {
                        session.close()
                    }
                }
            testScheduler.runCurrent()
            viewer.cancelAndJoin()
            assertIs<OpenResult.Opened>(t.core.opener.open(id), "closed, so the next tap opens afresh")
        }

    @Test
    fun aSessionHeldAfterTheCoreClosesWritesNothing() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("30s")
            t.core.shutdown()
            session.hidden()
            session.close()
            assertEquals(StartupState.Ready, t.core.start())
            assertEquals(listOf("opened"), t.eventTypes(id))
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun aFailedWriteOnCloseStillClosesTheSession() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("30s")
            t.failures.failWhen = { "engagement_event" in it || "content_item" in it }
            session.close()
            t.failures.failWhen = null
            assertEquals(listOf("opened"), t.eventTypes(id))
            assertIs<OpenResult.Opened>(t.core.opener.open(id))
        }

    @Test
    fun aFailedTimeSpentWriteStillClosesAndStartsThePage() =
        runTest {
            t.start()
            val id = t.add()
            val session = open(id)
            t.advance("30s")
            t.failures.failWhen = { it.trimStart().startsWith("INSERT") && "engagement_event" in it }
            session.close()
            t.failures.failWhen = null
            assertEquals(listOf("opened"), t.eventTypes(id), "no time spent recorded")
            assertEquals(ItemState.InProgress, t.row(id).state, "the state change is written on its own")
            assertIs<OpenResult.Opened>(t.core.opener.open(id))
        }

    /** A YouTube video, watched earlier up to [progress] (so in progress) when that is above zero, now open. */
    private suspend fun openVideo(
        progress: Long = 0,
        duration: Long? = 300,
    ): Pair<String, ViewingSession> {
        val id = t.add("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "youtube", ItemKind.Video, duration)
        if (progress > 0) t.core.watch(id, progress)
        return id to open(id)
    }

    private suspend fun ViewingSession.say(json: String) = playerMessage(json)

    @Test
    fun aVideoOpensInThePlayerAtItsSavedPlace() =
        runTest {
            t.start()
            val (_, session) = openVideo(90)
            assertEquals(90, assertIs<ViewerPlan.Embedded>(session.plan).startAtSeconds)
        }

    @Test
    fun progressIsSavedEveryTenSecondsAndOnPauseHideAndClose() =
        runTest {
            t.start()
            val (id, session) = openVideo()
            session.say("""{"type":"ready","duration":300}""")
            session.say("""{"type":"playing","position":0}""")
            t.advance("4s")
            session.say("""{"type":"position","position":4,"duration":300}""")
            assertEquals(0, t.row(id).progressSeconds, "not yet: under 10 s since the last save")
            t.advance("8s")
            session.say("""{"type":"position","position":12,"duration":300}""")
            assertEquals(12, t.row(id).progressSeconds)
            assertEquals(ItemState.InProgress, t.row(id).state, "in progress from the first saved progress")
            session.say("""{"type":"paused","position":15}""")
            assertEquals(15, t.row(id).progressSeconds, "pause saves at once")
            session.say("""{"type":"position","position":17,"duration":300}""")
            session.hidden()
            assertEquals(17, t.row(id).progressSeconds, "hiding saves at once")
            session.shown()
            session.say("""{"type":"position","position":19,"duration":300}""")
            session.close()
            assertEquals(19, t.row(id).progressSeconds, "closing saves")
            assertTrue("youtube.playerDataAt" in t.row(id).metadata, "when the player last reported (R11)")
        }

    @Test
    fun playingToTheEndFinishesAndReplayingStartsOver() =
        runTest {
            t.start()
            val (id, session) = openVideo(200)
            assertEquals(ViewerUpdate.Finished, session.playerMessage("""{"type":"ended"}"""))
            assertEquals(ItemState.Finished, t.row(id).state)
            assertTrue(
                "finished" in
                    t.core
                        .exported()
                        .eventsInAnyOrder(id)
                        .map { it.type },
            )
            session.close()

            val replay = open(id)
            assertEquals(0, assertIs<ViewerPlan.Embedded>(replay.plan).startAtSeconds)
            replay.say("""{"type":"playing","position":0}""")
            t.advance("12s")
            replay.say("""{"type":"position","position":12,"duration":300}""")
            assertEquals(ItemState.InProgress, t.row(id).state, "a replay is in progress again")
            assertEquals(12, t.row(id).progressSeconds)
        }

    @Test
    fun aLiveStreamKeepsNoPlace() =
        runTest {
            t.start()
            val (id, session) = openVideo(duration = null)
            session.say("""{"type":"ready","duration":0}""")
            session.say("""{"type":"playing","position":5000}""")
            t.advance("2s")
            session.say("""{"type":"position","position":5002,"duration":5002}""")
            t.advance("2s")
            session.say("""{"type":"position","position":5004,"duration":5004}""") // A growing length: live.
            t.advance("20s")
            session.say("""{"type":"paused","position":5024}""")
            session.close()
            assertEquals(0, t.row(id).progressSeconds)
            assertEquals(ItemState.Unplayed, t.row(id).state)
        }

    @Test
    fun theReportedLengthCorrectsTheSavedOneAndCapsThePlace() =
        runTest {
            t.start()
            val (id, session) = openVideo(250, duration = 300)
            session.say("""{"type":"ready","duration":200}""")
            assertEquals(300, t.row(id).durationSeconds, "not from ready: it may not be known yet")
            session.say("""{"type":"position","position":190,"duration":200}""")
            session.say("""{"type":"position","position":192,"duration":200}""")
            assertEquals(200, t.row(id).durationSeconds, "confirmed by two reports")
            assertEquals(200, t.row(id).progressSeconds, "never past the end")
        }

    @Test
    fun timeSpentIsTheTimeOnScreenNeverThePlayersPlayTime() =
        runTest {
            t.start()
            val (id, session) = openVideo()
            session.say("""{"type":"playing","position":0}""")
            t.advance("30s")
            session.say("""{"type":"position","position":3,"duration":300}""")
            session.close()
            val spent = t.events(id).last { it.type == "time_spent" }
            assertEquals(30, spent.durationSeconds)
            assertTrue(spent.isEstimated)
        }

    @Test
    fun cantPlayHereSaysWhyWithTheFallbacks() =
        runTest {
            t.start()
            val (id, session) = openVideo()
            val update = session.playerMessage("""{"type":"error","kind":"not_embeddable"}""")
            assertEquals(
                ViewerUpdate.CantShow(
                    PlayerErrorKind.NOT_EMBEDDABLE,
                    listOf(Fallback.OPEN_IN_APP, Fallback.OPEN_IN_BROWSER),
                ),
                update,
            )
            assertEquals(ItemState.Unplayed, t.row(id).state, "nothing changes")
            assertEquals(ViewerUpdate.None, session.playerMessage("garbage"))
        }

    @Test
    fun openInYouTubeStartsWhereTheVideoIs() =
        runTest {
            t.start()
            val (_, session) = openVideo()
            session.say("""{"type":"position","position":95.6,"duration":300}""")
            assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=95", session.appAddress())
        }

    /** Review (FR-055, FR-025): before the player reports, the app opens at the saved place. */
    @Test
    fun openInYouTubeBeforeThePlayerReportsStartsAtTheSavedPlace() =
        runTest {
            t.start()
            val (_, session) = openVideo(90)
            assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=90", session.appAddress())
        }

    @Test
    fun playingToTheEndThenClosingStaysFinished() =
        runTest {
            t.start()
            val (id, session) = openVideo(200)
            session.say("""{"type":"playing","position":200}""")
            t.advance("12s")
            session.say("""{"type":"position","position":298,"duration":300}""")
            session.say("""{"type":"ended"}""")
            session.hidden()
            session.close()
            assertEquals(ItemState.Finished, t.row(id).state, "a later save never undoes the end (batch 3 review)")
            assertEquals(300, t.row(id).progressSeconds)
        }

    @Test
    fun markedFinishedInTheViewerStaysFinishedUnlessPlayedAgain() =
        runTest {
            t.start()
            val (id, session) = openVideo()
            session.say("""{"type":"playing","position":120}""")
            // A moment later, so the history's order shows (the export orders events by when they happened).
            t.advance("1s")
            assertEquals(ChangeResult.Changed, session.markFinished())
            t.advance("12s")
            session.say("""{"type":"position","position":132,"duration":300}""")
            session.close()
            assertEquals(ItemState.Finished, t.row(id).state)
            assertEquals(listOf("opened", "finished", "time_spent"), t.eventTypes(id))
        }

    @Test
    fun aSpotifyEpisodeKeepsItsPlaceButNoListeningRecord() =
        runTest {
            t.start()
            val id =
                t.add(
                    "https://open.spotify.com/episode/4rOoJ6Egrf8K2IrywzwOMk",
                    "spotify",
                    ItemKind.PodcastEpisode,
                    1_800,
                )
            val session = open(id)
            session.say("""{"type":"playing","position":0}""")
            t.advance("12s")
            session.say("""{"type":"position","position":12,"duration":1800}""")
            session.say("""{"type":"paused","position":14}""")
            session.close()
            assertEquals(ItemState.InProgress, t.row(id).state, "resumable (tester's choice, 2026-12-02)")
            assertEquals(14, t.row(id).progressSeconds)
            assertEquals(
                emptyList(),
                t.eventTypes(id),
                "no opened, time spent or finished (Spotify Developer Policy III.13)",
            )
            val again = open(id)
            again.say("""{"type":"ended"}""")
            assertEquals(ChangeResult.Unchanged, again.markFinished())
            again.close()
            assertEquals(ItemState.Finished, t.row(id).state)
            assertEquals(ChangeResult.Changed, t.core.items.markNotFinished(id))
            assertEquals(ChangeResult.Changed, t.core.items.markFinished(id))
            assertEquals(emptyList(), t.eventTypes(id), "not from the card menu either")
        }

    @Test
    fun bufferingAfterMarkingFinishedIsntAReplay() =
        runTest {
            t.start()
            val (id, session) = openVideo()
            session.say("""{"type":"playing","position":120}""")
            assertEquals(ChangeResult.Changed, session.markFinished())
            // The video keeps playing; YouTube reports "playing" again after each buffering pause.
            session.say("""{"type":"playing","position":125}""")
            t.advance("12s")
            session.say("""{"type":"position","position":137,"duration":300}""")
            session.close()
            assertEquals(ItemState.Finished, t.row(id).state, "tester's report: finished was undone")
        }

    @Test
    fun pausingAndPlayingAfterMarkingFinishedIsAReplay() =
        runTest {
            t.start()
            val (id, session) = openVideo()
            session.say("""{"type":"playing","position":120}""")
            session.markFinished()
            session.say("""{"type":"paused","position":121}""")
            session.say("""{"type":"playing","position":0}""")
            t.advance("12s")
            session.say("""{"type":"position","position":12,"duration":300}""")
            session.close()
            assertEquals(ItemState.InProgress, t.row(id).state)
        }

    @Test
    fun aLengthUnknownAtReadyIsLearnedFromThePlayersReports() =
        runTest {
            t.start()
            val (id, session) = openVideo(duration = null)
            assertEquals(ViewerUpdate.Ready, session.playerMessage("""{"type":"ready","duration":0}"""))
            session.say("""{"type":"playing","position":0}""")
            t.advance("6s")
            session.say("""{"type":"position","position":6,"duration":300}""")
            t.advance("6s")
            session.say("""{"type":"position","position":12,"duration":300}""")
            session.close()
            assertEquals(12, t.row(id).progressSeconds, "not mistaken for a live stream")
            assertEquals(300, t.row(id).durationSeconds)
        }

    @Test
    fun tryingAgainReloadsWhereThePlayerWas() =
        runTest {
            t.start()
            val (_, session) = openVideo(duration = 3_600)
            session.say("""{"type":"position","position":720,"duration":3600}""")
            val page = session.reloadPage()!!
            assertTrue("start: 720" in page.html)
        }

    @Test
    fun aPostThatLoadsLateClearsTheTimeoutMessage() =
        runTest {
            t.start()
            val id = t.add("https://www.facebook.com/someone/posts/pfbid0abc", "facebook", ItemKind.Link)
            val session = open(id)
            assertIs<ViewerUpdate.CantShow>(session.playerMessage("""{"type":"error","kind":"unavailable"}"""))
            assertEquals(
                ViewerUpdate.Ready,
                session.playerMessage("""{"type":"ready"}"""),
                "the viewer clears the message",
            )
        }

    /** Review (FR-033, US3): a Facebook video reports no playback, so ten seconds on screen start it. */
    @Test
    fun tenSecondsOnAFacebookVideoPutItInProgress() =
        runTest {
            t.start()
            val id = t.add("https://www.facebook.com/reel/10159620122116019/", "facebook", ItemKind.Video)
            val session = open(id)
            t.advance("10s")
            session.close()
            assertEquals(ItemState.InProgress, t.row(id).state)
        }
}
