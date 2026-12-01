package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.SharingBasis
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** T078 (FR-027a, SC-009a, research.md R8): which app an item was shared from, and how that's known. */
class SharingAppDetectorTest {
    private fun detect(
        reported: String? = null,
        url: String = "https://example.com/a",
        text: String? = null,
    ) = SharingAppDetector.detect(reported, text, SourceRecognizer.recognize(url).source)

    @Test
    fun reportedPackagesMapToAppKeys() {
        val table =
            mapOf(
                "com.google.android.youtube" to "youtube",
                "com.zhiliaoapp.musically" to "tiktok",
                "com.ss.android.ugc.trill" to "tiktok",
                "com.instagram.android" to "instagram",
                "com.facebook.katana" to "facebook",
                "com.twitter.android" to "x",
                "com.instagram.barcelona" to "threads",
                "com.spotify.music" to "spotify",
                "com.android.chrome" to "chrome",
                "org.mozilla.firefox" to "firefox",
                "com.microsoft.emmx" to "edge",
                "com.sec.android.app.sbrowser" to "samsung-internet",
                "com.whatsapp" to "whatsapp",
                "org.telegram.messenger" to "telegram",
            )
        table.forEach { (pkg, key) ->
            assertEquals(SharingApp(key, SharingBasis.Reported), detect(reported = pkg), pkg)
        }
    }

    @Test
    fun anAndroidReferrerIsReadAsItsPackage() {
        assertEquals(
            SharingApp("youtube", SharingBasis.Reported),
            detect(reported = "android-app://com.google.android.youtube"),
        )
    }

    @Test
    fun unmappedPackagesAreKeptByName() {
        assertEquals(
            SharingApp("android:com.example.reader", SharingBasis.Reported),
            detect(reported = "com.example.reader"),
        )
    }

    @Test
    fun meTimeItselfAndTheSystemChooserAreIgnored() {
        listOf("com.shohoud.metime", "com.shohoud.metime.debug", "android", "com.android.intentresolver").forEach {
            assertEquals(SharingApp(null, SharingBasis.Unidentified), detect(reported = it), it)
        }
    }

    @Test
    fun withNothingReportedTheShareTextThenTheLinkSuggestTheApp() {
        val tiktok = "Check out this video on TikTok! https://vm.tiktok.com/ZMabc123/"
        assertEquals(SharingApp("tiktok", SharingBasis.Inferred), detect(url = "https://example.com/a", text = tiktok))
        assertEquals(SharingApp("youtube", SharingBasis.Inferred), detect(url = "https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(
            SharingApp("spotify", SharingBasis.Inferred),
            detect(url = "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"),
        )
        assertEquals(
            SharingApp("instagram", SharingBasis.Inferred),
            detect(url = "https://www.instagram.com/reel/C1abc/"),
        )
    }

    @Test
    fun aPlainWebLinkWithNothingElseIsUnknown() {
        assertEquals(SharingApp(null, SharingBasis.Unidentified), detect(url = "https://example.com/article"))
    }

    @Test
    fun reportedAlwaysWinsOverInferred() {
        // A YouTube link shared from Chrome came from Chrome.
        assertEquals(
            SharingApp("chrome", SharingBasis.Reported),
            detect(reported = "com.android.chrome", url = "https://youtu.be/dQw4w9WgXcQ"),
        )
    }

    @Test
    fun oddReportedValuesAreNotStored() {
        listOf("", "   ", "not a package!", "a".repeat(300)).forEach {
            assertEquals(SharingApp(null, SharingBasis.Unidentified), detect(reported = it), it)
        }
    }

    /** The result is saved with the item (data-model.md content_item.shared_from_app / shared_from_basis). */
    @Test
    fun theSharingAppIsSavedWithTheItem() =
        runTest {
            val platform = TestPlatformServices()
            val core = AppCore(platform.services)
            try {
                assertIs<StartupState.Ready>(core.start())
                val id =
                    assertIs<CaptureOutcome.Saved>(
                        core.capture.capture(
                            SharePayload(text = "https://example.com/a", reportedApp = "com.android.chrome"),
                        ),
                    ).itemId
                val row =
                    core.connection.database.contentItemQueries
                        .selectById(id)
                        .executeAsOne()
                assertEquals("chrome", row.shared_from_app)
                assertEquals("reported", row.shared_from_basis)
            } finally {
                core.close()
            }
        }

    /** T084: what the debug menus show about the last share; never its link or title. */
    @Test
    fun theLastCaptureIsSummedUpWithoutItsLinkOrTitle() =
        runTest {
            val platform = TestPlatformServices()
            val core = AppCore(platform.services)
            try {
                assertIs<StartupState.Ready>(core.start())
                assertEquals(null, core.capture.lastCapture())
                core.capture.capture(
                    SharePayload(text = "https://youtu.be/dQw4w9WgXcQ", reportedApp = "com.google.android.youtube"),
                )
                val last = core.capture.lastCapture()!!
                assertEquals(LastCapture("youtube", "video", "youtube", "reported", null), last)
            } finally {
                core.close()
            }
        }
}
