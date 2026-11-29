package app.metime.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T071: nothing personal leaves the device in a diagnostics event (FR-025). */
class DiagnosticsScrubberTest {
    private val secrets =
        listOf(
            "Sunday Morning Jazz",
            "https://example.com/watch?v=abc123",
            "www.example.org/article",
            "/var/mobile/Containers/Data/Application/1234/Documents/library.db",
            "/data/user/0/com.shohoud.metime/files/metime/library.db",
            "C:\\Users\\someone\\notes.txt",
            "holiday-video.mp4",
            "remember to call mum",
            "someone@example.com",
            "acct_93f2a7c1",
            "3f2504e0-4f89-11d3-9a0c-0305e82c3301",
            // T148: paths with spaces, and non-ASCII names.
            "Family Holiday Barcelona",
            "Application Support",
            "Café Noir",
            "josé@example.com",
        )

    private val event =
        DiagnosticEvent(
            message = "Couldn't save 'Sunday Morning Jazz' from https://example.com/watch?v=abc123",
            exceptions =
                listOf(
                    DiagnosticEvent.Exception(
                        type = "IllegalStateException",
                        value =
                            "Failed to open /var/mobile/Containers/Data/Application/1234/Documents/library.db " +
                                "for someone@example.com (account acct_93f2a7c1)",
                        frames =
                            listOf(
                                DiagnosticEvent.Frame(
                                    function = "app.metime.core.AppCore.start",
                                    fileName = "AppCore.kt",
                                    absolutePath = "/data/user/0/com.shohoud.metime/files/metime/library.db",
                                ),
                            ),
                    ),
                ),
            breadcrumbs =
                listOf(
                    "Opened holiday-video.mp4",
                    "Note: \"remember to call mum\"",
                    "Visited www.example.org/article",
                    "Copied C:\\Users\\someone\\notes.txt",
                    "Failed to open /var/mobile/Containers/Data/Application/X/Library/Application Support/metime/" +
                        "downloads/Family Holiday Barcelona.mp4 (No such file)",
                    "Couldn't open Café Noir.mp4 for josé@example.com",
                ),
            tags = mapOf("screen" to "library", "item_title" to "Sunday Morning Jazz"),
            extras =
                mapOf(
                    "note" to "remember to call mum",
                    "url" to "https://example.com/watch?v=abc123",
                    "account_id" to "3f2504e0-4f89-11d3-9a0c-0305e82c3301",
                    "rows" to "1200",
                ),
            userId = "acct_93f2a7c1",
            ipAddress = "203.0.113.7",
            device = DiagnosticEvent.Device(model = "iPhone17,1", osVersion = "26.1", appVersion = "0.1.0 (1)"),
        )

    private fun DiagnosticEvent.allText(): String =
        buildList {
            add(message.orEmpty())
            exceptions.forEach { e ->
                add(e.type)
                add(e.value)
                e.frames.forEach {
                    add(it.function)
                    add(it.fileName.orEmpty())
                    add(it.absolutePath.orEmpty())
                }
            }
            addAll(breadcrumbs)
            tags.forEach { (k, v) -> add("$k=$v") }
            extras.forEach { (k, v) -> add("$k=$v") }
            add(userId.orEmpty())
            add(ipAddress.orEmpty())
        }.joinToString("\n")

    @Test
    fun personalDataIsRemovedEverywhere() {
        val scrubbed = DiagnosticsScrubber.scrub(event)
        val text = scrubbed.allText()
        secrets.forEach { assertFalse(text.contains(it), "\"$it\" survived scrubbing:\n$text") }
        assertNull(scrubbed.userId)
        assertNull(scrubbed.ipAddress)
    }

    @Test
    fun whatHelpsFixCrashesIsKept() {
        val scrubbed = DiagnosticsScrubber.scrub(event)
        assertEquals(event.device, scrubbed.device)
        assertEquals("IllegalStateException", scrubbed.exceptions.single().type)
        val frame =
            scrubbed.exceptions
                .single()
                .frames
                .single()
        assertEquals("app.metime.core.AppCore.start", frame.function)
        assertEquals("AppCore.kt", frame.fileName, "source file names are code, not user data")
        assertNull(frame.absolutePath)
        assertEquals("library", scrubbed.tags["screen"])
        assertEquals("1200", scrubbed.extras["rows"])
        assertTrue(scrubbed.message.orEmpty().startsWith("Couldn't save"))
    }
}
