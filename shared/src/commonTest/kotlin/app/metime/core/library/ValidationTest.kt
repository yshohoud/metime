package app.metime.core.library

import app.metime.core.fakes.LibraryFixtures
import app.metime.core.library.model.Availability
import app.metime.core.library.model.DetailsLookup
import app.metime.core.library.model.EnrichmentStatus
import app.metime.core.library.model.EventType
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.ItemState
import app.metime.core.library.model.LookupPurpose
import app.metime.core.library.model.SharingBasis
import app.metime.core.library.model.Validation
import app.metime.core.library.model.ValidationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** T014: validation rules from data-model.md. */
class ValidationTest {
    private val item = LibraryFixtures.item(1)

    @Test
    fun urlIsRequiredUnlessLocalMedia() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(url = null)) }
        Validation.validate(item.copy(kind = ItemKind.LocalMedia, url = null, localRef = "bookmark-data"))
    }

    @Test
    fun urlMustBeAbsoluteHttpOrHttps() {
        listOf(
            "ftp://example.com/a",
            "javascript:alert(1)",
            "/relative/path",
            "example.com",
            "file:///etc/passwd",
            "https://",
        ).forEach { bad -> assertFailsWith<ValidationException>(bad) { Validation.validate(item.copy(url = bad)) } }
        listOf("http://example.com", "https://www.youtube.com/watch?v=abc", "HTTPS://Example.com/x#y")
            .forEach { good -> Validation.validate(item.copy(url = good)) }
    }

    @Test
    fun localRefIsRequiredForLocalMedia() {
        assertFailsWith<ValidationException> {
            Validation.validate(item.copy(kind = ItemKind.LocalMedia, url = null, localRef = null))
        }
    }

    @Test
    fun titleIsOneToFiveHundredCharacters() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(title = "")) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(title = "a".repeat(501))) }
        Validation.validate(item.copy(title = "a"))
        Validation.validate(item.copy(title = "a".repeat(500)))
    }

    @Test
    fun durationAndProgressBounds() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(durationSeconds = -1)) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(progressSeconds = -1)) }
        assertFailsWith<ValidationException> {
            Validation.validate(
                item.copy(durationSeconds = 10, progressSeconds = 11),
            )
        }
        Validation.validate(item.copy(durationSeconds = 10, progressSeconds = 10))
        Validation.validate(item.copy(durationSeconds = null, progressSeconds = 99))
    }

    @Test
    fun noteBodyIsOneToTwentyThousandCharacters() {
        val note = LibraryFixtures.note(1, item.id)
        assertFailsWith<ValidationException> { Validation.validate(note.copy(body = "")) }
        assertFailsWith<ValidationException> { Validation.validate(note.copy(body = "a".repeat(20_001))) }
        Validation.validate(note.copy(body = "a".repeat(20_000)))
    }

    @Test
    fun playlistNameIsOneToHundredAfterTrimming() {
        val playlist = LibraryFixtures.playlist(1)
        assertFailsWith<ValidationException> { Validation.validate(playlist.copy(name = "   ")) }
        assertFailsWith<ValidationException> { Validation.validate(playlist.copy(name = "a".repeat(101))) }
        assertEquals("Tea time", Validation.validate(playlist.copy(name = "  Tea time  ")).name)
        Validation.validate(playlist.copy(name = " " + "a".repeat(100) + " "))
    }

    @Test
    fun timeSpentRequiresDuration() {
        val event = LibraryFixtures.event(1, item.id)
        assertFailsWith<ValidationException> {
            Validation.validate(event.copy(type = EventType.TimeSpent, durationSeconds = null))
        }
        assertFailsWith<ValidationException> { Validation.validate(event.copy(durationSeconds = -5)) }
        Validation.validate(event.copy(type = EventType.Opened, durationSeconds = null))
    }

    @Test
    fun unknownEnumValuesArePreserved() {
        assertEquals("hologram", assertIs<ItemKind.Unknown>(ItemKind.from("hologram")).raw)
        assertEquals("paused", assertIs<ItemState.Unknown>(ItemState.from("paused")).raw)
        assertEquals("archived", assertIs<Availability.Unknown>(Availability.from("archived")).raw)
        assertEquals("queued", assertIs<EnrichmentStatus.Unknown>(EnrichmentStatus.from("queued")).raw)
        assertEquals("shared", assertIs<EventType.Unknown>(EventType.from("shared")).raw)
        assertEquals(ItemKind.Video, ItemKind.from("video"))
        assertEquals(ItemKind.Playlist, ItemKind.from("playlist"))
        assertEquals(EventType.TimeSpent, EventType.from("time_spent"))
    }

    @Test
    fun idsMustBeLowercaseUuids() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(id = "not-a-uuid")) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(id = item.id.uppercase())) }
        Validation.validate(item.copy(id = Validation.newId()))
    }

    @Test
    fun hiddenZeroCharactersAreRejected() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(title = "\u0000x")) }
        val note = LibraryFixtures.note(1, item.id)
        assertFailsWith<ValidationException> { Validation.validate(note.copy(body = "a\u0000")) }
        val playlist = LibraryFixtures.playlist(1)
        assertFailsWith<ValidationException> { Validation.validate(playlist.copy(name = "\u0000")) }
    }

    @Test
    fun metadataMustBeAJsonObject() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(metadata = "not json")) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(metadata = "[1,2]")) }
        Validation.validate(item.copy(metadata = """{"channel":"x","nested":{"a":1}}"""))
    }

    @Test
    fun unknownKindsMayPointToALocalFile() {
        Validation.validate(item.copy(kind = ItemKind.Unknown("hologram"), url = null, localRef = "bookmark"))
        assertFailsWith<ValidationException> {
            Validation.validate(item.copy(kind = ItemKind.Unknown("hologram"), url = null, localRef = null))
        }
    }

    @Test
    fun lengthsCountCharactersNotCodeUnits() {
        // 500 emoji are 1,000 UTF-16 code units but 500 characters, which SQLite and the spec accept.
        Validation.validate(item.copy(title = "😀".repeat(500)))
        assertFailsWith<ValidationException> { Validation.validate(item.copy(title = "😀".repeat(501))) }
    }

    // Feature 003 (data-model.md, schema v2).

    @Test
    fun identityKeyIsRequiredWithAUrlAndLimited() {
        assertFailsWith<ValidationException> { Validation.validate(item.copy(identityKey = null)) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(identityKey = "")) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(identityKey = "k".repeat(2_101))) }
        Validation.validate(item.copy(identityKey = "youtube:dQw4w9WgXcQ"))
        Validation.validate(item.copy(identityKey = "k".repeat(2_100)))
        // Local files have no URL and no identity key.
        Validation.validate(
            item.copy(kind = ItemKind.LocalMedia, url = null, localRef = "bookmark", identityKey = null),
        )
    }

    @Test
    fun sharedTextIsUpToTenThousandCharacters() {
        Validation.validate(item.copy(sharedText = null))
        Validation.validate(item.copy(sharedText = "😀".repeat(10_000)))
        assertFailsWith<ValidationException> { Validation.validate(item.copy(sharedText = "a".repeat(10_001))) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(sharedText = "")) }
        assertFailsWith<ValidationException> { Validation.validate(item.copy(sharedText = "a\u0000")) }
    }

    @Test
    fun sharingAppNeedsItsBasisAndUnknownBasesSurvive() {
        assertFailsWith<ValidationException> {
            Validation.validate(item.copy(sharedFromApp = "youtube", sharedFromBasis = null))
        }
        assertFailsWith<ValidationException> {
            Validation.validate(item.copy(sharedFromApp = "a".repeat(201), sharedFromBasis = SharingBasis.Reported))
        }
        Validation.validate(
            item.copy(sharedFromApp = "android:com.example.reader", sharedFromBasis = SharingBasis.Reported),
        )
        Validation.validate(item.copy(sharedFromApp = null, sharedFromBasis = SharingBasis.Unidentified))
        val newer = SharingBasis.from("measured")
        assertIs<SharingBasis.Unknown>(newer)
        assertEquals(
            "measured",
            Validation.validate(item.copy(sharedFromApp = "x", sharedFromBasis = newer)).sharedFromBasis?.raw,
        )
    }

    @Test
    fun deletedAtIsATimeWhenSet() {
        Validation.validate(item.copy(deletedAt = 1_764_500_000_000))
        assertFailsWith<ValidationException> { Validation.validate(item.copy(deletedAt = -1)) }
    }

    @Test
    fun detailsLookupRules() {
        val lookup =
            DetailsLookup(
                itemId = item.id,
                purpose = LookupPurpose.Details,
                attempts = 0,
                nextAttemptAt = 1,
                lastOutcome = null,
                createdAt = 1,
                updatedAt = 1,
            )
        Validation.validate(lookup)
        Validation.validate(lookup.copy(purpose = LookupPurpose.KeepPicture, attempts = 6, lastOutcome = "timeout"))
        Validation.validate(lookup.copy(purpose = LookupPurpose.from("transcribe")))
        assertFailsWith<ValidationException> { Validation.validate(lookup.copy(itemId = "not-a-uuid")) }
        assertFailsWith<ValidationException> { Validation.validate(lookup.copy(attempts = 7)) }
        assertFailsWith<ValidationException> { Validation.validate(lookup.copy(attempts = -1)) }
        assertFailsWith<ValidationException> { Validation.validate(lookup.copy(nextAttemptAt = -1)) }
        assertFailsWith<ValidationException> { Validation.validate(lookup.copy(lastOutcome = "x".repeat(41))) }
    }
}
