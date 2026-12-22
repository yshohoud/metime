package app.metime.core.shows

import app.metime.core.erase.EraseResult
import app.metime.core.fakes.testResource
import app.metime.core.feed.ChangeResult
import app.metime.core.feed.DeleteResult
import app.metime.core.feed.UndoResult
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T043 (research R5, scenarios 2.1–2.6, FR-020–FR-022, FR-063): private feeds. */
class ShowsSignInTest {
    private val t = ShowsTestSupport()
    private val store get() = t.platform.credentials
    private val feed = "https://private.example.com/feed.xml"
    private val good = Credentials("ana", "right")
    private val goodHeader = "Basic " + okio.ByteString.Companion.run { "ana:right".encodeUtf8().base64() }

    @AfterTest
    fun tearDown() = t.close()

    /** The feed answers only [password]'s header; anything else gets a Basic challenge. */
    private fun servePrivate(
        url: String = feed,
        password: () -> String = { "right" },
    ) {
        t.responses[url] = { fetch ->
            val expected = "Basic " + okio.ByteString.Companion.run { "ana:${password()}".encodeUtf8().base64() }
            if (fetch.authorization == expected) {
                ShowsTestSupport.body(url, testResource("feeds/cases/rss-podcast.xml"))
            } else {
                ShowsTestSupport.body(url, ByteArray(0), status = 401, challenge = listOf("Basic realm=\"Members\""))
            }
        }
    }

    private suspend fun show(id: String): Show = t.core.shows.show(id)!!

    private suspend fun addPrivate(): String {
        servePrivate()
        return addedWithSignIn(t.core.shows.add(feed, good))
    }

    /** An add with a sign-in made two requests (the challenge, the retry); their outcomes are drained. */
    private suspend fun addedWithSignIn(result: AddResult): String {
        repeat(2) { t.nextOutcome() }
        return assertIs<AddResult.Added>(result).itemId
    }

    @Test
    fun aChallengeWithoutCredentialsAsksForThem() =
        runTest {
            t.start().runFetcher(backgroundScope)
            servePrivate()
            assertEquals(AddResult.NeedsSignIn("private.example.com", feed), t.core.shows.add(feed))
            assertTrue(t.requests.all { it.authorization == null })
            assertTrue(t.noShows(), "nothing saved")
        }

    @Test
    fun credentialsAreSentOnlyAfterTheChallengeAndKept() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addPrivate()
            assertEquals(2, t.requests.size)
            assertNull(t.requests[0].authorization, "never sent before the server asks")
            assertEquals(goodHeader, t.requests[1].authorization)
            assertEquals("private.example.com", t.requests[1].authorizationHost)
            assertEquals(1, t.requests[1].attempt)
            assertEquals("private.example.com", store.entries[id]?.host)
            assertTrue(show(id).hasCredentials)
            assertFalse(show(id).needsSignIn)
        }

    @Test
    fun wrongCredentialsOnAddAreRejectedAndNotKept() =
        runTest {
            t.start().runFetcher(backgroundScope)
            servePrivate()
            assertEquals(
                AddResult.Failed(AddFailure.SIGN_IN_FAILED),
                t.core.shows.add(feed, Credentials("ana", "wrong")),
            )
            assertEquals(2, t.requests.size, "one retry, no more")
            assertTrue(store.entries.isEmpty())
        }

    @Test
    fun aCheckAnswersTheChallengeAndAChangedPasswordAsksAgain() =
        runTest {
            t.start().runFetcher(backgroundScope)
            var password = "right"
            servePrivate { password }
            val id = addedWithSignIn(t.core.shows.add(feed, good))
            t.requests.clear()

            t.core.feedChecks.refresh(id)
            assertEquals(CheckOutcome.SIGN_IN_FAILED, t.nextOutcome().outcome, "the first answer is the challenge")
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertEquals(listOf(null, goodHeader), t.requests.map { it.authorization })

            password = "changed"
            t.requests.clear()
            t.core.feedChecks.refresh(id)
            t.nextOutcome()
            assertEquals(CheckOutcome.SIGN_IN_FAILED, t.nextOutcome().outcome)
            assertTrue(show(id).needsSignIn)
            assertEquals(2, t.requests.size)

            // Nothing more is sent until the user signs in again.
            t.requests.clear()
            t.core.feedChecks.refresh(id)
            pause(300)
            assertTrue(t.requests.isEmpty())
        }

    @Test
    fun signingInChecksAtOnce() =
        runTest {
            t.start().runFetcher(backgroundScope)
            var password = "right"
            servePrivate { password }
            val id = addedWithSignIn(t.core.shows.add(feed, good))
            password = "new"
            t.core.feedChecks.refresh(id)
            t.nextOutcome()
            t.nextOutcome()
            assertTrue(show(id).needsSignIn)

            assertEquals(SignInResult.Rejected, t.core.shows.signIn(id, Credentials("ana", "nope")))
            assertEquals("right", store.entries[id]?.credentials?.password, "a rejected sign-in keeps nothing")
            assertEquals(SignInResult.Ok, t.core.shows.signIn(id, Credentials("ana", "new")))
            assertEquals("new", store.entries[id]?.credentials?.password)
            assertFalse(show(id).needsSignIn)
            assertTrue(show(id).hasCredentials)
        }

    @Test
    fun removingTheSignInForgetsTheCredentials() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addPrivate()
            assertEquals(ChangeResult.Changed, t.core.shows.removeSignIn(id))
            assertNull(store.entries[id])
            assertFalse(show(id).hasCredentials)
        }

    @Test
    fun aLockedStoreAsksForASignInAndSendsNothingWithout() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addPrivate()
            t.requests.clear()
            store.locked = true
            t.core.feedChecks.refresh(id)
            assertEquals(CheckOutcome.SIGN_IN_FAILED, t.nextOutcome().outcome)
            pause(300)
            assertEquals(1, t.requests.size, "no retry without credentials")
            assertTrue(show(id).needsSignIn)
            assertEquals(SignInResult.Failed(AddFailure.STORAGE), t.core.shows.signIn(id, good))
        }

    @Test
    fun aFeedMovingToAnotherHostDropsTheCredentials() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addPrivate()
            val moved = "https://elsewhere.example.net/feed.xml"
            t.responses[feed] = { fetch ->
                ShowsTestSupport
                    .body(
                        feed,
                        testResource("feeds/cases/rss-podcast.xml"),
                        finalUrl = moved,
                        permanentRedirect = true,
                    ).takeIf { fetch.authorization == null }
                    ?: error("credentials were sent")
            }
            t.core.feedChecks.refresh(id)
            assertEquals(CheckOutcome.OK, t.nextOutcome().outcome)
            assertNull(store.entries[id])
            assertFalse(show(id).hasCredentials)
            assertTrue(show(id).needsSignIn)
        }

    @Test
    fun deletingHoldsTheCredentialsForUndo() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = addPrivate()
            assertEquals(DeleteResult.Deleted, t.core.items.delete(id))
            assertNull(store.entries[id], "removed from the store at once")
            assertEquals(UndoResult.Restored, t.core.items.undoDelete(id))
            assertEquals("right", store.entries[id]?.credentials?.password)
            assertTrue(show(id).hasCredentials)
        }

    @Test
    fun eraseRemovesEveryCredential() =
        runTest {
            t.start().runFetcher(backgroundScope)
            addPrivate()
            assertEquals(EraseResult.Completed, t.core.eraseAll())
            assertTrue(store.entries.isEmpty())
        }
}
