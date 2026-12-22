package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.feedItem
import app.metime.core.fakes.feedItemOrNull
import app.metime.core.fakes.testResource
import app.metime.core.feed.DeleteResult
import app.metime.core.feed.UndoResult
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Visibility
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** T029: found details are kept with the item at once; failures leave it saved (FR-015, FR-015b, FR-016). */
class DetailsLookupServiceTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private suspend fun save(link: String): String {
        assertIs<StartupState.Ready>(core.start())
        return assertIs<CaptureOutcome.Saved>(core.capture.capture(SharePayload(text = link))).itemId
    }

    @Test
    fun aYoutubeLinkFillsInFromItsDetailsServiceAndQueuesThePicture() =
        runTest {
            val id = save("https://youtu.be/dQw4w9WgXcQ")
            val request = core.lookups.due().single()
            assertEquals(LookupStep.SOURCE_DETAILS, request.step)
            assertTrue(request.url.startsWith("https://www.youtube.com/oembed?"))

            val oembed =
                FetchResponse.Body(
                    request.url,
                    200,
                    "application/json",
                    testResource("lookup/youtube-oembed.json"),
                    false,
                )
            val progress = core.lookups.complete(request, oembed)
            assertIs<LookupResult.Found>(progress.result)
            assertNull(progress.next, "title and picture found: no more steps")

            val item = core.item(id)
            assertEquals("Rick Astley - Never Gonna Give You Up (Official Video) (4K Remaster)", item.title)
            assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", item.thumbnailUrl)
            assertTrue("\"author\":\"Rick Astley\"" in core.details(id), core.details(id))
            assertEquals("https://youtu.be/dQw4w9WgXcQ", item.url, "the saved link never changes")
            // The details are done: only the picture is left to fetch.
            val picture = core.lookups.due().single()
            assertEquals(LookupStep.KEEP_PICTURE, picture.step)
            assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", picture.url)
        }

    @Test
    fun aStepThatFindsOnlyPartOfTheDetailsLeadsToTheNext() =
        runTest {
            val id = save("https://x.com/jack/status/20")
            val first = core.lookups.due().single()
            assertEquals(LookupStep.SOURCE_DETAILS, first.step)
            val syndication =
                FetchResponse.Body(
                    first.url,
                    200,
                    "application/json",
                    testResource("lookup/x-syndication.json"),
                    false,
                )
            val progress = core.lookups.complete(first, syndication)
            val next = assertNotNull(progress.next, "no picture yet: try the next place")
            assertEquals(LookupStep.OWN_PAGE, next.step)
            assertEquals("just setting up my twttr", core.item(id).title, "what's found is kept at once")

            val page = ok("""<meta property="og:image" content="https://pbs.twimg.com/a.jpg">""", finalUrl = next.url)
            assertNull(core.lookups.complete(next, page).next)
            assertEquals("just setting up my twttr", core.item(id).title, "a later step only fills what's missing")
            assertEquals("https://pbs.twimg.com/a.jpg", core.item(id).thumbnailUrl)
            assertEquals(emptyList(), core.waitingLookups(platform.clock).detailsFor(id), "the details are done")
        }

    @Test
    fun anArticleBecomesAnArticle() =
        runTest {
            val id = save("https://journal.example/2026/mornings")
            val request = core.lookups.due().single()
            core.lookups.complete(
                request,
                ok(testResource("lookup/article.html").decodeToString(), finalUrl = request.url),
            )
            assertEquals(ItemKind.Article.raw, core.item(id).kind)
            assertTrue("\"word_count\":1840" in core.details(id), core.details(id))
        }

    @Test
    fun aFailedAttemptIsRetriedLaterAndTheItemStaysSaved() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            val progress = core.lookups.complete(request, FetchResponse.Failure(FetchFailure.TIMEOUT))
            assertIs<LookupResult.Retry>(progress.result)
            assertNull(progress.next)
            val nextAttemptAt = assertNotNull(core.lookups.nextDueAt())
            assertTrue(nextAttemptAt > platform.clock.current.toEpochMilliseconds())
            assertTrue(core.lookups.due().isEmpty(), "not due again yet")
            assertNotNull(core.feedItemOrNull(id), "the item stays saved")
            platform.clock.current = Instant.fromEpochMilliseconds(nextAttemptAt)
            val retry = core.lookups.due().single()
            assertEquals(id, retry.itemId)
            assertNotEquals(LookupStep.KEEP_PICTURE, retry.step, "its details are still to find")
            assertEquals(2, retry.attempt, "the failed attempt counted")
        }

    @Test
    fun contentThatsGoneEndsTheLookup() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            assertIs<LookupResult.Gone>(core.lookups.complete(request, status(404)).result)
            assertNull(core.lookups.nextDueAt(), "nothing left to look up")
            assertNotNull(core.feedItemOrNull(id), "the item stays saved")
            assertFalse(core.detailsStillPending(id), "it ended: Undo after a delete doesn't look it up again")
        }

    @Test
    fun aPageWithNothingUsableEndsTheLookup() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            assertIs<LookupResult.NothingUsable>(core.lookups.complete(request, ok("<html></html>")).result)
            assertNull(core.lookups.nextDueAt(), "the lookup ended")
            assertFalse(core.detailsStillPending(id), "not pending: Undo after a delete doesn't look it up again")
        }

    @Test
    fun aLookupForADeletedItemIsDiscarded() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            val before = core.item(id)
            assertEquals(DeleteResult.Deleted, core.items.delete(id))
            core.lookups.complete(request, ok("<title>New title</title>"))
            // Undo brings it back exactly as it was when deleted: nothing the lookup found was kept.
            assertEquals(UndoResult.Restored, core.items.undoDelete(id))
            assertEquals(before.title, core.item(id).title)
        }

    @Test
    fun theSystemPreviewIsAskedOnlyWhereThereIsOne() =
        runTest {
            val iosPlatform = TestPlatformServices(hasSystemLinkPreview = true)
            val ios = AppCore(iosPlatform.services)
            try {
                assertIs<StartupState.Ready>(ios.start())
                ios.capture.capture(SharePayload(text = "https://example.com/a"))
                assertEquals(
                    LookupStep.SYSTEM_LINK_PREVIEW,
                    ios.lookups
                        .due()
                        .single()
                        .step,
                )
            } finally {
                ios.close()
            }
            save("https://example.com/b")
            assertEquals(
                LookupStep.OWN_PAGE,
                core.lookups
                    .due()
                    .single()
                    .step,
            )
        }

    // Feature 003 batch 2 review.

    /** H4: a redirect to a login or consent page never changes what the item is. */
    @Test
    fun aRedirectToALoginPageDoesntChangeTheItemsIdentity() =
        runTest {
            val id = save("https://www.instagram.com/p/ABC/")
            var request: LookupRequest? = core.lookups.due().single()
            while (request != null) {
                val response =
                    if (request.step == LookupStep.OWN_PAGE) {
                        ok(
                            "<title>Instagram</title>",
                            finalUrl = "https://www.instagram.com/accounts/login/?next=%2Fp%2FABC%2F",
                        )
                    } else {
                        ok("<html></html>", finalUrl = request.url)
                    }
                request = core.lookups.complete(request, response).next
            }
            // Still the post it was: sharing it again finds it.
            val again =
                assertIs<CaptureOutcome.AlreadySaved>(
                    core.capture.capture(SharePayload(text = "https://www.instagram.com/p/ABC/")),
                )
            assertEquals(id, again.itemId)
        }

    /** H4: a short link takes the identity of where it leads. */
    @Test
    fun aShortLinkTakesTheIdentityOfWhereItLeads() =
        runTest {
            val id = save("https://vm.tiktok.com/ZMabc/")
            val request = core.lookups.due().single()
            core.lookups.complete(request, ok("<title>v</title>", finalUrl = "https://www.tiktok.com/@a/video/123"))
            // It is now the video it leads to: sharing that video's full link finds it.
            val again =
                assertIs<CaptureOutcome.AlreadySaved>(
                    core.capture.capture(SharePayload(text = "https://www.tiktok.com/@a/video/123")),
                )
            assertEquals(id, again.itemId)
        }

    /** M2: a source's details service saying 404 falls through to the next step. */
    @Test
    fun aMissingSourceAnswerFallsThroughToTheNextStep() =
        runTest {
            val id = save("https://x.com/jack/status/20")
            val first = core.lookups.due().single()
            val progress = core.lookups.complete(first, status(404))
            assertEquals(LookupStep.OWN_PAGE, progress.next?.step)
            assertEquals(1, core.waitingLookups(platform.clock).detailsFor(id).size, "the lookup goes on")
            assertTrue(core.detailsStillPending(id), "still pending: Undo after a delete looks it up again")
        }

    /** M3: a login page's title never replaces the shared title for sites that hide their pages. */
    @Test
    fun aLoginPagesTitleDoesntReplaceTheSharedTitle() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val id =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(
                        SharePayload(
                            text = "https://www.facebook.com/somepage/posts/1",
                            subject = "Our trip to Lisbon",
                        ),
                    ),
                ).itemId
            var request: LookupRequest? = core.lookups.due().single()
            while (request !=
                null
            ) {
                request =
                    core.lookups.complete(request, ok("<title>Facebook</title>", finalUrl = request.url)).next
            }
            assertEquals("Our trip to Lisbon", core.item(id).title)
        }

    /** Review: Facebook's login page at the post's own address never replaces the shared title. */
    @Test
    fun aFacebookLoginPageAtThePostsAddressDoesntReplaceTheSharedTitle() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val id =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(
                        SharePayload(
                            text = "https://www.facebook.com/somepage/posts/1",
                            subject = "Our trip to Lisbon",
                        ),
                    ),
                ).itemId
            val login =
                app.metime.core.fakes
                    .testResource("lookup/facebook-login-page.html")
                    .decodeToString()
            var request: LookupRequest? = core.lookups.due().single()
            while (request != null) {
                val body =
                    if (request.step ==
                        LookupStep.OWN_PAGE
                    ) {
                        login
                    } else {
                        "<title>Facebook - log in or sign up</title>"
                    }
                request = core.lookups.complete(request, ok(body, finalUrl = request.url)).next
            }
            assertEquals("Our trip to Lisbon", core.item(id).title)
        }

    /** A text-only Facebook group post: the embed can't show it, its own page names it. */
    @Test
    fun aFacebookGroupPostIsNamedFromItsOwnPage() =
        runTest {
            val id = save("https://www.facebook.com/groups/examplebookclub/posts/1000000000000001")
            var request: LookupRequest? = core.lookups.due().single()
            while (request != null) {
                val response =
                    if (request.step == LookupStep.OWN_PAGE) {
                        ok(
                            app.metime.core.fakes
                                .testResource("lookup/facebook-group-post-page.html")
                                .decodeToString(),
                            finalUrl = request.url,
                        )
                    } else {
                        ok(testText("lookup/facebook-embed.html"), finalUrl = request.url)
                    }
                request = core.lookups.complete(request, response).next
            }
            assertEquals("Starting a reading habit again", core.item(id).title)
            assertEquals(Visibility.Public.raw, core.item(id).visibility, "its page shows it signed out")
            assertEquals(false, core.item(id).embeddable, "Facebook's player can't show it")
        }

    /** A public reel the player refuses ("content owned by someone else"): public, not embeddable. */
    @Test
    fun aFacebookReelThePlayerRefusesIsRecordedAsPublicButNotEmbeddable() =
        runTest {
            val id = save("https://www.facebook.com/reel/1000000000000001/")
            runFacebookLookup(
                embed = testText("lookup/facebook-reel-not-embeddable.html"),
                page = """<meta property="og:title" content="12K views · A morning run | Facebook">""",
            )
            assertEquals(Visibility.Public.raw, core.item(id).visibility)
            assertEquals(false, core.item(id).embeddable)
            assertEquals("12K views · A morning run", core.item(id).title)
        }

    /** A post only signed-in people can see: Facebook's page asks a signed-out visitor to log in. */
    @Test
    fun aFacebookPostBehindALoginIsRecordedAsPrivate() =
        runTest {
            val id = save("https://www.facebook.com/somepage/posts/1")
            runFacebookLookup(
                embed = testText("lookup/facebook-embed.html"),
                page = testText("lookup/facebook-login-page.html"),
            )
            assertEquals(Visibility.Private.raw, core.item(id).visibility)
            assertEquals(false, core.item(id).embeddable)
            assertEquals(emptyList(), core.waitingLookups(platform.clock).detailsFor(id), "the lookup ended")
        }

    /** The player showed it signed out: embeddable, and so public, without asking for its page. */
    @Test
    fun aFacebookVideoThePlayerShowsIsEmbeddableAndPublic() =
        runTest {
            val id = save("https://www.facebook.com/watch/?v=1000000000000001")
            val steps = runFacebookLookup(embed = testText("lookup/facebook-video-captioned-embed.html"), page = "")
            assertEquals(Visibility.Public.raw, core.item(id).visibility)
            assertEquals(true, core.item(id).embeddable)
            assertTrue(LookupStep.SOURCE_DETAILS in steps)
        }

    /** Not knowing isn't a finding: a failed embed fetch still lets a later attempt try again. */
    @Test
    fun aFacebookLookupThatOnlyLearnsItsNotEmbeddableIsRetriedWhenThePageFails() =
        runTest {
            val id = save("https://www.facebook.com/somepage/posts/1")
            var request: LookupRequest? = core.lookups.due().single()
            while (request != null) {
                val response =
                    if (request.step == LookupStep.SOURCE_DETAILS) {
                        ok(testText("lookup/facebook-embed.html"), finalUrl = request.url)
                    } else {
                        FetchResponse.Failure(FetchFailure.NETWORK)
                    }
                request = core.lookups.complete(request, response).next
            }
            assertEquals(false, core.item(id).embeddable, "kept even so")
            assertEquals(
                1,
                core.waitingLookups(platform.clock).detailsFor(id).size,
                "the title is still to find: tried again later",
            )
        }

    /** Review M2: Facebook sends public pages' signed-out visitors to log in too; the player's proof wins. */
    @Test
    fun aLoginPageDoesntMakePrivateAVideoThePlayerShowed() =
        runTest {
            val id = save("https://www.facebook.com/reel/1000000000000001/")
            var request: LookupRequest? = core.lookups.due().single()
            while (request != null) {
                val response =
                    if (request.step == LookupStep.SOURCE_DETAILS) {
                        ok(
                            "<html><body><video src=\"https://video.example/v.mp4\"></video></body></html>",
                            finalUrl = request.url,
                        )
                    } else {
                        ok(
                            testText("lookup/facebook-login-page.html"),
                            finalUrl = "https://www.facebook.com/login/?next=x",
                        )
                    }
                request = core.lookups.complete(request, response).next
            }
            assertEquals(Visibility.Public.raw, core.item(id).visibility)
            assertEquals(true, core.item(id).embeddable)
        }

    /** Review M1: a picture from the system preview is still a finding when the page is gone. */
    @Test
    fun aSystemPreviewPictureAloneStillCountsWhenThePageIsGone() =
        runTest {
            val iosPlatform = TestPlatformServices(hasSystemLinkPreview = true)
            val ios = AppCore(iosPlatform.services)
            try {
                assertIs<StartupState.Ready>(ios.start())
                val id =
                    assertIs<CaptureOutcome.Saved>(
                        ios.capture.capture(SharePayload(text = "https://www.facebook.com/somepage/posts/1")),
                    ).itemId
                var request: LookupRequest? = ios.lookups.due().single()
                while (request != null) {
                    val response =
                        when (request.step) {
                            LookupStep.SYSTEM_LINK_PREVIEW ->
                                FetchResponse.SystemPreview("Facebook", "IMG-preview".encodeToByteArray())
                            LookupStep.OWN_PAGE ->
                                FetchResponse.Body(
                                    request.url,
                                    404,
                                    "text/html",
                                    ByteArray(0),
                                    false,
                                )
                            else -> ok("<title>Facebook</title>", finalUrl = request.url)
                        }
                    request = ios.lookups.complete(request, response).next
                }
                // The picture found counts: it's kept with the item, and the lookup ended.
                assertNotNull(ios.feedItem(id).keptPicturePath, "the preview's picture is kept")
                assertEquals(emptyList(), ios.waitingLookups(iosPlatform.clock).detailsFor(id))
                assertFalse(ios.detailsStillPending(id), "the lookup ended")
            } finally {
                ios.close()
            }
        }

    /** An item looked up again (a requeue) keeps what it found when the new attempt fails, and isn't left pending. */
    @Test
    fun anItemLookedUpAgainKeepsWhatItFoundWhenThatFails() =
        runTest {
            val id = save("https://www.facebook.com/somepage/posts/1")
            runFacebookLookup(embed = testText("lookup/facebook-reel-embed.html"), page = "")
            val found = core.item(id).title
            FacebookAccessRequeue(core.connection) { platform.clock.now().toEpochMilliseconds() }.let {
                // A one-time upgrade of rows an older version wrote: its done-marker is cleared, and
                // the item loses what that version didn't record (visibility, embedding, details).
                core.connection.database.libraryMetaQueries
                    .setValue(FacebookAccessRequeue.FACEBOOK_ACCESS_DONE_KEY, "")
                core.connection.driver.execute(
                    null,
                    "UPDATE content_item SET kind = 'link', thumbnail_url = NULL, duration_seconds = NULL, " +
                        "metadata = '{}', visibility = NULL, embeddable = NULL, updated_at = 1 WHERE id = ?",
                    1,
                ) { bindString(0, id) }
                assertEquals(1, it.runIfNeeded())
            }
            var request: LookupRequest? = core.lookups.due().single()
            while (request != null) {
                request =
                    core.lookups
                        .complete(
                            request,
                            FetchResponse.Body(request.url, 404, "text/html", ByteArray(0), false),
                        ).next
            }
            // What it found before stays, and the failed new attempt isn't retried.
            assertEquals(found, core.item(id).title)
            assertEquals(emptyList(), core.waitingLookups(platform.clock).detailsFor(id))
            assertFalse(core.detailsStillPending(id), "the lookup ended")
        }

    /** Runs a Facebook lookup with these bodies for the embed and the page; returns the steps asked. */
    private suspend fun runFacebookLookup(
        embed: String,
        page: String,
    ): List<LookupStep> {
        val steps = mutableListOf<LookupStep>()
        var request: LookupRequest? = core.lookups.due().single()
        while (request != null) {
            steps += request.step
            val body = if (request.step == LookupStep.SOURCE_DETAILS) embed else page
            request = core.lookups.complete(request, ok(body, finalUrl = request.url)).next
        }
        return steps
    }

    private fun testText(path: String) =
        app.metime.core.fakes
            .testResource(path)
            .decodeToString()

    /** M4: a lookup handed out is leased: not handed out again until it completes or the lease ends. */
    @Test
    fun aRunningLookupIsntHandedOutTwice() =
        runTest {
            val id = save("https://example.com/a")
            val handedOut = core.lookups.due().single()
            assertEquals(id, handedOut.itemId)
            assertEquals(1, handedOut.attempt)
            assertTrue(core.lookups.due().isEmpty(), "leased")
            platform.clock.advance(kotlin.time.Duration.parse("11m"))
            assertEquals(
                2,
                core.lookups
                    .due()
                    .single()
                    .attempt,
                "an attempt that never finished counts",
            )
        }

    /** Review: a truncated picture is never kept. */
    @Test
    fun aTruncatedPictureIsNotKept() =
        runTest {
            val id = save("https://example.com/a")
            core.lookups.complete(
                core.lookups.due().single(),
                ok("""<title>T</title><meta property="og:image" content="https://cdn.example/p.jpg">"""),
            )
            val picture = core.lookups.due().single()
            core.lookups.complete(
                picture,
                FetchResponse.Body(picture.url, 200, "image/jpeg", "IMG-partial".encodeToByteArray(), truncated = true),
            )
            assertTrue(!platform.services.fileSystem.exists(platform.locations.picturesDir / "$id.jpg"))
        }

    /** Re-review M2: being offline never uses up an attempt. */
    @Test
    fun offlineWakeUpsDontUseUpAttempts() =
        runTest {
            val id = save("https://example.com/a")
            repeat(8) {
                val request = core.lookups.due().single()
                assertEquals(id, request.itemId)
                assertEquals(1, request.attempt, "no attempt used up so far")
                core.lookups.skippedOffline(request)
            }
            assertEquals(
                1,
                core.lookups
                    .due()
                    .single()
                    .attempt,
            )
        }

    /** Re-review M2: attempts that never finish still end after the last one. */
    @Test
    fun attemptsThatNeverFinishStillEnd() =
        runTest {
            val id = save("https://example.com/a")
            repeat(RetrySchedule.MAX_ATTEMPTS) {
                assertEquals(1, core.lookups.due().size, "attempt ${it + 1}")
                platform.clock.advance(kotlin.time.Duration.parse("11m"))
            }
            assertTrue(core.lookups.due().isEmpty())
            assertNull(core.lookups.nextDueAt(), "the lookup ended")
            assertNotNull(core.feedItemOrNull(id), "the item stays saved")
            assertFalse(core.detailsStillPending(id), "given up, not left pending")
        }

    /** Re-review L6: content found earlier in the attempt isn't thrown away by a later 404. */
    @Test
    fun aLate404DoesntUndoWhatWasFound() =
        runTest {
            val id = save("https://x.com/jack/status/20")
            val first = core.lookups.due().single()
            val syndication =
                FetchResponse.Body(
                    first.url,
                    200,
                    "application/json",
                    testResource("lookup/x-syndication.json"),
                    false,
                )
            val next = core.lookups.complete(first, syndication).next!!
            core.lookups.complete(next, status(404))
            assertEquals("just setting up my twttr", core.item(id).title)
            assertEquals(emptyList(), core.waitingLookups(platform.clock).detailsFor(id), "not retried")
            assertFalse(core.detailsStillPending(id), "the lookup ended")
        }

    /** Re-review M5: a short link that leads to an ordinary page is matched to that page. */
    @Test
    fun aShortLinkToAnOrdinaryPageMatchesThatPage() =
        runTest {
            val id = save("https://t.co/abc")
            core.lookups.complete(
                core.lookups.due().single(),
                ok("<title>News</title>", finalUrl = "https://news.example/a?utm_source=x"),
            )
            val again =
                assertIs<CaptureOutcome.AlreadySaved>(
                    core.capture.capture(SharePayload(text = "https://news.example/a")),
                )
            assertEquals(id, again.itemId)
        }
}
