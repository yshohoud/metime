package app.metime.core.playlists

import kotlin.test.Test
import kotlin.test.assertEquals

/** T005: playlist names (data-model.md playlist.name) and the entry limit (FR-013). */
class PlaylistRulesTest {
    private val live = listOf("a" to "Commute", "b" to "Évening Run")

    @Test
    fun namesAreTrimmed() =
        assertEquals(PlaylistRules.Name.Ok("Weekend"), PlaylistRules.checkName("  Weekend \n", live))

    @Test
    fun emptyAndBlankNamesAreRefused() {
        assertEquals(PlaylistRules.Name.Empty, PlaylistRules.checkName("", live))
        assertEquals(PlaylistRules.Name.Empty, PlaylistRules.checkName("   ", live))
    }

    @Test
    fun aHundredCharactersIsTheLimitCountedAsCharactersNotBytes() {
        assertEquals(PlaylistRules.Name.Ok("é".repeat(100)), PlaylistRules.checkName("é".repeat(100), live))
        assertEquals(PlaylistRules.Name.TooLong, PlaylistRules.checkName("x".repeat(101), live))
        // An emoji is one character to the user (one code point), as the database counts it.
        assertEquals(PlaylistRules.Name.Ok("🎧".repeat(100)), PlaylistRules.checkName("🎧".repeat(100), live))
    }

    @Test
    fun namesAreUniqueIgnoringCase() {
        assertEquals(PlaylistRules.Name.Taken, PlaylistRules.checkName("commute", live))
        assertEquals(PlaylistRules.Name.Taken, PlaylistRules.checkName(" ÉVENING RUN ", live))
    }

    @Test
    fun renamingKeepsItsOwnNameOrChangesItsCase() {
        assertEquals(PlaylistRules.Name.Ok("COMMUTE"), PlaylistRules.checkName("COMMUTE", live, renaming = "a"))
        assertEquals(PlaylistRules.Name.Taken, PlaylistRules.checkName("commute", live, renaming = "b"))
    }

    @Test
    fun theLimitIsFiveThousandEntries() {
        assertEquals(5_000, PlaylistRules.PLAYLIST_ENTRY_LIMIT)
        assertEquals(true, PlaylistRules.hasRoom(4_999))
        assertEquals(false, PlaylistRules.hasRoom(5_000))
    }
}
