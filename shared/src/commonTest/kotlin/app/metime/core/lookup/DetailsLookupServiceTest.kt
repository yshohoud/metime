package app.metime.core.lookup

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.capture.CaptureOutcome
import app.metime.core.capture.SharePayload
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testResource
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.LookupPurpose
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
            assertEquals(EnrichmentStatus.Done, item.enrichmentStatus)
            assertTrue("\"author\":\"Rick Astley\"" in item.metadata, item.metadata)
            assertEquals("https://youtu.be/dQw4w9WgXcQ", item.url, "the saved link never changes")
            assertEquals(listOf(LookupPurpose.KeepPicture), core.lookupsFor(id).map { it.purpose })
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
            assertEquals(EnrichmentStatus.Done, core.item(id).enrichmentStatus)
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
            val item = core.item(id)
            assertEquals(ItemKind.Article, item.kind)
            assertTrue("\"word_count\":1840" in item.metadata, item.metadata)
        }

    @Test
    fun aFailedAttemptIsRetriedLaterAndTheItemStaysSaved() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            val progress = core.lookups.complete(request, FetchResponse.Failure(FetchFailure.TIMEOUT))
            assertIs<LookupResult.Retry>(progress.result)
            assertNull(progress.next)
            val lookup = core.lookupsFor(id).single()
            assertEquals(1, lookup.attempts)
            assertEquals("timeout", lookup.lastOutcome)
            assertTrue(lookup.nextAttemptAt > platform.clock.current.toEpochMilliseconds())
            assertTrue(core.lookups.due().isEmpty(), "not due again yet")
            assertEquals(lookup.nextAttemptAt, core.lookups.nextDueAt())
            assertEquals(EnrichmentStatus.Pending, core.item(id).enrichmentStatus)
        }

    @Test
    fun contentThatsGoneEndsTheLookup() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            assertIs<LookupResult.Gone>(core.lookups.complete(request, status(404)).result)
            assertEquals(EnrichmentStatus.Failed, core.item(id).enrichmentStatus)
            assertTrue(core.lookupsFor(id).isEmpty())
            assertNull(core.lookups.nextDueAt())
        }

    @Test
    fun aPageWithNothingUsableEndsTheLookupAsDone() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            assertIs<LookupResult.NothingUsable>(core.lookups.complete(request, ok("<html></html>")).result)
            assertEquals(EnrichmentStatus.Done, core.item(id).enrichmentStatus)
            assertTrue(core.lookupsFor(id).isEmpty())
        }

    @Test
    fun aLookupForADeletedItemIsDiscarded() =
        runTest {
            val id = save("https://example.com/a")
            val request = core.lookups.due().single()
            core.connection.driver.execute(null, "UPDATE content_item SET deleted_at = 1 WHERE id = '$id'", 0)
            val before = core.item(id)
            core.lookups.complete(request, ok("<title>New title</title>"))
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
            assertEquals("instagram:ABC", core.item(id).identityKey)
            assertIs<CaptureOutcome.AlreadySaved>(
                core.capture.capture(SharePayload(text = "https://www.instagram.com/p/ABC/")),
            )
        }

    /** H4: a short link takes the identity of where it leads. */
    @Test
    fun aShortLinkTakesTheIdentityOfWhereItLeads() =
        runTest {
            val id = save("https://vm.tiktok.com/ZMabc/")
            val request = core.lookups.due().single()
            core.lookups.complete(request, ok("<title>v</title>", finalUrl = "https://www.tiktok.com/@a/video/123"))
            assertEquals("tiktok:123", core.item(id).identityKey)
        }

    /** M2: a source's details service saying 404 falls through to the next step. */
    @Test
    fun aMissingSourceAnswerFallsThroughToTheNextStep() =
        runTest {
            val id = save("https://x.com/jack/status/20")
            val first = core.lookups.due().single()
            val progress = core.lookups.complete(first, status(404))
            assertEquals(LookupStep.OWN_PAGE, progress.next?.step)
            assertEquals(EnrichmentStatus.Pending, core.item(id).enrichmentStatus)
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
                        ok(
                            "<title>Facebook</title><p>This Facebook post is no longer available.</p>",
                            finalUrl = request.url,
                        )
                    }
                request = core.lookups.complete(request, response).next
            }
            assertEquals("Starting a reading habit again", core.item(id).title)
        }

    /** M4: a lookup handed out is leased: not handed out again until it completes or the lease ends. */
    @Test
    fun aRunningLookupIsntHandedOutTwice() =
        runTest {
            val id = save("https://example.com/a")
            assertEquals(1, core.lookups.due().size)
            assertTrue(core.lookups.due().isEmpty(), "leased")
            assertEquals(1, core.lookupsFor(id).single().attempts)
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
                core.lookups.skippedOffline(request)
                assertEquals(0, core.lookupsFor(id).single().attempts)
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
            assertTrue(core.lookupsFor(id).isEmpty())
            assertEquals(EnrichmentStatus.Failed, core.item(id).enrichmentStatus)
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
            assertEquals(EnrichmentStatus.Done, core.item(id).enrichmentStatus)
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
            assertEquals("https://news.example/a", core.item(id).identityKey)
            assertIs<CaptureOutcome.AlreadySaved>(core.capture.capture(SharePayload(text = "https://news.example/a")))
        }
}
