package app.metime.core.capture

import app.metime.core.fakes.TestPlatformServices
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** T023: shares are durable on the device before anything else (research.md R1, data-model.md Inbox entry). */
class CaptureInboxTest {
    private val platform = TestPlatformServices()
    private val fs = platform.services.fileSystem
    private val inbox = CaptureInbox(platform.services)

    @Test
    fun anEntryIsWrittenWholeWithItsFields() {
        val entry =
            inbox.write(
                SharePayload(
                    url = "https://a.example/x",
                    text = "Watch this",
                    subject = "Title",
                    reportedApp = "com.example.app",
                    preview = SharedPreview(title = "Preview title", image = byteArrayOf(1, 2, 3)),
                ),
            )
        val files = fs.list(platform.locations.inboxDir).map { it.name }.sorted()
        assertEquals(listOf("${entry.id}.img", "${entry.id}.json"), files, "no temporary files are left")
        val read = inbox.pending().single()
        assertEquals(entry, read)
        assertEquals("https://a.example/x", read.url)
        assertEquals("Watch this", read.text)
        assertEquals("Title", read.subject)
        assertEquals("com.example.app", read.reportedApp)
        assertEquals("Preview title", read.previewTitle)
        assertEquals(listOf<Byte>(1, 2, 3), inbox.previewImage(read)?.toList())
        assertEquals(platform.clock.current.toEpochMilliseconds(), read.receivedAt)
    }

    @Test
    fun pendingEntriesComeOldestFirst() {
        val first = inbox.write(SharePayload(text = "https://a.example/1"))
        platform.clock.advance(1.seconds)
        val second = inbox.write(SharePayload(text = "https://a.example/2"))
        assertEquals(listOf(first.id, second.id), inbox.pending().map { it.id })
    }

    @Test
    fun removingAnEntryDeletesItsFiles() {
        val entry =
            inbox.write(
                SharePayload(text = "https://a.example/1", preview = SharedPreview(null, byteArrayOf(9))),
            )
        inbox.remove(entry.id)
        assertTrue(inbox.pending().isEmpty())
        assertTrue(fs.list(platform.locations.inboxDir).isEmpty())
        assertNull(inbox.previewImage(entry))
    }

    @Test
    fun anUnreadableEntryIsQuarantinedAndCountedNeverDeleted() {
        inbox.write(SharePayload(text = "https://a.example/ok"))
        fs.write(platform.locations.inboxDir / "broken.json") { writeUtf8("{not json") }
        val pending = inbox.pending()
        assertEquals(1, pending.size)
        assertEquals(1, inbox.quarantinedCount)
        val kept = fs.list(platform.locations.quarantineDir / "inbox").map { it.name }
        assertEquals(listOf("broken.json"), kept)
    }

    @Test
    fun leftoverTemporaryFilesAreIgnored() {
        fs.createDirectories(platform.locations.inboxDir)
        fs.write(platform.locations.inboxDir / "abc.json.tmp") { writeUtf8("{") }
        assertTrue(inbox.pending().isEmpty())
        assertEquals(0, inbox.quarantinedCount)
    }

    /** T041 (research R8): a queued share remembers the playlists chosen for it, durably. */
    @Test
    fun choosingPlaylistsIsWrittenIntoTheEntry() {
        val entry = inbox.write(SharePayload(text = "https://a.example/1"))
        assertTrue(inbox.choosePlaylists(entry.id, listOf("p1", "p2")))
        assertEquals(listOf("p1", "p2"), inbox.pending().single().playlistIds)
        assertFalse(inbox.choosePlaylists("00000000-0000-4000-8000-000000000000", listOf("p1")))
    }
}
