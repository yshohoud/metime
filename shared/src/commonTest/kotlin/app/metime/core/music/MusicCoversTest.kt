package app.metime.core.music

import app.metime.core.fakes.TestPlatformServices
import app.metime.core.fakes.testFileSystem
import app.metime.core.lookup.FetchFailure
import app.metime.core.lookup.FetchResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.FileHandle
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Covers found online for albums from the user's folders (constitution III, "Album covers for local
 * music"; research R14): once per album, only the album and artist names sent, nothing when the
 * setting is off, and a busy or unreachable service just means trying again later.
 */
class MusicCoversTest {
    private val support = MusicTestSupport()
    private val music get() = support.music

    @AfterTest
    fun close() = support.close()

    private val group = "f2026101-945b-3d05-9ef4-aa718fc3feef"

    private fun json(text: String) =
        FetchResponse.Body(
            "https://www.wikidata.org/w/api.php",
            200,
            "application/json",
            text.encodeToByteArray(),
            false,
        )

    private val found =
        """{"query":{"search":[{"ns":0,"title":"Q1"}]}}"""

    private fun entity(
        label: String,
        artist: String,
    ) = """{"entities":{"Q1":{"id":"Q1","labels":{"en":{"value":"$label"}},""" +
        """"descriptions":{"en":{"value":"album by $artist"}},""" +
        """"claims":{"P436":[{"mainsnak":{"datavalue":{"value":"$group"}},"rank":"normal"}]}}}}"""

    /**
     * Answers like the real services for "Quiet Hours" by The Fixtures; nothing else is found.
     * [search] answers every search instead, when set; [during] runs as each request is made.
     */
    private inner class Services(
        var searchStatus: Int = 200,
        var cover: FetchResponse =
            FetchResponse.Body("https://archive.org/x.jpg", 200, "image/jpeg", "IMG-cover".encodeToByteArray(), false),
        val search: FetchResponse? = null,
        val entities: FetchResponse? = null,
        val during: suspend (MusicCoverRequest) -> Unit = {},
    ) : MusicCoverFetcher {
        /** What was asked about albums; the lookups of artists' photos are [MusicArtistPhotosTest]'s. */
        val requests = mutableListOf<MusicCoverRequest>()

        override suspend fun fetch(request: MusicCoverRequest): FetchResponse {
            val url = request.url
            if (ARTIST_LOOKUP.containsMatchIn(url)) return json("""{"query":{"search":[]}}""")
            requests += request
            during(request)
            return when {
                "list=search" in url && search != null -> search
                "list=search" in url && searchStatus != 200 ->
                    FetchResponse.Body(url, searchStatus, "text/html", ByteArray(0), false)
                "list=search" in url && "Quiet+Hours" in url -> json(found)
                "list=search" in url -> json("""{"query":{"search":[]}}""")
                "wbgetentities" in url && entities != null -> entities
                "wbgetentities" in url -> json(entity("Quiet Hours", "The Fixtures"))
                url.endsWith("/front-1200") -> cover
                else -> FetchResponse.Body(url, 404, "text/plain", ByteArray(0), false)
            }
        }
    }

    private val quietHoursFiles =
        mapOf(
            "A/1.mp3" to MusicTestSupport.tags("One", track = "1"),
            "A/2.mp3" to MusicTestSupport.tags("Two", track = "2"),
        )

    /** Adds the folder with "Quiet Hours"; returns the folder's id. */
    private suspend fun quietHours(): String {
        support.start()
        return support.addAndScan(quietHoursFiles)
    }

    /** The picture the Library card of [title] shows, as the image loader reads it; null for the placeholder. */
    private suspend fun picture(title: String): String? {
        val path = support.album(title).keptPicturePath ?: return null
        return support.platform.fileSystem.read(path.toPath()) { readUtf8() }
    }

    /** Nothing found online yet: no picture, and nothing for the card to load again. */
    private suspend fun assertNoCover(title: String) {
        val card = support.album(title)
        assertNull(card.keptPicturePath)
        assertNull(card.pictureVersion)
        assertNull(support.detail(card).keptPicturePath)
    }

    @Test
    fun anAlbumWithoutACoverGetsOneFromTheCoverArtArchive() =
        runTest {
            quietHours()
            val services = Services()
            assertEquals(1, music.findCovers(services))
            assertEquals(
                listOf(
                    MusicCoverSearch.searchUrl("Quiet Hours", "The Fixtures"),
                    MusicCoverSearch.entitiesUrl(listOf("Q1")),
                    MusicCoverSearch.coverUrls(group).first(),
                ),
                services.requests.map { it.url },
            )
            assertEquals(listOf(false, false, true), services.requests.map { it.picture })
            val album = support.album("Quiet Hours")
            assertEquals("JPEG:IMG-cover", picture("Quiet Hours"))
            val screen = support.detail(album)
            assertEquals(album.keptPicturePath, screen.keptPicturePath, "the album's screen shows it too")
            assertNotNull(album.pictureVersion, "the card loads the new cover")
        }

    @Test
    fun eachAlbumIsLookedUpOnce() =
        runTest {
            quietHours()
            music.findCovers(Services())
            val again = Services()
            assertEquals(0, music.findCovers(again))
            assertEquals(emptyList(), again.requests)
        }

    @Test
    fun anAlbumNotFoundIsNotAskedAboutAgain() =
        runTest {
            support.start()
            support.addAndScan(mapOf("B/1.mp3" to MusicTestSupport.tags("One", album = "Unknown Pleasures Demo")))
            val services = Services()
            assertEquals(0, music.findCovers(services))
            assertEquals(1, services.requests.size)
            assertNull(support.album("Unknown Pleasures Demo").keptPicturePath)
            val again = Services()
            music.findCovers(again)
            assertEquals(emptyList(), again.requests)
        }

    @Test
    fun aBusyServiceStopsTheRunAndTriesAgainLater() =
        runTest {
            quietHours()
            val busy = Services(searchStatus = 429)
            assertEquals(0, music.findCovers(busy))
            assertEquals(1, busy.requests.size)
            assertNoCover("Quiet Hours")
            val tooSoon = Services()
            assertEquals(0, music.findCovers(tooSoon), "a busy service is left alone for a while")
            assertEquals(emptyList(), tooSoon.requests)
            support.platform.clock.advance(15.minutes)
            assertEquals(1, music.findCovers(Services()))
        }

    @Test
    fun aServiceBusyAgainIsLeftAloneLongerEachTime() =
        runTest {
            quietHours()
            music.findCovers(Services(searchStatus = 503))
            support.platform.clock.advance(15.minutes)
            val again = Services(searchStatus = 503)
            music.findCovers(again)
            assertEquals(1, again.requests.size)
            support.platform.clock.advance(20.minutes)
            val early = Services()
            music.findCovers(early)
            assertEquals(emptyList(), early.requests, "30 minutes after the second busy answer")
            support.platform.clock.advance(10.minutes)
            assertEquals(1, music.findCovers(Services()))
        }

    /** Two albums, each searched for with [search]: how many requests a run made, and then a later one. */
    private suspend fun twoAlbumsSearched(search: FetchResponse): Pair<Int, Int> {
        val own = MusicTestSupport().start()
        try {
            own.addAndScan(quietHoursFiles + ("B/1.mp3" to MusicTestSupport.tags("One", album = "Second Light")))
            val first = Services(search = search)
            own.music.findCovers(first)
            own.platform.clock.advance(25.hours)
            val later = Services()
            own.music.findCovers(later)
            return first.requests.size to later.requests.size
        } finally {
            own.close()
        }
    }

    private fun answer(
        status: Int,
        text: String = "",
        truncated: Boolean = false,
    ) = FetchResponse.Body(
        "https://www.wikidata.org/w/api.php",
        status,
        "application/json",
        text.encodeToByteArray(),
        truncated,
    )

    private fun apiError(code: String) = answer(200, """{"error":{"code":"$code","info":"x"}}""")

    @Test
    fun onlyABusyOrUnreachableServiceStopsTheRun() =
        runTest {
            val transient =
                listOf(
                    answer(429),
                    answer(503),
                    FetchResponse.Failure(FetchFailure.TIMEOUT),
                    FetchResponse.Failure(FetchFailure.NETWORK),
                    apiError("ratelimited"),
                    apiError("maxlag"),
                )
            transient.forEachIndexed { i, search ->
                assertEquals(1 to 4, twoAlbumsSearched(search), "transient case $i: stop, ask about both later")
            }
        }

    @Test
    fun anAnswerThatWouldNeverChangeMeansNotFoundAndTheRunGoesOn() =
        runTest {
            // Only answers about the album itself: the service worked, and it isn't there.
            val deterministic =
                listOf(
                    answer(200, """{"query":{"search":[]}}"""),
                    answer(404),
                    apiError("request_too_long"),
                )
            deterministic.forEachIndexed { i, search ->
                assertEquals(2 to 0, twoAlbumsSearched(search), "deterministic case $i: both asked once, never again")
            }
        }

    @Test
    fun aServiceRefusingTheRequestStopsTheRunAndNothingIsRecorded() =
        runTest {
            // The service's trouble, not the album's (a blocked user agent, a proxy, a sign-in page).
            val refusals =
                listOf(
                    answer(400),
                    answer(403),
                    answer(200, """{"query":{"search":[]}}""", truncated = true),
                    answer(200, "<html>Sign in to the Wi-Fi</html>"),
                    FetchResponse.Failure(FetchFailure.TOO_LARGE),
                    FetchResponse.Failure(FetchFailure.BLOCKED_REDIRECT),
                    FetchResponse.Failure(FetchFailure.NOT_TEXT),
                )
            refusals.forEachIndexed { i, search ->
                assertEquals(1 to 4, twoAlbumsSearched(search), "refusal case $i: stop, ask about both later")
            }
        }

    @Test
    fun aSearchRefusedWithA403FindsTheCoverOnALaterRun() =
        runTest {
            quietHours()
            val refused = Services(searchStatus = 403)
            assertEquals(0, music.findCovers(refused))
            assertEquals(1, refused.requests.size)
            assertNoCover("Quiet Hours")
            support.platform.clock.advance(25.hours)
            assertEquals(1, music.findCovers(Services()), "a refusal isn't 'not found'")
            assertEquals("JPEG:IMG-cover", picture("Quiet Hours"))
        }

    @Test
    fun aRefusedDetailsRequestFindsTheCoverOnALaterRun() =
        runTest {
            quietHours()
            val refused = Services(entities = answer(403))
            assertEquals(0, music.findCovers(refused))
            assertEquals(2, refused.requests.size)
            support.platform.clock.advance(25.hours)
            assertEquals(1, music.findCovers(Services()))
        }

    @Test
    fun aBusyServiceIsLeftAloneAsLongAsItsRetryAfterSays() =
        runTest {
            quietHours()
            val busy =
                Services(
                    search =
                        FetchResponse.Body(
                            "https://www.wikidata.org/w/api.php",
                            429,
                            "text/html",
                            ByteArray(0),
                            false,
                            retryAfterSeconds = 3_600,
                        ),
                )
            assertEquals(0, music.findCovers(busy))
            support.platform.clock.advance(20.minutes)
            val early = Services()
            assertEquals(0, music.findCovers(early))
            assertEquals(emptyList(), early.requests, "asked to wait an hour: not after 20 minutes")
            support.platform.clock.advance(41.minutes)
            assertEquals(1, music.findCovers(Services()), "after the hour")
        }

    @Test
    fun albumsNotFoundByOlderMatchingRulesAreLookedUpAgain() =
        runTest {
            support.start()
            support.addAndScan(mapOf("B/1.mp3" to MusicTestSupport.tags("One", album = "Unknown Pleasures Demo")))
            music.findCovers(Services())
            val same = Services()
            music.findCovers(same)
            assertEquals(emptyList(), same.requests, "same rules: not asked again")
            music.coverMatcherVersion += 1
            val newer = Services()
            music.findCovers(newer)
            assertEquals(1, newer.requests.size, "an update with better matching asks again")
            val after = Services()
            music.findCovers(after)
            assertEquals(emptyList(), after.requests, "and then once only")
        }

    @Test
    fun pickingAFolderAgainAsksAgainAboutItsAlbumsNotFound() =
        runTest {
            support.start()
            support.addAndScan(mapOf("B/1.mp3" to MusicTestSupport.tags("One", album = "Unknown Pleasures Demo")))
            support.addAndScan(
                mapOf("C/1.mp3" to MusicTestSupport.tags("One", album = "Other Demo")),
                ref = "content://tree/other",
            )
            music.findCovers(Services())
            assertIs<AddFolderResult.AlreadyAdded>(music.addFolder("content://tree/music", null))
            val again = Services()
            music.findCovers(again)
            assertEquals(
                listOf(MusicCoverSearch.searchUrl("Unknown Pleasures Demo", "The Fixtures")),
                again.requests.map { it.url },
                "only the picked folder's album is asked about again",
            )
        }

    @Test
    fun turningTheSettingOffStopsRequestsAtOnce() =
        runTest {
            quietHours()
            val services =
                Services(during = {
                    if ("list=search" in it.url) support.core.settings.setMusicCoversOnline(false)
                })
            assertEquals(0, music.findCovers(services))
            assertEquals(1, services.requests.size, "nothing asked after the setting went off")
            assertNoCover("Quiet Hours")
        }

    /** "Quiet Hours", then a minute later "Second Light": looked up in that order. */
    private suspend fun quietHoursThenSecondLight() {
        val folder = quietHours()
        support.platform.clock.advance(1.minutes)
        support.scan(folder, quietHoursFiles + ("B/1.mp3" to MusicTestSupport.tags("One", album = "Second Light")))
    }

    private fun picture503(host: String) =
        FetchResponse.Body("https://$host/release-group/$group/front.jpg", 503, "text/html", ByteArray(0), false)

    @Test
    fun aPictureTheArchiveKeepsFailingToServeDoesNotHoldUpOtherAlbums() =
        runTest {
            quietHoursThenSecondLight()
            val secondLight = MusicCoverSearch.searchUrl("Second Light", "The Fixtures")
            val failing = picture503("ia800300.us.archive.org")
            val first = Services(cover = failing)
            assertEquals(0, music.findCovers(first))
            assertTrue(first.requests.any { it.url == secondLight }, "the next album is still looked up")
            repeat(2) { run ->
                val again = Services(cover = failing)
                music.findCovers(again)
                assertTrue(again.requests.any { it.picture }, "tried again on a later run (${run + 2} of 3)")
            }
            val after = Services()
            music.findCovers(after)
            assertEquals(emptyList(), after.requests, "given up after three tries")
        }

    @Test
    fun theCoverArtArchiveItselfBusyStopsTheRun() =
        runTest {
            quietHoursThenSecondLight()
            val busy = Services(cover = picture503("coverartarchive.org"))
            assertEquals(0, music.findCovers(busy))
            assertTrue(busy.requests.none { it.url == MusicCoverSearch.searchUrl("Second Light", "The Fixtures") })
            support.platform.clock.advance(15.minutes)
            assertEquals(1, music.findCovers(Services()))
        }

    @Test
    fun aCoverTooLargeInOneSizeIsTriedInTheOther() =
        runTest {
            quietHours()
            val services =
                Services(cover = FetchResponse.Failure(FetchFailure.TOO_LARGE))
            assertEquals(0, music.findCovers(services))
            assertEquals(2, services.requests.count { it.picture }, "the 500-pixel front is tried too")
            support.platform.clock.advance(25.hours)
            val again = Services()
            music.findCovers(again)
            assertEquals(emptyList(), again.requests, "not found: not asked about again")
        }

    @Test
    fun closingTheLibraryDoesNotWaitForASlowService() =
        runTest(timeout = 20.seconds) {
            quietHours()
            val started = CompletableDeferred<Unit>()
            val slow =
                MusicCoverFetcher {
                    started.complete(Unit)
                    awaitCancellation()
                }
            val run = launch { music.findCovers(slow) }
            started.await()
            support.core.shutdown()
            run.join()
        }

    @Test
    fun erasingDoesNotWaitForASlowService() =
        runTest(timeout = 20.seconds) {
            quietHours()
            val started = CompletableDeferred<Unit>()
            val slow =
                MusicCoverFetcher {
                    started.complete(Unit)
                    awaitCancellation()
                }
            val run = launch { music.findCovers(slow) }
            started.await()
            support.core.eraseAll()
            run.join()
            support.start()
            val services = Services()
            assertEquals(0, music.findCovers(services), "erased: nothing left to look up")
        }

    @Test
    fun albumsAddedWhileARunIsGoingAreLookedUpByIt() =
        runTest {
            val folder = quietHours()
            val withLate = quietHoursFiles + ("C/1.mp3" to MusicTestSupport.tags("One", album = "Late Arrival"))
            var meanwhile = -1
            val services =
                Services(during = {
                    if (meanwhile == -1) {
                        support.scan(folder, withLate)
                        meanwhile = music.findCovers(Services())
                    }
                })
            assertEquals(1, music.findCovers(services))
            assertEquals(0, meanwhile, "one run at a time")
            assertTrue(
                services.requests.any { it.url == MusicCoverSearch.searchUrl("Late Arrival", "The Fixtures") },
                "the running run looks up the album added meanwhile",
            )
        }

    @Test
    fun anAlbumDeletedWhileItsCoverIsFetchedDoesNotGetIt() =
        runTest {
            quietHours()
            val album = support.album("Quiet Hours")
            val services = Services(during = { if (it.picture) support.delete(album) })
            assertEquals(0, music.findCovers(services))
            assertFalse(support.inLibrary(album.id))
            assertFalse(
                support.platform.fileSystem.exists(support.platform.locations.picturesDir / "${album.id}.jpg"),
                "no picture left behind",
            )
            music.addFolder("content://tree/music", null)
            assertNull(support.album("Quiet Hours").keptPicturePath, "back in the Library, still without it")
        }

    @Test
    fun anAlbumThatGotASharpCoverMeanwhileKeepsIt() =
        runTest {
            val folder = quietHours()
            val services =
                Services(during = {
                    if (it.picture) {
                        support.scan(
                            folder,
                            quietHoursFiles,
                            sizes = mapOf("A/1.mp3" to 200L),
                            covers = mapOf("A/1.mp3" to 1_400),
                        )
                    }
                })
            assertEquals(0, music.findCovers(services))
            assertEquals("JPEG:IMG-A/1.mp3", picture("Quiet Hours"))
        }

    @Test
    fun turningTheSettingOffMidAlbumDiscardsWhatWasFound() =
        runTest {
            quietHours()
            val services = Services(during = { if (it.picture) support.core.settings.setMusicCoversOnline(false) })
            assertEquals(0, music.findCovers(services))
            assertNoCover("Quiet Hours")
            support.core.settings.setMusicCoversOnline(true)
            assertEquals(1, music.findCovers(Services()), "asked about again once the setting is back on")
        }

    /** Writing kept pictures fails while [failing] (a full disk). */
    private class PictureWritesFail : ForwardingFileSystem(testFileSystem) {
        var failing = false

        override fun openReadWrite(
            file: Path,
            mustCreate: Boolean,
            mustExist: Boolean,
        ): FileHandle {
            if (failing && file.name.endsWith(".jpg.tmp")) throw IOException("No space left on device")
            return super.openReadWrite(file, mustCreate, mustExist)
        }
    }

    @Test
    fun aCoverThatCouldNotBeStoredIsLookedUpAgain() =
        runTest {
            val files = PictureWritesFail()
            val own = MusicTestSupport(TestPlatformServices(fileSystem = files)).start()
            try {
                own.addAndScan(quietHoursFiles)
                files.failing = true
                assertEquals(0, own.music.findCovers(Services()))
                assertNull(own.album("Quiet Hours").keptPicturePath)
                files.failing = false
                assertEquals(1, own.music.findCovers(Services()), "not stored: tried again")
            } finally {
                own.close()
            }
        }

    @Test
    fun anUnreachableServiceStopsTheRunToo() =
        runTest {
            quietHours()
            val offline = Services(cover = FetchResponse.Failure(FetchFailure.NETWORK))
            assertEquals(0, music.findCovers(offline))
            assertNoCover("Quiet Hours")
            support.platform.clock.advance(15.minutes)
            assertEquals(1, music.findCovers(Services()), "tried again later")
        }

    @Test
    fun nothingIsSentWhenTheSettingIsOff() =
        runTest {
            quietHours()
            support.core.settings.setMusicCoversOnline(false)
            val services = Services()
            assertEquals(0, music.findCovers(services))
            assertEquals(emptyList(), services.requests)
        }

    @Test
    fun albumsWithoutOneArtistAreNotLookedUp() =
        runTest {
            support.start()
            support.addAndScan(
                mapOf(
                    "Mix/one.mp3" to MusicTestSupport.tags("Song One", "Mixed Bag", null, "Singer One", "1"),
                    "Mix/two.mp3" to MusicTestSupport.tags("Song Two", "Mixed Bag", null, "Singer Two", "2"),
                ),
            )
            val services = Services()
            music.findCovers(services)
            assertEquals(emptyList(), services.requests)
        }

    @Test
    fun aSharpCoverInTheFilesIsKeptAndASmallOneIsReplaced() =
        runTest {
            support.start()
            val folder = support.addAndScan(emptyMap(), ref = "content://tree/covers")
            support.scan(
                folder,
                mapOf(
                    "Sharp/1.mp3" to MusicTestSupport.tags("One", album = "Sharp Album"),
                    "Quiet/1.mp3" to MusicTestSupport.tags("One"),
                ),
                covers = mapOf("Sharp/1.mp3" to 1_400, "Quiet/1.mp3" to 200),
            )
            val services = Services()
            assertEquals(1, music.findCovers(services))
            assertTrue(services.requests.none { "Sharp" in it.url })
            assertEquals("JPEG:IMG-Sharp/1.mp3", picture("Sharp Album"), "the sharp cover from the files stays")
            assertEquals("JPEG:IMG-cover", picture("Quiet Hours"), "the small one is replaced")
            assertNotEquals(null, support.album("Quiet Hours").pictureVersion, "the card loads the replaced cover")
        }

    @Test
    fun aPictureTheServiceSendsThatCantBeDecodedIsNotKept() =
        runTest {
            quietHours()
            val services =
                Services(
                    cover =
                        FetchResponse.Body(
                            "https://archive.org/x",
                            200,
                            "image/jpeg",
                            "garbage".encodeToByteArray(),
                            false,
                        ),
                )
            assertEquals(0, music.findCovers(services))
            assertNull(support.album("Quiet Hours").keptPicturePath)
            assertNull(support.detail("Quiet Hours").keptPicturePath)
            val again = Services()
            music.findCovers(again)
            assertEquals(emptyList(), again.requests, "looked up once: not asked about again")
        }

    @Test
    fun onlyTheWikidataAndCoverArtArchiveAddressesAreAsked() =
        runTest {
            quietHours()
            val services = Services()
            music.findCovers(services)
            assertTrue(
                services.requests.all {
                    it.url.startsWith(MusicCoverSearch.MUSIC_COVER_SEARCH_API + "?") ||
                        it.url.startsWith(MusicCoverSearch.MUSIC_COVER_ARCHIVE)
                },
            )
            assertTrue(services.requests.none { "A%2F" in it.url || "1.mp3" in it.url || "content" in it.url })
        }

    private companion object {
        /** Wikidata's searches for artists and what they performed. */
        val ARTIST_LOOKUP = Regex("haswbstatement%3AP(434|175)")
    }
}
