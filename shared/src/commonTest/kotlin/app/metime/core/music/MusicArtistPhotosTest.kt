package app.metime.core.music

import app.metime.core.lookup.FetchFailure
import app.metime.core.lookup.FetchResponse
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * An album without a cover in its files or online shows its artist's photo from Wikimedia Commons,
 * with its credit (constitution III, "Album covers for local music"; research R15).
 */
class MusicArtistPhotosTest {
    private val support = MusicTestSupport()
    private val music get() = support.music

    @AfterTest
    fun close() = support.close()

    /** No album is found unless [albums]; "The Fixtures" is an artist with a photo. */
    private inner class Services(
        val albums: Boolean = false,
        val photo: FetchResponse =
            FetchResponse.Body(PHOTO, 200, "image/jpeg", "IMG-artist".encodeToByteArray(), false),
        /** The artists the search by name finds, and what everyone is called. */
        val artists: List<String> = listOf("Q9"),
        val names: Map<String, String> = mapOf("Q9" to "The Fixtures"),
        /** Songs and albums by title (as searched): who performed them. */
        val performed: Map<String, List<String>> = emptyMap(),
        val during: suspend (String) -> Unit = {},
    ) : MusicCoverFetcher {
        val urls = mutableListOf<String>()

        @Suppress("CyclomaticComplexMethod") // One answer per kind of request.
        override suspend fun fetch(request: MusicCoverRequest): FetchResponse {
            val url = request.url
            urls += url
            during(url)
            return when {
                url == PHOTO -> photo
                "haswbstatement%3AP434" in url -> hits(artists)
                "haswbstatement%3AP175" in url -> hits(songs(url))
                "props=claims&" in url && "ids=Q1&" !in url -> json(performers(url))
                "haswbstatement%3AP436" in url && albums -> json("""{"query":{"search":[{"title":"Q1"}]}}""")
                "list=search" in url -> json("""{"query":{"search":[]}}""")
                "ids=Q1&" in url -> json(ALBUM)
                "labels%7Caliases" in url -> json(named())
                "wbgetclaims" in url ->
                    json("""{"claims":{"P18":[{"mainsnak":{"datavalue":{"value":"F.jpg"}},"rank":"normal"}]}}""")
                "commons.wikimedia.org" in url -> json(DETAILS)
                url.endsWith("/front-1200") ->
                    FetchResponse.Body(url, 200, "image/jpeg", "IMG-cover".encodeToByteArray(), false)
                else -> FetchResponse.Body(url, 404, "text/plain", ByteArray(0), false)
            }
        }

        private fun hits(ids: List<String>) =
            json(ids.joinToString(",", """{"query":{"search":[""", "]}}") { """{"title":"$it"}""" })

        /** Everyone's and every song's name. */
        private fun named(): String {
            val songs = performed.keys.withIndex().associate { (i, title) -> "Q5$i" to title }
            return (names + songs).entries.joinToString(",", """{"entities":{""", "}}") { (id, name) ->
                """"$id":{"labels":{"en":{"value":"$name"}}}"""
            }
        }

        /** The songs with every word searched for, as the real search finds them: Q50, Q51… in order. */
        private fun songs(url: String): List<String> {
            val words = url.substringAfter("srsearch=").substringBefore("+haswbstatement").split('+')
            val among = Regex("P175%3D(Q[0-9]+)").findAll(url).map { it.groupValues[1] }.toList()
            return performed.entries.withIndex().mapNotNull { (i, song) ->
                val byThem = among.isEmpty() || song.value.any(among::contains)
                "Q5$i".takeIf { byThem && song.key.split(' ').containsAll(words) }
            }
        }

        private fun performers(url: String): String {
            val ids = url.substringAfter("ids=").substringBefore('&').split("%7C")
            return ids.joinToString(",", """{"entities":{""", "}}") { id ->
                val claims =
                    performed.values.toList()[id.removePrefix("Q5").toInt()].joinToString(",") {
                        """{"mainsnak":{"datavalue":{"value":{"id":"$it"}}}}"""
                    }
                """"$id":{"claims":{"P175":[$claims]}}"""
            }
        }

        private fun json(text: String) =
            FetchResponse.Body("https://www.wikidata.org/", 200, "application/json", text.encodeToByteArray(), false)
    }

    private val quietHours = mapOf("A/1.mp3" to MusicTestSupport.tags("One", track = "1"))

    private suspend fun picture(title: String): String? {
        val path = support.album(title).keptPicturePath ?: return null
        return support.platform.fileSystem.read(path.toPath()) { readUtf8() }
    }

    @Test
    fun anAlbumWithoutACoverShowsItsArtistsPhotoWithItsCredit() =
        runTest {
            support.start().addAndScan(quietHours)
            val services = Services()
            assertEquals(1, music.findCovers(services))
            assertEquals("JPEG:IMG-artist", picture("Quiet Hours"))
            assertNotNull(support.album("Quiet Hours").pictureVersion, "the card loads it")
            assertEquals(true, support.album("Quiet Hours").album?.hasArtistPhoto, "and shows it whole")
            assertEquals(
                PictureCredit("Pat", "CC BY 4.0", "https://commons.wikimedia.org/wiki/File:F.jpg"),
                support.detail("Quiet Hours").artistPhotoCredit,
            )
            val aboutTheArtist = services.urls.dropWhile { "P434" !in it }
            assertTrue(aboutTheArtist.none { "Quiet" in it || "One" in it }, "only the artist's name is sent")
        }

    @Test
    fun anArtistIsLookedUpOnceForAllTheirAlbums() =
        runTest {
            support.start().addAndScan(
                quietHours + ("B/1.mp3" to MusicTestSupport.tags("One", album = "Second Light")),
            )
            val services = Services()
            assertEquals(2, music.findCovers(services))
            assertEquals(1, services.urls.count { it == PHOTO })
            assertEquals("JPEG:IMG-artist", picture("Second Light"))
            val again = Services()
            music.findCovers(again)
            assertEquals(emptyList(), again.urls)
        }

    @Test
    fun aCoverFoundOnlineIsPreferred() =
        runTest {
            support.start().addAndScan(quietHours)
            val services = Services(albums = true)
            assertEquals(1, music.findCovers(services))
            assertEquals("JPEG:IMG-cover", picture("Quiet Hours"))
            assertNull(support.detail("Quiet Hours").artistPhotoCredit)
            assertTrue(services.urls.none { "P434" in it })
        }

    @Test
    fun aCoverFoundLaterReplacesThePhoto() =
        runTest {
            support.start().addAndScan(quietHours)
            music.findCovers(Services())
            val before = support.album("Quiet Hours").pictureVersion
            support.platform.clock.advance(1.hours)
            music.coverMatcherVersion += 1
            assertEquals(1, music.findCovers(Services(albums = true)))
            assertEquals("JPEG:IMG-cover", picture("Quiet Hours"))
            assertNull(support.detail("Quiet Hours").artistPhotoCredit, "no credit for a picture not shown")
            assertEquals(false, support.album("Quiet Hours").album?.hasArtistPhoto)
            assertNotEquals(before, support.album("Quiet Hours").pictureVersion)
        }

    @Test
    fun aCoverAddedToTheFilesReplacesThePhoto() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            music.findCovers(Services())
            val before = support.album("Quiet Hours").pictureVersion
            support.platform.clock.advance(1.hours)
            support.scan(folder, quietHours, sizes = mapOf("A/1.mp3" to 200L), covers = mapOf("A/1.mp3" to 300))
            assertEquals("JPEG:IMG-A/1.mp3", picture("Quiet Hours"))
            assertNull(support.detail("Quiet Hours").artistPhotoCredit)
            assertNotEquals(before, support.album("Quiet Hours").pictureVersion)
        }

    @Test
    fun aSmallCoverFromTheFilesIsNotReplacedByAPhoto() =
        runTest {
            support.start()
            val folder = support.addAndScan(emptyMap())
            support.scan(folder, quietHours, covers = mapOf("A/1.mp3" to 200))
            assertEquals(0, music.findCovers(Services()))
            assertEquals("JPEG:IMG-A/1.mp3", picture("Quiet Hours"))
        }

    @Test
    fun aPhotoThatCannotBeServedIsTriedThreeTimes() =
        runTest {
            support.start().addAndScan(quietHours)
            val failing = FetchResponse.Body(PHOTO, 500, "text/html", ByteArray(0), false)
            repeat(3) {
                val services = Services(photo = failing)
                assertEquals(0, music.findCovers(services))
                assertEquals(1, services.urls.count { it == PHOTO }, "run ${it + 1}")
            }
            val after = Services()
            music.findCovers(after)
            assertEquals(emptyList(), after.urls)
        }

    @Test
    fun anUnreachableServiceIsAskedAgainLater() =
        runTest {
            support.start().addAndScan(quietHours)
            assertEquals(0, music.findCovers(Services(photo = FetchResponse.Failure(FetchFailure.NETWORK))))
            assertNull(picture("Quiet Hours"))
            support.platform.clock.advance(1.hours)
            assertEquals(1, music.findCovers(Services()))
        }

    @Test
    fun pickingTheFolderAgainAsksAgain() =
        runTest {
            support.start().addAndScan(quietHours)
            music.findCovers(Services(photo = FetchResponse.Body(PHOTO, 404, "text/html", ByteArray(0), false)))
            assertNull(picture("Quiet Hours"))
            music.addFolder("content://tree/music", null)
            assertEquals(1, music.findCovers(Services()))
        }

    @Test
    fun turningTheSettingOffDiscardsThePhoto() =
        runTest {
            support.start().addAndScan(quietHours)
            val services = Services(during = { if (it == PHOTO) support.core.settings.setMusicCoversOnline(false) })
            assertEquals(0, music.findCovers(services))
            assertNull(picture("Quiet Hours"))
        }

    @Test
    fun theTracksOwnArtistIsKnownToThePlayer() =
        runTest {
            support.start().addAndScan(
                mapOf("Mix/1.mp3" to MusicTestSupport.tags("One", "Mixed Bag", "Various Artists", "Singer One")),
            )
            assertEquals(
                "Singer One",
                support
                    .detail("Mixed Bag")
                    .tracks
                    .single()
                    .artist,
            )
        }

    /** Whose photo "Quiet Hours", with its song "First Light", gets from [services]; null for none. */
    private suspend fun photoOf(
        services: Services,
        artist: String = "The Fixtures",
    ): String? {
        support.start().addAndScan(
            mapOf("A/1.mp3" to MusicTestSupport.tags("First Light", albumArtist = artist, artist = artist)),
        )
        music.findCovers(services)
        assertEquals(picture("Quiet Hours") != null, services.urls.contains(PHOTO))
        return services.urls
            .firstOrNull { "wbgetclaims" in it }
            ?.substringAfter("entity=")
            ?.substringBefore('&')
    }

    private val namesakes = mapOf("Q8" to "The Fixtures", "Q9" to "Fixtures")

    @Test
    fun songsTellArtistsOfTheSameNameApart() =
        runTest {
            val services =
                Services(
                    artists = listOf("Q8", "Q9"),
                    names = namesakes,
                    performed =
                        mapOf(
                            "First Light" to listOf("Q9"),
                        ),
                )
            assertEquals("Q9", photoOf(services))
            assertEquals("JPEG:IMG-artist", picture("Quiet Hours"))
        }

    @Test
    fun theAlbumsTitleIsTriedBeforeItsSongs() =
        runTest {
            val services =
                Services(
                    artists = listOf("Q8", "Q9"),
                    names = namesakes,
                    performed =
                        mapOf(
                            "Quiet Hours" to listOf("Q8"),
                        ),
                )
            assertEquals("Q8", photoOf(services))
            assertTrue(services.urls.none { "First+Light" in it }, "no song name sent when it isn't needed")
        }

    @Test
    fun artistsOfTheSameNameThatNothingTellsApartShowNoPhoto() =
        runTest {
            val both = mapOf("First Light" to listOf("Q8", "Q9"))
            assertNull(photoOf(Services(artists = listOf("Q8", "Q9"), names = namesakes, performed = both)))
            val again = Services()
            music.findCovers(again)
            assertEquals(emptyList(), again.urls, "and aren't asked about again")
        }

    @Test
    fun songsFindAnArtistWhoseNameIsWrittenDifferently() =
        runTest {
            val services =
                Services(
                    artists = emptyList(),
                    performed = mapOf("First Light" to listOf("Q7", "Q9")),
                    names =
                        mapOf(
                            "Q7" to "Ann Sample",
                            "Q9" to "The Fixtures",
                        ),
                )
            assertEquals("Q9", photoOf(services, artist = "The Fixtures Orchestra"))
        }

    @Test
    fun aSongsOriginalArtistIsNotTakenForWhoeverCoversIt() =
        runTest {
            val services =
                Services(
                    artists = emptyList(),
                    performed =
                        mapOf(
                            "Quiet Hours" to listOf("Q9"),
                            "First Light" to listOf("Q9"),
                        ),
                )
            assertNull(photoOf(services, artist = "Ann Sample"))
        }

    @Test
    fun aLongerNamedSongDoesNotDecide() =
        runTest {
            val famous = mapOf("Quiet Hours Live In Town" to listOf("Q8"))
            assertNull(photoOf(Services(artists = listOf("Q8", "Q9"), names = namesakes, performed = famous)))
        }

    @Test
    fun aCoverActSharingPartOfTheNameIsNotTakenForTheOriginalArtist() =
        runTest {
            val songs = mapOf("Quiet Hours" to listOf("Q9"), "First Light" to listOf("Q9"))
            val john = Services(artists = emptyList(), performed = songs, names = mapOf("Q9" to "John Sample"))
            assertNull(photoOf(john, artist = "John Fixture"))
        }

    @Test
    fun aNameTooCommonToShowEveryoneIsCheckedByTheSongs() =
        runTest {
            val many = (100 until 150).associate { "Q$it" to if (it == 100) "Fixtures" else "Fixtures Number $it" }
            val unsure = Services(artists = many.keys.toList(), names = many)
            assertNull(photoOf(unsure), "another artist of the name may be past the first 50")
            assertTrue(unsure.urls.any { "P175%3DQ100" in it })
        }

    @Test
    fun aRefusingOrBusyPhotoServerRecordsNothing() =
        runTest {
            support.start().addAndScan(quietHours)
            for (status in listOf(403, 503)) {
                val refused = Services(photo = FetchResponse.Body(PHOTO, status, "text/html", ByteArray(0), false))
                assertEquals(0, music.findCovers(refused))
                val tooSoon = Services()
                music.findCovers(tooSoon)
                assertEquals(emptyList(), tooSoon.urls, "left alone for a while after a $status")
                support.platform.clock.advance(25.hours)
            }
            assertEquals(1, music.findCovers(Services()), "nothing was recorded: found once it works")
        }

    @Test
    fun betterMatchingRulesCorrectAnOlderPhoto() =
        runTest {
            support.start().addAndScan(quietHours)
            music.findCovers(Services())
            val path = assertNotNull(support.album("Quiet Hours").keptPicturePath).toPath()
            music.photoMatcherVersion += 1
            assertEquals(0, music.findCovers(Services(artists = emptyList())))
            assertNull(picture("Quiet Hours"), "the placeholder again")
            assertNull(support.detail("Quiet Hours").artistPhotoCredit)
            assertTrue(!support.platform.fileSystem.exists(path), "no file left behind")
        }

    @Test
    fun aTributeActIsNotTakenForTheArtistItPlays() =
        runTest {
            val services = Services(artists = emptyList(), performed = mapOf("First Light" to listOf("Q9")))
            assertNull(photoOf(services, artist = "Fixtures Tribute Band"))
            assertTrue(services.urls.none { "P175" in it })
        }

    private companion object {
        const val PHOTO = "https://upload.wikimedia.org/f.jpg"
        const val DETAILS =
            """{"query":{"pages":{"7":{"imageinfo":[{"thumburl":"https://upload.wikimedia.org/f.jpg",""" +
                """"descriptionurl":"https://commons.wikimedia.org/wiki/File:F.jpg","extmetadata":""" +
                """{"LicenseShortName":{"value":"CC BY 4.0"},"Artist":{"value":"Pat"}}}]}}}}"""
        const val ALBUM =
            """{"entities":{"Q1":{"labels":{"en":{"value":"Quiet Hours"}},""" +
                """"descriptions":{"en":{"value":"album by The Fixtures"}},"claims":{"P436":[{"mainsnak":""" +
                """{"datavalue":{"value":"f2026101-945b-3d05-9ef4-aa718fc3feef"}},"rank":"normal"}]}}}}"""
    }
}
