package app.metime.core.capture

import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.fakes.TestPlatformServices
import app.metime.core.library.model.toDomain
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T031: what the sharing app hands over is used first, with no request (FR-015 step 1, research.md R6a). */
class SharedPreviewTest {
    private val platform = TestPlatformServices()
    private val core = AppCore(platform.services)

    @AfterTest
    fun tearDown() = core.close()

    private fun item(id: String) =
        core.connection.database.contentItemQueries
            .selectById(id)
            .executeAsOne()
            .toDomain()

    @Test
    fun theSharedPictureIsKeptWhenTheItemIsSaved() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val payload =
                SharePayload(
                    url = "https://example.com/a",
                    preview = SharedPreview("Preview", "IMG-preview".encodeToByteArray()),
                )
            val id = assertIs<CaptureOutcome.Saved>(core.capture.capture(payload)).itemId
            val picture = platform.locations.picturesDir / "$id.jpg"
            assertEquals("JPEG:IMG-preview", platform.services.fileSystem.read(picture) { readUtf8() })
            val metadata = item(id).metadata
            assertTrue("\"picture_kept\":true" in metadata && "\"picture_step\":1" in metadata, metadata)
            assertFalse(
                platform.services.fileSystem
                    .list(platform.locations.inboxDir)
                    .any { it.name.endsWith(".img") },
            )
        }

    @Test
    fun theSharedTitleComesBeforeTheReadableAddress() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val id =
                assertIs<CaptureOutcome.Saved>(
                    core.capture.capture(
                        SharePayload(url = "https://example.com/a", preview = SharedPreview("From the app", null)),
                    ),
                ).itemId
            assertEquals("From the app", item(id).title)
        }

    @Test
    fun aPictureThatCantBeUsedIsSkippedAndTheSaveStillSucceeds() =
        runTest {
            assertIs<StartupState.Ready>(core.start())
            val payload =
                SharePayload(
                    url = "https://example.com/a",
                    preview = SharedPreview(null, "garbage".encodeToByteArray()),
                )
            val id = assertIs<CaptureOutcome.Saved>(core.capture.capture(payload)).itemId
            assertFalse(platform.services.fileSystem.exists(platform.locations.picturesDir / "$id.jpg"))
            assertFalse("picture_kept" in item(id).metadata)
        }
}
